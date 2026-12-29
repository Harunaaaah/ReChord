use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

use rusqlite::params;
use serde::Deserialize;

use crate::stats::{is_valid_device_id, is_valid_month};
use crate::{ReChordStore, StoreError};

const MAX_LISTENING_BUCKET_BYTES: u64 = 8 * 1024 * 1024;
const MAX_PLAYLIST_SNAPSHOT_BYTES: u64 = 24 * 1024 * 1024;
const MAX_SPOTIFY_SNAPSHOT_BYTES: u64 = 16 * 1024 * 1024;
const MAX_BOUNDED_CONTEXT_BYTES: u64 = 8 * 1024 * 1024;
const MAX_TOP_PICKS_BYTES: u64 = 4 * 1024 * 1024;
const MAX_REPLAY_HEATMAPS_BYTES: u64 = 4 * 1024 * 1024;
const MAX_SMART_ANALYSIS_BYTES: u64 = 2 * 1024 * 1024;
const MAX_SMART_ANALYSIS_FILES: usize = 2_000;

/// Retention window (7 days) before verified `.bak` migration backups are cleaned up.
pub const BAK_RETENTION_MS: i64 = 7 * 24 * 60 * 60 * 1_000;

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct LegacyPeerIndex {
    #[serde(default)]
    name: String,
    #[serde(default)]
    updated_at: i64,
    #[serde(default)]
    months: HashMap<String, String>,
}

#[derive(Debug, Default, Clone, PartialEq, Eq)]
pub struct MigrationReport {
    pub migrated_files: u32,
    pub skipped_files: u32,
    pub failed_files: u32,
    pub cleaned_backups: u32,
}

fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

fn file_mtime_ms(path: &Path) -> i64 {
    fs::metadata(path)
        .ok()
        .and_then(|m| m.modified().ok())
        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
        .map(|d| d.as_millis() as i64)
        .unwrap_or(1)
}

