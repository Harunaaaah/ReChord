//! Unencrypted HLS media playlist parser and local-path rewriter.
//!
//! Sole source of truth replacing `ManifestFile.hlsSegments` and `OfflineHls`'s
//! playlist validation, reference extraction, and local URI rewriting.

use std::collections::{HashMap, HashSet};
use std::sync::LazyLock;

use regex::Regex;

use crate::DownloadError;

static RE_EXT_X_MAP_URI: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r#"#EXT-X-MAP:.*URI="([^"]+)""#).expect("valid regex"));
static RE_ANY_URI_ATTR: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r#"URI="([^"]+)""#).expect("valid regex"));

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct HlsPlaylist {
    pub init_uri: Option<String>,
    pub media_uris: Vec<String>,
    /// Distinct segment references in download order (`init_uri` first if present).
    pub distinct_uris: Vec<String>,
}

pub fn parse_hls_playlist(playlist: &str, require_init: bool) -> Result<HlsPlaylist, DownloadError> {
    if !playlist.starts_with("#EXTM3U") {
        return Err(DownloadError::Invalid("Invalid HLS playlist".into()));
    }
    if playlist.contains("#EXT-X-KEY:") && !playlist.contains("METHOD=NONE") {
        return Err(DownloadError::Invalid(
            "Encrypted HLS cannot be saved".into(),
        ));
    }
    let init_uri = RE_EXT_X_MAP_URI
        .captures(playlist)
        .and_then(|c| c.get(1))
        .map(|m| m.as_str().to_string());
    if require_init && init_uri.is_none() {
        return Err(DownloadError::Invalid(
            "HLS playlist has no initialisation segment".into(),
        ));
    }
    let media_uris: Vec<String> = playlist
        .lines()
        .map(str::trim)
        .filter(|line| !line.is_empty() && !line.starts_with('#'))
        .map(ToString::to_string)
        .collect();

    let mut seen: HashSet<String> = HashSet::new();
    let mut distinct_uris: Vec<String> = Vec::with_capacity(media_uris.len() + 1);
    if let Some(ref init) = init_uri {
        if seen.insert(init.clone()) {
            distinct_uris.push(init.clone());
        }
    }
    for uri in &media_uris {
        if seen.insert(uri.clone()) {
            distinct_uris.push(uri.clone());
        }
    }

    if (require_init && media_uris.is_empty()) || (!require_init && distinct_uris.is_empty()) {
        return Err(DownloadError::Invalid(
            "HLS playlist has no fragments".into(),
        ));
    }

    Ok(HlsPlaylist {
        init_uri,
        media_uris,
        distinct_uris,
    })
}

pub fn rewrite_hls_playlist_local(
    playlist: &str,
    local_names: &HashMap<String, String>,
) -> String {
    let rewritten_attrs = RE_ANY_URI_ATTR.replace_all(playlist, |caps: &regex::Captures<'_>| {
        let orig = caps.get(1).map(|m| m.as_str()).unwrap_or("");
        let mapped = local_names.get(orig).map(String::as_str).unwrap_or(orig);
        format!("URI=\"{mapped}\"")
    });
    rewritten_attrs
        .split('\n')
        .map(|line| {
            let trimmed = line.trim();
            local_names
                .get(trimmed)
                .map(String::as_str)
                .unwrap_or(line)
        })
        .collect::<Vec<_>>()
        .join("\n")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_and_rewrites_hls_playlist() {
        let raw = "#EXTM3U\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:4.0,\nseg-1.m4s\n#EXTINF:4.0,\nseg-2.m4s\n#EXT-X-ENDLIST\n";
        let parsed = parse_hls_playlist(raw, true).unwrap();
        assert_eq!(parsed.init_uri.as_deref(), Some("init.mp4"));
        assert_eq!(parsed.media_uris, vec!["seg-1.m4s", "seg-2.m4s"]);
        assert_eq!(
            parsed.distinct_uris,
            vec!["init.mp4", "seg-1.m4s", "seg-2.m4s"]
        );

        let mut map = HashMap::new();
        map.insert("init.mp4".into(), "segment-00000.m4s".into());
        map.insert("seg-1.m4s".into(), "segment-00001.m4s".into());
        map.insert("seg-2.m4s".into(), "segment-00002.m4s".into());
        let local = rewrite_hls_playlist_local(raw, &map);
        assert!(local.contains("#EXT-X-MAP:URI=\"segment-00000.m4s\"\n"));
        assert!(local.contains("\nsegment-00001.m4s\n"));
        assert!(local.contains("\nsegment-00002.m4s\n"));
    }

    #[test]
    fn rejects_invalid_and_encrypted_hls() {
        assert!(parse_hls_playlist("nope", false).is_err());
        assert!(parse_hls_playlist("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128\nseg.m4s", false).is_err());
        assert!(parse_hls_playlist("#EXTM3U\n#EXT-X-KEY:METHOD=NONE\nseg.m4s", false).is_ok());
    }
}
