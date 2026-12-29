use rusqlite::Connection;

pub const SCHEMA_VERSION: i32 = 2;

pub const INIT_PRAGMAS: &str = r#"
PRAGMA journal_mode = WAL;
PRAGMA synchronous = NORMAL;
PRAGMA temp_store = MEMORY;
PRAGMA foreign_keys = ON;
PRAGMA busy_timeout = 5000;
PRAGMA cache_size = -4000;
"#;

pub const SCHEMA_V1: &str = r#"
CREATE TABLE IF NOT EXISTS local_index_meta (
    source_key TEXT PRIMARY KEY NOT NULL,
    media_store_signature TEXT,
    cue_signature TEXT NOT NULL DEFAULT '',
    cue_expansion_json TEXT,
    updated_at_ms INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS local_tracks (
    source_key TEXT NOT NULL,
    stable_key TEXT NOT NULL,
    title TEXT NOT NULL DEFAULT '',
    artist TEXT NOT NULL DEFAULT '',
    album TEXT NOT NULL DEFAULT '',
    album_artist TEXT NOT NULL DEFAULT '',
    genre TEXT NOT NULL DEFAULT '',
    year INTEGER,
    release_date_key INTEGER,
    duration_ms INTEGER NOT NULL DEFAULT 0,
    sample_rate_hz INTEGER,
    bits_per_sample INTEGER,
    date_added_sec INTEGER,
    last_modified_ms INTEGER NOT NULL DEFAULT 0,
    size_bytes INTEGER NOT NULL DEFAULT 0,
    folder_path TEXT NOT NULL DEFAULT '',
    cover_signature TEXT NOT NULL DEFAULT '',
    artwork_revision INTEGER NOT NULL DEFAULT 0,
    tag_schema_version INTEGER NOT NULL DEFAULT 0,
    song_json TEXT NOT NULL,
    PRIMARY KEY (source_key, stable_key)
);

CREATE INDEX IF NOT EXISTS idx_local_tracks_source ON local_tracks(source_key);
CREATE INDEX IF NOT EXISTS idx_local_tracks_title ON local_tracks(source_key, title COLLATE NOCASE);
CREATE INDEX IF NOT EXISTS idx_local_tracks_artist ON local_tracks(source_key, artist COLLATE NOCASE);
CREATE INDEX IF NOT EXISTS idx_local_tracks_album ON local_tracks(source_key, album COLLATE NOCASE);
CREATE INDEX IF NOT EXISTS idx_local_tracks_date_added ON local_tracks(source_key, date_added_sec DESC);
CREATE INDEX IF NOT EXISTS idx_local_tracks_folder ON local_tracks(source_key, folder_path COLLATE NOCASE);

CREATE VIRTUAL TABLE IF NOT EXISTS local_tracks_fts USING fts5(
    source_key UNINDEXED,
    stable_key UNINDEXED,
    title,
    artist,
    album,
    album_artist,
    genre,
    folder_path,
    tokenize = 'unicode61 remove_diacritics 2'
);

CREATE TABLE IF NOT EXISTS local_rejected_files (
    source_key TEXT NOT NULL,
    file_key TEXT NOT NULL,
    modified_ms INTEGER NOT NULL,
    size_bytes INTEGER NOT NULL,
    PRIMARY KEY (source_key, file_key)
);

CREATE TABLE IF NOT EXISTS kv_blobs (
    namespace TEXT NOT NULL,
    item_key TEXT NOT NULL,
    schema_version INTEGER NOT NULL DEFAULT 1,
    payload_json TEXT NOT NULL,
    size_bytes INTEGER NOT NULL DEFAULT 0,
    updated_at_ms INTEGER NOT NULL DEFAULT 0,
    last_accessed_ms INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (namespace, item_key)
);

CREATE INDEX IF NOT EXISTS idx_kv_blobs_lru ON kv_blobs(namespace, last_accessed_ms ASC);

CREATE TABLE IF NOT EXISTS remote_tag_cache (
    provider TEXT NOT NULL,
    entry_key TEXT NOT NULL,
    size_bytes INTEGER NOT NULL,
    last_modified_ms INTEGER NOT NULL,
    schema_version INTEGER NOT NULL,
    etag TEXT,
    tags_json TEXT NOT NULL,
    last_accessed_ms INTEGER NOT NULL,
    PRIMARY KEY (provider, entry_key)
);

CREATE INDEX IF NOT EXISTS idx_remote_tag_cache_lru ON remote_tag_cache(provider, last_accessed_ms ASC);

CREATE TABLE IF NOT EXISTS local_play_history (
    track_key TEXT PRIMARY KEY NOT NULL,
    play_count INTEGER NOT NULL DEFAULT 0,
    last_played_ms INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_local_play_history_recent ON local_play_history(last_played_ms DESC);
CREATE INDEX IF NOT EXISTS idx_local_play_history_most ON local_play_history(play_count DESC, last_played_ms DESC);

CREATE TABLE IF NOT EXISTS downloads_manifest (
    download_id TEXT PRIMARY KEY NOT NULL,
    video_id TEXT NOT NULL,
    payload_json TEXT NOT NULL,
    updated_at_ms INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_downloads_video_id ON downloads_manifest(video_id);

CREATE TABLE IF NOT EXISTS migrations_log (
    migration_name TEXT PRIMARY KEY NOT NULL,
    completed_at_ms INTEGER NOT NULL
);
"#;

pub const SCHEMA_V2: &str = r#"
CREATE INDEX IF NOT EXISTS idx_kv_blobs_updated
    ON kv_blobs(namespace, updated_at_ms DESC);

CREATE TABLE IF NOT EXISTS listening_buckets (
    month TEXT PRIMARY KEY NOT NULL,
    payload_json TEXT NOT NULL,
    updated_at_ms INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS peer_devices (
    device_id TEXT PRIMARY KEY NOT NULL,
    name TEXT NOT NULL DEFAULT '',
    updated_at_ms INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS peer_listening_buckets (
    device_id TEXT NOT NULL,
    month TEXT NOT NULL,
    payload_json TEXT NOT NULL,
    md5 TEXT,
    updated_at_ms INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (device_id, month),
    FOREIGN KEY (device_id) REFERENCES peer_devices(device_id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_peer_listening_buckets_month
    ON peer_listening_buckets(month);
"#;

pub fn apply_migrations(conn: &Connection) -> rusqlite::Result<()> {
    conn.execute_batch(INIT_PRAGMAS)?;
    let current: i32 = conn.query_row("PRAGMA user_version;", [], |row| row.get(0))?;
    if current < 1 {
        conn.execute_batch(SCHEMA_V1)?;
    }
    if current < 2 {
        conn.execute_batch(SCHEMA_V2)?;
    }
    if current < SCHEMA_VERSION {
        conn.pragma_update(None, "user_version", SCHEMA_VERSION)?;
    }
    Ok(())
}