/// Non-destructive one-time importer for legacy JSON files under `files_dir` / `cache_dir`.
///
/// Legacy files are renamed to `<name>.bak` only after the SQLite transaction commits and
/// `PRAGMA quick_check` passes, preserving user data on crash or rollback.
pub fn migrate_legacy_json_dir(
    store: &ReChordStore,
    files_dir: &Path,
    cache_dir: Option<&Path>,
) -> Result<MigrationReport, StoreError> {
    let mut report = MigrationReport::default();

    let already_done_v1 = store.has_migration("legacy_json_v1")?;
    if !already_done_v1 {
        let mut files_to_backup = Vec::new();

        // 1. Legacy directory-based KV JSON stores under files_dir
        let dir_namespaces = [
            ("liked_order", "liked_order"),
            ("playlist_order", "custom_playlist_order"),
            ("library-snapshots", "library_snapshot"),
        ];

        for (subdir, namespace) in dir_namespaces {
            let dir = files_dir.join(subdir);
            if !dir.is_dir() {
                continue;
            }
            match fs::read_dir(&dir) {
                Ok(entries) => {
                    for entry in entries.flatten() {
                        let path = entry.path();
                        if path.extension().and_then(|s| s.to_str()) != Some("json") {
                            continue;
                        }
                        let Some(stem) = path.file_stem().and_then(|s| s.to_str()) else {
                            report.skipped_files += 1;
                            continue;
                        };
                        match fs::read_to_string(&path) {
                            Ok(raw) if !raw.trim().is_empty() => {
                                if serde_json::from_str::<serde_json::Value>(&raw).is_ok() {
                                    let mtime = file_mtime_ms(&path);
                                    if store
                                        .put_kv_blob_if_newer(namespace, stem, 1, &raw, mtime)
                                        .is_ok()
                                    {
                                        files_to_backup.push(path);
                                        report.migrated_files += 1;
                                    } else {
                                        report.failed_files += 1;
                                    }
                                } else {
                                    report.failed_files += 1;
                                }
                            }
                            Ok(_) => report.skipped_files += 1,
                            Err(_) => report.failed_files += 1,
                        }
                    }
                }
                Err(_) => {
                    report.failed_files += 1;
                }
            }
        }

        // 2. Legacy local-music-index-v2.json -> kv_blobs snapshot (never overwrites newer DB rows)
        let index_v2 = files_dir.join("local-music-index-v2.json");
        if index_v2.is_file() {
            match fs::read_to_string(&index_v2) {
                Ok(raw) if !raw.trim().is_empty() => {
                    if serde_json::from_str::<serde_json::Value>(&raw).is_ok() {
                        let mtime = file_mtime_ms(&index_v2);
                        if store
                            .put_kv_blob_if_newer("local_library_index", "v2", 2, &raw, mtime)
                            .is_ok()
                        {
                            files_to_backup.push(index_v2);
                            report.migrated_files += 1;
                        } else {
                            report.failed_files += 1;
                        }
                    } else {
                        report.failed_files += 1;
                    }
                }
                Ok(_) => report.skipped_files += 1,
                Err(_) => report.failed_files += 1,
            }
        }

        // 3. Optional cache_dir tag caches (SMB / WebDAV)
        if let Some(cdir) = cache_dir {
            for (file_name, provider) in [
                ("smb_tag_cache.json", "smb"),
                ("webdav_tag_cache.json", "webdav"),
            ] {
                let path = cdir.join(file_name);
                if !path.is_file() {
                    continue;
                }
                match fs::read_to_string(&path) {
                    Ok(raw) => {
                        if let Ok(map) =
                            serde_json::from_str::<serde_json::Map<String, serde_json::Value>>(&raw)
                        {
                            let mut file_ok = true;
                            for (k, val) in map {
                                let size = val.get("size").and_then(|v| v.as_i64()).unwrap_or(0);
                                let mtime = val
                                    .get("lastModifiedMs")
                                    .and_then(|v| v.as_i64())
                                    .unwrap_or(0);
                                let schema = val
                                    .get("schemaVersion")
                                    .and_then(|v| v.as_i64())
                                    .unwrap_or(0) as i32;
                                let etag = val.get("etag").and_then(|v| v.as_str());
                                match serde_json::to_string(&val) {
                                    Ok(serialized) => {
                                        if store
                                            .put_remote_tag_if_absent(
                                                provider,
                                                &k,
                                                size,
                                                mtime,
                                                schema,
                                                etag,
                                                &serialized,
                                            )
                                            .is_err()
                                        {
                                            file_ok = false;
                                            break;
                                        }
                                    }
                                    Err(_) => {
                                        file_ok = false;
                                        break;
                                    }
                                }
                            }
                            if file_ok {
                                files_to_backup.push(path);
                                report.migrated_files += 1;
                            } else {
                                report.failed_files += 1;
                            }
                        } else {
                            report.failed_files += 1;
                        }
                    }
                    Err(_) => {
                        report.failed_files += 1;
                    }
                }
            }
        }

        // Flush WAL durably and verify DB health before marking complete and renaming backups.
        store.checkpoint_durable()?;
        let ok = store.quick_check()?;
        if !ok {
            return Err(StoreError::IntegrityCheckFailed);
        }

        if report.failed_files == 0 {
            store.with_conn(|conn| {
                conn.execute(
                    "INSERT OR REPLACE INTO migrations_log (migration_name, completed_at_ms) VALUES (?1, ?2)",
                    params!["legacy_json_v1", now_ms()],
                )?;
                Ok(())
            })?;
            store.checkpoint_durable()?;
        }

        for path in files_to_backup {
            backup_file(&path);
        }
    }

    // Phase 3B non-destructive v2 migration (listening, peers, artist facts, taste, snapshots, bounded context).
    let v2 = migrate_legacy_json_v2(store, files_dir)?;
    report.migrated_files += v2.migrated_files;
    report.skipped_files += v2.skipped_files;
    report.failed_files += v2.failed_files;

    // Phase 3C non-destructive v3 migration (top picks, replay heatmaps, smart_analysis).
    let v3 = migrate_legacy_json_v3(store, files_dir)?;
    report.migrated_files += v3.migrated_files;
    report.skipped_files += v3.skipped_files;
    report.failed_files += v3.failed_files;

    // Expire allowlisted `.bak` files from completed migrations older than 7 days after quick_check.
    if let Ok(cleaned) = cleanup_expired_migration_backups_at(
        store,
        files_dir,
        cache_dir,
        now_ms(),
        BAK_RETENTION_MS,
    ) {
        report.cleaned_backups += cleaned;
    }

    Ok(report)
}

