use std::collections::{HashMap, HashSet};

use unicode_normalization::char::is_combining_mark;
use unicode_normalization::UnicodeNormalization;

pub const VARIOUS_ARTISTS: &str = "Various Artists";

const VARIOUS_ARTISTS_ALIASES: &[&str] = &["various artists", "various", "va", "v.a.", "v.a"];

/// Strips Unicode combining marks via NFD decomposition ("Beyoncé" -> "Beyonce").
pub fn fold_accents(text: &str) -> String {
    if text.is_ascii() {
        return text.to_string();
    }
    text.nfd().filter(|c| !is_combining_mark(*c)).collect()
}

/// Normalizes an explicit `ALBUMARTIST` tag, collapsing common compilation aliases into
/// [`VARIOUS_ARTISTS`].
pub fn normalize_album_artist(raw: Option<&str>) -> Option<String> {
    let trimmed = raw?.trim();
    if trimmed.is_empty() {
        return None;
    }
    let lowered = trimmed.to_lowercase();
    if VARIOUS_ARTISTS_ALIASES.contains(&lowered.as_str()) {
        Some(VARIOUS_ARTISTS.to_string())
    } else {
        Some(trimmed.to_string())
    }
}

/// Trims, collapses whitespace runs into a single ASCII space, and lowercases an album title.
/// Uses string-level `to_lowercase()` so contextual casing (such as Greek final sigma `ς`)
/// matches Java/Kotlin `String.lowercase(Locale.ROOT)`.
pub fn normalize_album_title(raw: Option<&str>) -> Option<String> {
    let trimmed = raw?.trim();
    if trimmed.is_empty() {
        return None;
    }
    Some(
        trimmed
            .split_whitespace()
            .collect::<Vec<_>>()
            .join(" ")
            .to_lowercase(),
    )
}

fn is_volume_id(segment: &str) -> bool {
    let bytes = segment.as_bytes();
    bytes.len() == 9
        && bytes[4] == b'-'
        && bytes[0..4].iter().all(u8::is_ascii_hexdigit)
        && bytes[5..9].iter().all(u8::is_ascii_hexdigit)
}

fn saf_root(dir_path: &str) -> Option<(String, String)> {
    let rest = dir_path.strip_prefix("/saf/")?;
    let root_name = rest.split('/').next().unwrap_or_default().trim();
    if root_name.is_empty() {
        return None;
    }
    Some((format!("/saf/{root_name}"), root_name.to_string()))
}

fn external_root(
    dir_path: &str,
    volume_labels: &HashMap<String, String>,
    external_fallback: &str,
) -> Option<(String, String)> {
    let matched_key = volume_labels
        .keys()
        .filter(|key| {
            let trimmed = key.trim_end_matches('/');
            dir_path == trimmed
                || dir_path
                    .strip_prefix(trimmed)
                    .is_some_and(|rest| rest.starts_with('/'))
        })
        .max_by_key(|key| key.len())
        .cloned();

    let root = match matched_key {
        Some(k) => k,
        None => {
            let prefix = if dir_path.starts_with("/storage/") {
                "/storage/"
            } else if dir_path.starts_with("/mnt/media_rw/") {
                "/mnt/media_rw/"
            } else {
                return None;
            };
            let segment = dir_path
                .strip_prefix(prefix)
                .unwrap_or_default()
                .split('/')
                .next()
                .unwrap_or_default();
            if !is_volume_id(segment) {
                return None;
            }
            format!("{prefix}{segment}")
        }
    };

    let last_segment = root.rsplit('/').next().unwrap_or_default();
    let label = volume_labels
        .get(&root)
        .map(|s| s.trim())
        .filter(|s| {
            !s.is_empty() && !s.eq_ignore_ascii_case(last_segment) && !is_volume_id(s)
        })
        .unwrap_or(external_fallback);
    Some((root, label.to_string()))
}

/// Resolves the storage volume root for grouping (`/storage/emulated/0`, `/saf/<label>`,
/// external SD/USB root, or `/`).
pub fn resolve_volume_root(
    dir_path: &str,
    volume_labels: &HashMap<String, String>,
    external_fallback: &str,
) -> String {
    if dir_path == "/storage/emulated/0" || dir_path.starts_with("/storage/emulated/0/") {
        return "/storage/emulated/0".to_string();
    }
    if let Some((root, _)) = saf_root(dir_path) {
        return root;
    }
    if let Some((root, _)) = external_root(dir_path, volume_labels, external_fallback) {
        return root;
    }
    "/".to_string()
}

/// Resolves an external storage volume `(root, display_label)` pair, or `None` when not on external storage.
pub fn resolve_external_root(
    dir_path: &str,
    volume_labels: &HashMap<String, String>,
    external_fallback: &str,
) -> Option<(String, String)> {
    external_root(dir_path, volume_labels, external_fallback)
}

