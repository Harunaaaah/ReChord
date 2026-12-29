use std::fs;
use std::path::Path;
use std::time::{SystemTime, UNIX_EPOCH};

use rusqlite::params;

use crate::{ReChordStore, StoreError};

#[derive(Debug, Default, Clone, PartialEq, Eq)]
pub struct MigrationReport {
    pub migrated_files: u32,
    pub skipped_files: u32,
    pub failed_files: u32,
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

    let already_done = store.has_migration("legacy_json_v1")?;
    if already_done {
        return Ok(report);
    }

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
        let mut bak = path.as_os_str().to_os_string();
        bak.push(".bak");
        let _ = fs::rename(&path, bak);
    }

    Ok(report)
}