fn backup_file(path: &Path) {
    let mut bak = path.as_os_str().to_os_string();
    bak.push(".bak");
    let _ = fs::rename(path, bak);
}

fn file_size_bytes(path: &Path) -> u64 {
    fs::metadata(path).map(|m| m.len()).unwrap_or(0)
}

#[allow(clippy::too_many_arguments)]
fn import_single_kv_file(
    store: &ReChordStore,
    path: PathBuf,
    namespace: &str,
    item_key: &str,
    schema_version: i32,
    max_bytes: u64,
    files_to_backup: &mut Vec<PathBuf>,
    report: &mut MigrationReport,
) {
    if !path.is_file() {
        return;
    }
    if file_size_bytes(&path) > max_bytes {
        report.skipped_files += 1;
        return;
    }
    match fs::read_to_string(&path) {
        Ok(raw) if !raw.trim().is_empty() => {
            if serde_json::from_str::<serde_json::Value>(&raw).is_ok() {
                let mtime = file_mtime_ms(&path);
                match store.put_kv_blob_if_newer(namespace, item_key, schema_version, &raw, mtime) {
                    Ok(true) => {
                        files_to_backup.push(path);
                        report.migrated_files += 1;
                    }
                    Ok(false) => {
                        // A live DB row with a newer timestamp already exists; leave the legacy
                        // file untouched unless the owning store replaces/clears it.
                        report.skipped_files += 1;
                    }
                    Err(_) => report.failed_files += 1,
                }
            } else {
                report.skipped_files += 1;
            }
        }
        Ok(_) => report.skipped_files += 1,
        Err(_) => report.failed_files += 1,
    }
}