/// Computes the deepest common directory prefix of `paths`, clamped below by `floor`.
pub fn deepest_common_dir(paths: &[String], floor: &str) -> String {
    if paths.is_empty() {
        return floor.to_string();
    }
    if paths.len() == 1 {
        return paths[0].clone();
    }
    let split: Vec<Vec<&str>> = paths
        .iter()
        .map(|p| {
            p.trim_end_matches('/')
                .split('/')
                .filter(|s| !s.is_empty())
                .collect()
        })
        .collect();
    let min_len = split.iter().map(Vec::len).min().unwrap_or(0);
    let mut common = Vec::with_capacity(min_len);
    for i in 0..min_len {
        let seg = split[0][i];
        if split.iter().all(|parts| parts[i] == seg) {
            common.push(seg);
        } else {
            break;
        }
    }
    let candidate = if common.is_empty() {
        "/".to_string()
    } else {
        format!("/{}", common.join("/"))
    };
    let floor_slash = format!("{floor}/");
    if candidate.len() < floor.len()
        && paths
            .iter()
            .all(|p| p == floor || p.starts_with(&floor_slash))
    {
        floor.to_string()
    } else {
        candidate
    }
}

/// Lists distinct immediate child directories directly beneath `parent`, preserving first-seen order.
pub fn immediate_child_dir_paths(parent: &str, all_dirs: &[String]) -> Vec<String> {
    let prefix = if parent == "/" {
        "/".to_string()
    } else {
        format!("{parent}/")
    };
    let mut seen = HashSet::new();
    let mut children = Vec::new();
    for dir in all_dirs {
        if let Some(remainder) = dir.strip_prefix(&prefix) {
            if !remainder.is_empty() {
                let seg = remainder.split('/').next().unwrap_or_default();
                if !seg.is_empty() {
                    let child = if parent == "/" {
                        format!("/{seg}")
                    } else {
                        format!("{parent}/{seg}")
                    };
                    if seen.insert(child.clone()) {
                        children.push(child);
                    }
                }
            }
        }
    }
    children
}

/// Builds `(path, label)` breadcrumb pairs for `dir_path` (normalizing backslashes and trailing `/`).
pub fn build_breadcrumbs(
    dir_path: &str,
    volume_labels: &HashMap<String, String>,
    external_fallback: &str,
    internal_label: &str,
) -> Vec<(String, String)> {
    let replaced = dir_path.replace('\\', "/");
    let trimmed = replaced.trim_end_matches('/');
    let norm = if trimmed.is_empty() { "/" } else { trimmed };

    let (vol_root, vol_label) =
        if norm == "/storage/emulated/0" || norm.starts_with("/storage/emulated/0/") {
            ("/storage/emulated/0".to_string(), internal_label.to_string())
        } else if let Some(pair) = saf_root(norm) {
            pair
        } else if let Some(pair) = external_root(norm, volume_labels, external_fallback) {
            pair
        } else {
            ("/".to_string(), "/".to_string())
        };

    let mut crumbs = Vec::new();
    crumbs.push((vol_root.clone(), vol_label));

    let rel = norm
        .strip_prefix(&vol_root)
        .unwrap_or(norm)
        .trim_matches('/');
    if !rel.is_empty() {
        let mut acc = vol_root.trim_end_matches('/').to_string();
        for seg in rel.split('/') {
            acc = format!("{acc}/{seg}");
            crumbs.push((acc.clone(), seg.to_string()));
        }
    }
    crumbs
}

/// Formats a directory path for UI presentation without mutating page IDs or storage roots.
pub fn readable_path(
    dir_path: &str,
    volume_labels: &HashMap<String, String>,
    external_fallback: &str,
) -> String {
    if let Some(rest) = dir_path.strip_prefix("/storage/emulated/0") {
        return rest.trim_start_matches('/').to_string();
    }
    if let Some((root, label)) = saf_root(dir_path) {
        let rel = dir_path
            .strip_prefix(&root)
            .unwrap_or(dir_path)
            .trim_start_matches('/');
        return join_non_blank(&label, rel);
    }
    if let Some((root, label)) = external_root(dir_path, volume_labels, external_fallback) {
        let rel = dir_path
            .strip_prefix(&root)
            .unwrap_or(dir_path)
            .trim_start_matches('/');
        return join_non_blank(&label, rel);
    }
    if let Some(rest) = dir_path.strip_prefix("/storage/") {
        rest.to_string()
    } else {
        dir_path.trim_start_matches('/').to_string()
    }
}

