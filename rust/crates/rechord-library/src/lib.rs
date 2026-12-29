pub mod duplicate;
pub mod groups;
pub mod splitter;

use std::collections::{HashMap, HashSet};
use std::fs;
use std::path::{Path, PathBuf};
use std::time::UNIX_EPOCH;

use rayon::prelude::*;
use rechord_tags::{read_tags_from_path, FastTags};
use serde::{Deserialize, Serialize};

const AUDIO_EXTENSIONS: &[&str] = &[
    "flac", "mp3", "mp2", "m4a", "mp4", "alac", "m4b", "aac", "ogg", "oga", "opus", "wav", "aiff",
    "aif", "aifc", "dsf", "dff", "wv", "ape", "webm", "mka",
];

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct FileRevision {
    pub modified_ms: i64,
    pub size_bytes: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ScannedAudioFile {
    pub path: String,
    pub file_name: String,
    pub extension: String,
    pub modified_ms: i64,
    pub size_bytes: i64,
    pub tags: Option<FastTags>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DirectoryScanResult {
    pub scanned: Vec<ScannedAudioFile>,
    pub unchanged_paths: Vec<String>,
    pub total_discovered: u32,
}

fn is_audio_ext(ext: &str) -> bool {
    AUDIO_EXTENSIONS.contains(&ext.to_ascii_lowercase().as_str())
}

fn collect_audio_paths(
    dir: &Path,
    excluded: &[PathBuf],
    out: &mut Vec<(PathBuf, i64, i64)>,
) {
    if excluded.iter().any(|ex| dir.starts_with(ex)) {
        return;
    }
    let Ok(entries) = fs::read_dir(dir) else {
        return;
    };
    for entry in entries.flatten() {
        let path = entry.path();
        let Ok(ft) = entry.file_type() else {
            continue;
        };
        if ft.is_symlink() {
            continue;
        }
        if ft.is_dir() {
            if let Some(name) = path.file_name().and_then(|n| n.to_str()) {
                if name.starts_with('.') {
                    continue;
                }
            }
            collect_audio_paths(&path, excluded, out);
        } else if ft.is_file() {
            let ext = path
                .extension()
                .and_then(|s| s.to_str())
                .unwrap_or_default();
            if !is_audio_ext(ext) {
                continue;
            }
            if let Ok(meta) = entry.metadata() {
                let size_bytes = meta.len() as i64;
                let modified_ms = meta
                    .modified()
                    .ok()
                    .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
                    .map(|d| d.as_millis() as i64)
                    .unwrap_or(0);
                out.push((path, modified_ms, size_bytes));
            }
        }
    }
}

/// Walks `roots`, skips unchanged files matching `existing_revisions`, and reads headers in parallel.
pub fn scan_directories(
    roots: &[String],
    excluded_roots: &[String],
    existing_revisions: &HashMap<String, FileRevision>,
) -> DirectoryScanResult {
    // Filter blank excluded paths so an empty string never matches Path::starts_with("").
    let excluded: Vec<PathBuf> = excluded_roots
        .iter()
        .map(|s| s.trim())
        .filter(|s| !s.is_empty())
        .map(PathBuf::from)
        .collect();
    let mut raw_discovered = Vec::new();
    for root in roots {
        let trimmed = root.trim();
        if trimmed.is_empty() {
            continue;
        }
        let p = Path::new(trimmed);
        if p.is_dir() {
            collect_audio_paths(p, &excluded, &mut raw_discovered);
        }
    }

    // Deduplicate overlapping roots (e.g. /Music and /Music/Rock).
    let mut seen_paths = HashSet::with_capacity(raw_discovered.len());
    let mut discovered = Vec::with_capacity(raw_discovered.len());
    for entry in raw_discovered {
        if seen_paths.insert(entry.0.clone()) {
            discovered.push(entry);
        }
    }

    let total_discovered = discovered.len() as u32;
    let mut to_parse = Vec::new();
    let mut unchanged_paths = Vec::new();

    for (path, modified_ms, size_bytes) in discovered {
        let path_str = path.to_string_lossy().to_string();
        if let Some(rev) = existing_revisions.get(&path_str) {
            if rev.modified_ms == modified_ms && rev.size_bytes == size_bytes {
                unchanged_paths.push(path_str);
                continue;
            }
        }
        to_parse.push((path, path_str, modified_ms, size_bytes));
    }

    let scanned: Vec<ScannedAudioFile> = to_parse
        .into_par_iter()
        .map(|(path, path_str, modified_ms, size_bytes)| {
            let file_name = path
                .file_name()
                .and_then(|s| s.to_str())
                .unwrap_or_default()
                .to_string();
            let extension = path
                .extension()
                .and_then(|s| s.to_str())
                .map(|s| s.to_ascii_lowercase())
                .unwrap_or_default();
            let tags = read_tags_from_path(&path).ok();
            ScannedAudioFile {
                path: path_str,
                file_name,
                extension,
                modified_ms,
                size_bytes,
                tags,
            }
        })
        .collect();

    DirectoryScanResult {
        scanned,
        unchanged_paths,
        total_discovered,
    }
}