pub fn migrate_legacy_json_v2(
    store: &ReChordStore,
    files_dir: &Path,
) -> Result<MigrationReport, StoreError> {
    let mut report = MigrationReport::default();
    if store.has_migration("legacy_json_v2")? {
        return Ok(report);
    }

    let mut files_to_backup: Vec<PathBuf> = Vec::new();

    // 1. files_dir/listening/<YYYY-MM>.json -> listening_buckets
    let listening_dir = files_dir.join("listening");
    if listening_dir.is_dir() {
        match fs::read_dir(&listening_dir) {
            Ok(entries) => {
                for entry in entries.flatten() {
                    let path = entry.path();
                    if path.extension().and_then(|s| s.to_str()) != Some("json") {
                        continue;
                    }
                    let Some(month) = path.file_stem().and_then(|s| s.to_str()) else {
                        report.skipped_files += 1;
                        continue;
                    };
                    if !is_valid_month(month) || file_size_bytes(&path) > MAX_LISTENING_BUCKET_BYTES
                    {
                        report.skipped_files += 1;
                        continue;
                    }
                    match fs::read_to_string(&path) {
                        Ok(raw) if !raw.trim().is_empty() => {
                            if serde_json::from_str::<serde_json::Value>(&raw).is_ok() {
                                let mtime = file_mtime_ms(&path);
                                if store
                                    .merge_legacy_listening_bucket(month, &raw, mtime)
                                    .is_ok()
                                {
                                    files_to_backup.push(path);
                                    report.migrated_files += 1;
                                } else {
                                    report.failed_files += 1;
                                }
                            } else {
                                report.skipped_files += 1;
                            }
                        }
                        Ok(_) => report.skipped_files += 1,
                        Err(_) => report.failed_files += 1,
                    }
                }
            }
            Err(_) => report.failed_files += 1,
        }
    }

    // 2. files_dir/listening-peers/<deviceId>/{index.json,<YYYY-MM>.json}
    let peers_dir = files_dir.join("listening-peers");
    if peers_dir.is_dir() {
        match fs::read_dir(&peers_dir) {
            Ok(dev_entries) => {
                for dev_entry in dev_entries.flatten() {
                    let dev_path = dev_entry.path();
                    if !dev_path.is_dir() {
                        continue;
                    }
                    let Some(device_id) = dev_path.file_name().and_then(|s| s.to_str()) else {
                        continue;
                    };
                    if !is_valid_device_id(device_id) {
                        report.skipped_files += 1;
                        continue;
                    }
                    let index_path = dev_path.join("index.json");
                    let parsed_index = if index_path.is_file() {
                        fs::read_to_string(&index_path)
                            .ok()
                            .and_then(|s| serde_json::from_str::<LegacyPeerIndex>(&s).ok())
                    } else {
                        None
                    };
                    let peer_name = parsed_index
                        .as_ref()
                        .map(|i| i.name.as_str())
                        .unwrap_or("");
                    let peer_updated = parsed_index
                        .as_ref()
                        .map(|i| i.updated_at)
                        .unwrap_or_else(|| file_mtime_ms(&dev_path));

                    let mut peer_ok = true;
                    match fs::read_dir(&dev_path) {
                        Ok(files) => {
                            for file_entry in files.flatten() {
                                let path = file_entry.path();
                                if path.extension().and_then(|s| s.to_str()) != Some("json") {
                                    continue;
                                }
                                let Some(stem) = path.file_stem().and_then(|s| s.to_str()) else {
                                    continue;
                                };
                                if stem == "index" {
                                    continue;
                                }
                                if !is_valid_month(stem)
                                    || file_size_bytes(&path) > MAX_LISTENING_BUCKET_BYTES
                                {
                                    report.skipped_files += 1;
                                    continue;
                                }
                                match fs::read_to_string(&path) {
                                    Ok(raw) if !raw.trim().is_empty() => {
                                        if serde_json::from_str::<serde_json::Value>(&raw).is_ok()
                                        {
                                            let md5 = parsed_index
                                                .as_ref()
                                                .and_then(|i| i.months.get(stem))
                                                .map(|s| s.as_str())
                                                .unwrap_or("");
                                            if store
                                                .put_peer_month_if_absent(
                                                    device_id,
                                                    peer_name,
                                                    peer_updated,
                                                    stem,
                                                    &raw,
                                                    md5,
                                                )
                                                .is_ok()
                                            {
                                                files_to_backup.push(path);
                                                report.migrated_files += 1;
                                            } else {
                                                peer_ok = false;
                                                report.failed_files += 1;
                                            }
                                        } else {
                                            report.skipped_files += 1;
                                        }
                                    }
                                    Ok(_) => report.skipped_files += 1,
                                    Err(_) => {
                                        peer_ok = false;
                                        report.failed_files += 1;
                                    }
                                }
                            }
                        }
                        Err(_) => {
                            peer_ok = false;
                            report.failed_files += 1;
                        }
                    }
                    if peer_ok && index_path.is_file() {
                        if store
                            .touch_peer_device_if_absent(device_id, peer_name, peer_updated)
                            .is_ok()
                        {
                            files_to_backup.push(index_path);
                            report.migrated_files += 1;
                        } else {
                            report.failed_files += 1;
                        }
                    }
                }
            }
            Err(_) => report.failed_files += 1,
        }
    }

    // 3. Single-file JSON stores under files_dir
    import_single_kv_file(
        store,
        files_dir.join("artist_facts.json"),
        "artist_facts",
        "v2",
        2,
        MAX_LISTENING_BUCKET_BYTES,
        &mut files_to_backup,
        &mut report,
    );
    import_single_kv_file(
        store,
        files_dir.join("time_of_day_taste.json"),
        "time_of_day_taste",
        "v1",
        1,
        MAX_LISTENING_BUCKET_BYTES,
        &mut files_to_backup,
        &mut report,
    );

    // 4. taste_memory/<sha256>.json -> kv_blobs("taste_memory")
    let taste_dir = files_dir.join("taste_memory");
    if taste_dir.is_dir() {
        match fs::read_dir(&taste_dir) {
            Ok(entries) => {
                for entry in entries.flatten() {
                    let path = entry.path();
                    if path.extension().and_then(|s| s.to_str()) != Some("json") {
                        continue;
                    }
                    if let Some(stem) = path.file_stem().and_then(|s| s.to_str()) {
                        let key = stem.to_string();
                        import_single_kv_file(
                            store,
                            path,
                            "taste_memory",
                            &key,
                            1,
                            MAX_LISTENING_BUCKET_BYTES,
                            &mut files_to_backup,
                            &mut report,
                        );
                    }
                }
            }
            Err(_) => report.failed_files += 1,
        }
    }

    // 5. playlist-snapshots/<sha256>.json -> kv_blobs("playlist_snapshot")
    let pl_snap_dir = files_dir.join("playlist-snapshots");
    if pl_snap_dir.is_dir() {
        match fs::read_dir(&pl_snap_dir) {
            Ok(entries) => {
                for entry in entries.flatten() {
                    let path = entry.path();
                    if path.extension().and_then(|s| s.to_str()) != Some("json") {
                        continue;
                    }
                    if let Some(stem) = path.file_stem().and_then(|s| s.to_str()) {
                        let key = stem.to_string();
                        import_single_kv_file(
                            store,
                            path,
                            "playlist_snapshot",
                            &key,
                            1,
                            MAX_PLAYLIST_SNAPSHOT_BYTES,
                            &mut files_to_backup,
                            &mut report,
                        );
                    }
                }
            }
            Err(_) => report.failed_files += 1,
        }
    }

    // 6. spotify_snapshots/{menu_*,pl_*}.json -> kv_blobs("spotify_snapshot_menu" / "spotify_snapshot_playlist")
    let sp_snap_dir = files_dir.join("spotify_snapshots");
    if sp_snap_dir.is_dir() {
        match fs::read_dir(&sp_snap_dir) {
            Ok(entries) => {
                for entry in entries.flatten() {
                    let path = entry.path();
                    if path.extension().and_then(|s| s.to_str()) != Some("json") {
                        continue;
                    }
                    let Some(stem) = path.file_stem().and_then(|s| s.to_str()) else {
                        continue;
                    };
                    let namespace = if stem.starts_with("menu_") {
                        "spotify_snapshot_menu"
                    } else if stem.starts_with("pl_") {
                        "spotify_snapshot_playlist"
                    } else {
                        report.skipped_files += 1;
                        continue;
                    };
                    let key = stem.to_string();
                    import_single_kv_file(
                        store,
                        path,
                        namespace,
                        &key,
                        1,
                        MAX_SPOTIFY_SNAPSHOT_BYTES,
                        &mut files_to_backup,
                        &mut report,
                    );
                }
            }
            Err(_) => report.failed_files += 1,
        }
    }

    // 7. bounded_context/{context.json,window.json} -> kv_blobs("bounded_context")
    let bc_dir = files_dir.join("bounded_context");
    if bc_dir.is_dir() {
        import_single_kv_file(
            store,
            bc_dir.join("context.json"),
            "bounded_context",
            "context",
            1,
            MAX_BOUNDED_CONTEXT_BYTES,
            &mut files_to_backup,
            &mut report,
        );
        import_single_kv_file(
            store,
            bc_dir.join("window.json"),
            "bounded_context",
            "window",
            1,
            MAX_BOUNDED_CONTEXT_BYTES,
            &mut files_to_backup,
            &mut report,
        );
    }

    store.checkpoint_durable()?;
    if !store.quick_check()? {
        return Err(StoreError::IntegrityCheckFailed);
    }

    if report.failed_files == 0 {
        store.with_conn(|conn| {
            conn.execute(
                "INSERT OR REPLACE INTO migrations_log (migration_name, completed_at_ms) VALUES (?1, ?2)",
                params!["legacy_json_v2", now_ms()],
            )?;
            Ok(())
        })?;
        store.checkpoint_durable()?;
    }

    for path in files_to_backup {
        backup_file(&path);
    }

    Ok(report)
}