fn join_non_blank(first: &str, second: &str) -> String {
    let first_ok = !first.trim().is_empty();
    let second_ok = !second.trim().is_empty();
    match (first_ok, second_ok) {
        (true, true) => format!("{first} / {second}"),
        (true, false) => first.to_string(),
        (false, true) => second.to_string(),
        (false, false) => String::new(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fold_accents_strips_diacritics_and_preserves_ascii_and_cjk() {
        assert_eq!(fold_accents("Beyoncé"), "Beyonce");
        assert_eq!(fold_accents("Motörhead — Naïve café"), "Motorhead — Naive cafe");
        assert_eq!(fold_accents("Plain ASCII 123"), "Plain ASCII 123");
        assert_eq!(fold_accents("東京"), "東京");
    }

    #[test]
    fn normalize_album_artist_collapses_va_aliases() {
        assert_eq!(normalize_album_artist(None), None);
        assert_eq!(normalize_album_artist(Some("   ")), None);
        assert_eq!(
            normalize_album_artist(Some("va")),
            Some(VARIOUS_ARTISTS.to_string())
        );
        assert_eq!(
            normalize_album_artist(Some("V.A.")),
            Some(VARIOUS_ARTISTS.to_string())
        );
        assert_eq!(
            normalize_album_artist(Some("Various")),
            Some(VARIOUS_ARTISTS.to_string())
        );
        assert_eq!(
            normalize_album_artist(Some("  Daft Punk  ")),
            Some("Daft Punk".to_string())
        );
    }

    #[test]
    fn normalize_album_title_collapses_whitespace_and_lowercases() {
        assert_eq!(normalize_album_title(None), None);
        assert_eq!(normalize_album_title(Some("  \t ")), None);
        assert_eq!(
            normalize_album_title(Some("  Random   Access\tMemories ")),
            Some("random access memories".to_string())
        );
        // Greek contextual final sigma must match across all-caps and title-case tags.
        assert_eq!(
            normalize_album_title(Some("ΟΔΟΣ")),
            normalize_album_title(Some("Οδος"))
        );
        assert_eq!(
            normalize_album_title(Some("ΟΔΟΣ")),
            Some("οδος".to_string())
        );
    }

    #[test]
    fn volume_and_external_root_resolution_matches_storage_rules() {
        let mut labels = HashMap::new();
        labels.insert("/storage/1A2B-3C4D".to_string(), "SanDisk 512G".to_string());
        assert_eq!(
            resolve_volume_root("/storage/emulated/0/Music", &labels, "SD Card"),
            "/storage/emulated/0"
        );
        assert_eq!(
            resolve_volume_root("/saf/USB Drive/DSD", &labels, "SD Card"),
            "/saf/USB Drive"
        );
        assert_eq!(
            resolve_volume_root("/storage/1A2B-3C4D/Albums", &labels, "SD Card"),
            "/storage/1A2B-3C4D"
        );
        assert_eq!(
            resolve_external_root("/storage/1A2B-3C4D/Albums", &labels, "SD Card"),
            Some(("/storage/1A2B-3C4D".to_string(), "SanDisk 512G".to_string()))
        );
        assert_eq!(
            resolve_external_root("/storage/emulated/0/Music", &labels, "SD Card"),
            None
        );
    }

    #[test]
    fn deepest_common_dir_respects_floor() {
        let paths = vec![
            "/storage/emulated/0/Music/Rock".to_string(),
            "/storage/emulated/0/Music/Jazz".to_string(),
        ];
        assert_eq!(
            deepest_common_dir(&paths, "/storage/emulated/0"),
            "/storage/emulated/0/Music"
        );
        assert_eq!(
            deepest_common_dir(&[], "/storage/emulated/0"),
            "/storage/emulated/0"
        );
        let single = vec!["/storage/emulated/0/Music".to_string()];
        assert_eq!(
            deepest_common_dir(&single, "/storage/emulated/0"),
            "/storage/emulated/0/Music"
        );
    }

    #[test]
    fn immediate_child_dirs_dedups_and_preserves_order() {
        let dirs = vec![
            "/storage/emulated/0/Music/Rock/90s".to_string(),
            "/storage/emulated/0/Music/Rock/80s".to_string(),
            "/storage/emulated/0/Music/Jazz".to_string(),
            "/storage/emulated/0/Music".to_string(),
        ];
        assert_eq!(
            immediate_child_dir_paths("/storage/emulated/0/Music", &dirs),
            vec![
                "/storage/emulated/0/Music/Rock".to_string(),
                "/storage/emulated/0/Music/Jazz".to_string(),
            ]
        );
    }

    #[test]
    fn breadcrumbs_and_readable_path_handle_internal_sd_and_saf() {
        let mut labels = HashMap::new();
        labels.insert("/storage/1A2B-3C4D".to_string(), "SanDisk 512G".to_string());

        let internal = build_breadcrumbs(
            "/storage/emulated/0/Music/FLAC\\",
            &labels,
            "SD Card",
            "Internal Storage",
        );
        assert_eq!(
            internal,
            vec![
                ("/storage/emulated/0".to_string(), "Internal Storage".to_string()),
                ("/storage/emulated/0/Music".to_string(), "Music".to_string()),
                ("/storage/emulated/0/Music/FLAC".to_string(), "FLAC".to_string()),
            ]
        );
        assert_eq!(
            readable_path("/storage/emulated/0/Music/Rock", &labels, "SD Card"),
            "Music/Rock"
        );
        assert_eq!(
            readable_path("/storage/1A2B-3C4D/Albums/Test", &labels, "SD Card"),
            "SanDisk 512G / Albums/Test"
        );
        assert_eq!(
            readable_path("/storage/DEAD-BEEF/Albums", &labels, "SD Card"),
            "SD Card / Albums"
        );
        assert_eq!(
            readable_path("/saf/USB Drive/DSD", &labels, "SD Card"),
            "USB Drive / DSD"
        );
    }
}