/// Non-destructive Phase 3C migration for the last three secondary flat-JSON caches:
/// `top_picks_v5.json`, `replay_heatmaps.json`, and `smart_analysis/*.json`.
pub fn migrate_legacy_json_v3(
    store: &ReChordStore,
    files_dir: &Path,
) -> Result<MigrationReport, StoreError> {
    let mut report = MigrationReport::default();
    if store.has_migration("legacy_json_v3")? {
        return Ok(report);
    }

    let mut files_to_backup: Vec<PathBuf> = Vec::new();

    // 1. top_picks_v5.json -> kv_blobs("top_picks", "v5")
    import_single_kv_file(
        store,
        files_dir.join("top_picks_v5.json"),
        "top_picks",
        "v5",
        5,
        MAX_TOP_PICKS_BYTES,
        &mut files_to_backup,
        &mut report,
    );

    // 2. replay_heatmaps.json -> kv_blobs("replay_heatmaps", "v1")
    import_single_kv_file(
        store,
        files_dir.join("replay_heatmaps.json"),
        "replay_heatmaps",
        "v1",
        1,
        MAX_REPLAY_HEATMAPS_BYTES,
        &mut files_to_backup,
        &mut report,
    );

    // 3. smart_analysis/<hash>_<len>.json -> kv_blobs("smart_analysis", stem, schema=3)
    let analysis_dir = files_dir.join("smart_analysis");
    if analysis_dir.is_dir() {
        match fs::read_dir(&analysis_dir) {
            Ok(entries) => {
                let mut candidates: Vec<(i64, String, PathBuf)> = Vec::new();
                for entry in entries.flatten() {
                    let path = entry.path();
                    if path.extension().and_then(|s| s.to_str()) != Some("json") {
                        continue;
                    }
                    let Some(stem) = path.file_stem().and_then(|s| s.to_str()) else {
                        report.skipped_files += 1;
                        continue;
                    };
                    if stem.is_empty() {
                        report.skipped_files += 1;
                        continue;
                    }
                    candidates.push((file_mtime_ms(&path), stem.to_string(), path));
                }
                // Import up to MAX_SMART_ANALYSIS_FILES newest entries deterministically.
                candidates.sort_by(|a, b| b.0.cmp(&a.0).then_with(|| a.1.cmp(&b.1)));
                let overflow = candidates.len().saturating_sub(MAX_SMART_ANALYSIS_FILES);
                if overflow > 0 {
                    report.skipped_files += overflow as u32;
                }
                for (_, key, path) in candidates.into_iter().take(MAX_SMART_ANALYSIS_FILES) {
                    import_single_kv_file(
                        store,
                        path,
                        "smart_analysis",
                        &key,
                        3,
                        MAX_SMART_ANALYSIS_BYTES,
                        &mut files_to_backup,
                        &mut report,
                    );
                }
            }
            Err(_) => report.failed_files += 1,
        }
    }

    store.checkpoint_durable()?;
    if !store.quick_check()? {
        return Err(StoreError::IntegrityCheckFailed);
    }

    if report.failed_files == 0 {
        store.with_conn(|conn| {
            conn.execute(
                "INSERT OR REPLACE INTO migrations_log (migration_name, completed_at_ms) VALUES (?1, ?2)",
                params!["legacy_json_v3", now_ms()],
            )?;
            Ok(())
        })?;
        store.checkpoint_durable()?;
    }

    for path in files_to_backup {
        backup_file(&path);
    }

    Ok(report)
}

#[derive(Default)]
struct CleanupCounters {
    cleaned: u32,
    skipped_recent: u32,
    errors: u32,
}

fn delete_bak_file(path: &Path, now_ms: i64, retention_ms: i64, counters: &mut CleanupCounters) {
    let Ok(meta) = fs::symlink_metadata(path) else {
        return;
    };
    if !meta.file_type().is_file() {
        return;
    }
    let mtime_ms = meta
        .modified()
        .ok()
        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0);
    if now_ms.saturating_sub(mtime_ms) < retention_ms {
        counters.skipped_recent += 1;
        return;
    }
    match fs::remove_file(path) {
        Ok(()) => counters.cleaned += 1,
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => {}
        Err(_) => counters.errors += 1,
    }
}

fn delete_dir_bak_files<F>(
    dir: &Path,
    allow_stem: F,
    now_ms: i64,
    retention_ms: i64,
    counters: &mut CleanupCounters,
) where
    F: Fn(&str) -> bool,
{
    if !dir.is_dir() {
        return;
    }
    match fs::read_dir(dir) {
        Ok(entries) => {
            for entry in entries.flatten() {
                let path = entry.path();
                let Some(name) = path.file_name().and_then(|s| s.to_str()) else {
                    continue;
                };
                let Some(stem) = name.strip_suffix(".json.bak") else {
                    continue;
                };
                if allow_stem(stem) {
                    delete_bak_file(&path, now_ms, retention_ms, counters);
                }
            }
        }
        Err(_) => counters.errors += 1,
    }
    // Non-recursive: removes the directory only when completely empty.
    let _ = fs::remove_dir(dir);
}

fn is_wave_due(
    store: &ReChordStore,
    migration_name: &str,
    cleaned_marker: &str,
    now_ms: i64,
    retention_ms: i64,
) -> Result<bool, StoreError> {
    if store.has_migration(cleaned_marker)? {
        return Ok(false);
    }
    let Some(completed_at) = store.migration_completed_at(migration_name)? else {
        return Ok(false);
    };
    Ok(now_ms.saturating_sub(completed_at) >= retention_ms)
}

fn record_bak_cleaned(store: &ReChordStore, marker: &str, at_ms: i64) -> Result<(), StoreError> {
    store.with_conn(|conn| {
        conn.execute(
            "INSERT OR REPLACE INTO migrations_log (migration_name, completed_at_ms) VALUES (?1, ?2)",
            params![marker, at_ms],
        )?;
        Ok(())
    })
}

/// Removes ONLY allowlisted `.json.bak` migration backup files once both the migration wave's
/// completion timestamp and each file's mtime are at least `retention_ms` old AND `PRAGMA quick_check` passes.
///
/// Fails closed: skips all deletions if `retention_ms < 0`, if the system clock jumped backwards
/// (`saturating_sub < retention_ms`), or if `quick_check()` does not return `true`.
pub fn cleanup_expired_migration_backups_at(
    store: &ReChordStore,
    files_dir: &Path,
    cache_dir: Option<&Path>,
    now_ms: i64,
    retention_ms: i64,
) -> Result<u32, StoreError> {
    if retention_ms < 0 {
        return Ok(0);
    }
    let v1_due = is_wave_due(store, "legacy_json_v1", "legacy_bak_cleaned_v1", now_ms, retention_ms)?;
    let v2_due = is_wave_due(store, "legacy_json_v2", "legacy_bak_cleaned_v2", now_ms, retention_ms)?;
    let v3_due = is_wave_due(store, "legacy_json_v3", "legacy_bak_cleaned_v3", now_ms, retention_ms)?;

    if !v1_due && !v2_due && !v3_due {
        return Ok(0);
    }
    // Verify database integrity once before deleting any backup file.
    if !store.quick_check()? {
        return Ok(0);
    }

    let mut total_cleaned = 0u32;

    if v1_due {
        let mut c = CleanupCounters::default();
        for subdir in ["liked_order", "playlist_order", "library-snapshots"] {
            delete_dir_bak_files(
                &files_dir.join(subdir),
                |s| !s.is_empty(),
                now_ms,
                retention_ms,
                &mut c,
            );
        }
        delete_bak_file(
            &files_dir.join("local-music-index-v2.json.bak"),
            now_ms,
            retention_ms,
            &mut c,
        );
        if let Some(cdir) = cache_dir {
            delete_bak_file(&cdir.join("smb_tag_cache.json.bak"), now_ms, retention_ms, &mut c);
            delete_bak_file(&cdir.join("webdav_tag_cache.json.bak"), now_ms, retention_ms, &mut c);
        }
        total_cleaned += c.cleaned;
        if c.errors == 0 && c.skipped_recent == 0 && cache_dir.is_some() {
            record_bak_cleaned(store, "legacy_bak_cleaned_v1", now_ms)?;
        }
    }

    if v2_due {
        let mut c = CleanupCounters::default();
        delete_dir_bak_files(
            &files_dir.join("listening"),
            is_valid_month,
            now_ms,
            retention_ms,
            &mut c,
        );
        let peers_dir = files_dir.join("listening-peers");
        if peers_dir.is_dir() {
            match fs::read_dir(&peers_dir) {
                Ok(dev_entries) => {
                    for dev_entry in dev_entries.flatten() {
                        let dev_path = dev_entry.path();
                        if !dev_path.is_dir() {
                            continue;
                        }
                        let Some(device_id) = dev_path.file_name().and_then(|s| s.to_str()) else {
                            continue;
                        };
                        if !is_valid_device_id(device_id) {
                            continue;
                        }
                        delete_dir_bak_files(
                            &dev_path,
                            |s| s == "index" || is_valid_month(s),
                            now_ms,
                            retention_ms,
                            &mut c,
                        );
                    }
                }
                Err(_) => c.errors += 1,
            }
            let _ = fs::remove_dir(&peers_dir);
        }
        delete_bak_file(&files_dir.join("artist_facts.json.bak"), now_ms, retention_ms, &mut c);
        delete_bak_file(&files_dir.join("time_of_day_taste.json.bak"), now_ms, retention_ms, &mut c);
        delete_dir_bak_files(
            &files_dir.join("taste_memory"),
            |s| !s.is_empty(),
            now_ms,
            retention_ms,
            &mut c,
        );
        delete_dir_bak_files(
            &files_dir.join("playlist-snapshots"),
            |s| !s.is_empty(),
            now_ms,
            retention_ms,
            &mut c,
        );
        delete_dir_bak_files(
            &files_dir.join("spotify_snapshots"),
            |s| s.starts_with("menu_") || s.starts_with("pl_"),
            now_ms,
            retention_ms,
            &mut c,
        );
        delete_dir_bak_files(
            &files_dir.join("bounded_context"),
            |s| s == "context" || s == "window",
            now_ms,
            retention_ms,
            &mut c,
        );
        total_cleaned += c.cleaned;
        if c.errors == 0 && c.skipped_recent == 0 {
            record_bak_cleaned(store, "legacy_bak_cleaned_v2", now_ms)?;
        }
    }

    if v3_due {
        let mut c = CleanupCounters::default();
        delete_bak_file(&files_dir.join("top_picks_v5.json.bak"), now_ms, retention_ms, &mut c);
        delete_bak_file(&files_dir.join("replay_heatmaps.json.bak"), now_ms, retention_ms, &mut c);
        delete_dir_bak_files(
            &files_dir.join("smart_analysis"),
            |s| !s.is_empty(),
            now_ms,
            retention_ms,
            &mut c,
        );
        total_cleaned += c.cleaned;
        if c.errors == 0 && c.skipped_recent == 0 {
            record_bak_cleaned(store, "legacy_bak_cleaned_v3", now_ms)?;
        }
    }

    Ok(total_cleaned)
}
