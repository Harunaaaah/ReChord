use std::collections::HashMap;
use std::sync::LazyLock;

use regex::Regex;
use serde::{Deserialize, Serialize};

use crate::util::{parse_release_date, parse_year};

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct PlaylistEntry {
    pub location: String,
    pub title: Option<String>,
    pub artist: Option<String>,
    pub track_number: Option<i32>,
    pub clip_start_ms: Option<i64>,
    pub clip_end_ms: Option<i64>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct ParsedPlaylist {
    pub title: Option<String>,
    pub entries: Vec<PlaylistEntry>,
    pub album_artist: Option<String>,
    pub year: Option<i32>,
    pub release_date: Option<String>,
    pub genre: Option<String>,
}

static CUE_FILE_RE: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r#"(?i)^\s*FILE\s+(?:"([^"]+)"|(\S+))\s+(WAVE|MP3|AIFF|FLAC|BINARY|MOTOROLA)\s*$"#)
        .expect("cue file regex")
});
static CUE_TRACK_RE: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"(?i)^\s*TRACK\s+(\d+)\s+(\S+)").expect("cue track regex"));
static CUE_INDEX_RE: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"(?i)^\s*INDEX\s+(\d+)\s+(\d+):(\d{1,2}):(\d{1,2})").expect("cue index regex")
});
static CUE_QUOTED_RE: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r#"(?i)^\s*(TITLE|PERFORMER)\s+(?:"([^"]*)"|(.+))$"#).expect("cue quoted regex")
});
static CUE_REM_RE: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r#"(?i)^\s*REM\s+(DATE|GENRE)\s+(?:"([^"]*)"|(.+))$"#).expect("cue rem regex")
});
static XSPF_TRACK_RE: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"(?is)<track\b[^>]*>(.*?)</track>").expect("xspf track regex"));
static XSPF_LOC_RE: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"(?is)<location>(.*?)</location>").expect("xspf loc regex"));
static XSPF_TITLE_RE: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"(?is)<title>(.*?)</title>").expect("xspf title regex"));
static XSPF_CREATOR_RE: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"(?is)<creator>(.*?)</creator>").expect("xspf creator regex"));
static WPL_MEDIA_RE: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r#"(?is)<media\b[^>]*\bsrc\s*=\s*(?:"([^"]+)"|'([^']+)')"#).expect("wpl media regex")
});

/// Parses `.m3u`, `.m3u8`, `.pls`, `.xspf`, `.wpl`, `.zpl`, or `.cue` content.
pub fn parse_playlist(content: &str, file_name: Option<&str>) -> ParsedPlaylist {
    let cleaned = content.strip_prefix('\u{FEFF}').unwrap_or(content);
    let ext = file_name
        .and_then(|n| n.rsplit_once('.').map(|(_, e)| e.to_ascii_lowercase()))
        .unwrap_or_default();
    let trimmed = cleaned.trim_start();
    let trimmed_low = trimmed.chars().take(64).collect::<String>().to_ascii_lowercase();

    if ext == "cue" || looks_like_cue(cleaned) {
        parse_cue(cleaned)
    } else if ext == "pls" || trimmed_low.starts_with("[playlist]") {
        parse_pls(cleaned)
    } else if ext == "xspf" || trimmed_low.contains("<playlist") {
        parse_xspf(cleaned)
    } else if ext == "wpl" || ext == "zpl" || trimmed_low.contains("<smil") {
        parse_wpl(cleaned)
    } else {
        parse_m3u(cleaned)
    }
}

fn looks_like_cue(content: &str) -> bool {
    let mut has_file = false;
    let mut has_track = false;
    for line in content.lines().take(64) {
        if CUE_FILE_RE.is_match(line) {
            has_file = true;
        }
        if CUE_TRACK_RE.is_match(line) {
            has_track = true;
        }
        if has_file && has_track {
            return true;
        }
    }
    false
}

pub fn parse_m3u(content: &str) -> ParsedPlaylist {
    let mut playlist_title = None;
    let mut pending_title: Option<String> = None;
    let mut pending_artist: Option<String> = None;
    let mut entries = Vec::new();

    for raw in content.lines() {
        let line = raw.trim();
        if line.is_empty() {
            continue;
        }
        if line.starts_with('#') {
            if let Some(rest) = strip_prefix_ignore_ascii_case(line, "#PLAYLIST:") {
                let t = rest.trim();
                if !t.is_empty() {
                    playlist_title = Some(t.to_string());
                }
            } else if let Some(rest) = strip_prefix_ignore_ascii_case(line, "#EXTINF:") {
                if let Some((_, meta)) = rest.split_once(',') {
                    let meta = meta.trim();
                    if !meta.is_empty() {
                        if let Some((a, t)) = meta.split_once(" - ") {
                            pending_artist = (!a.trim().is_empty()).then(|| a.trim().to_string());
                            pending_title = (!t.trim().is_empty()).then(|| t.trim().to_string());
                        } else {
                            pending_artist = None;
                            pending_title = Some(meta.to_string());
                        }
                    }
                }
            }
            continue;
        }
        entries.push(PlaylistEntry {
            location: line.to_string(),
            title: pending_title.take(),
            artist: pending_artist.take(),
            track_number: None,
            clip_start_ms: None,
            clip_end_ms: None,
        });
    }

    ParsedPlaylist {
        title: playlist_title,
        entries,
        album_artist: None,
        year: None,
        release_date: None,
        genre: None,
    }
}

pub fn parse_pls(content: &str) -> ParsedPlaylist {
    let mut playlist_title: Option<String> = None;
    let mut files: HashMap<i32, String> = HashMap::new();
    let mut titles: HashMap<i32, String> = HashMap::new();

    for raw in content.lines() {
        let line = raw.trim();
        if line.is_empty()
            || line.starts_with('#')
            || line.starts_with(';')
            || line.starts_with('[')
        {
            continue;
        }
        let Some((k, v)) = line.split_once('=') else {
            continue;
        };
        let k_low = k.trim().to_ascii_lowercase();
        let val = v.trim();
        if val.is_empty() {
            continue;
        }
        if k_low == "playlistname" || k_low == "x-gnome-title" {
            playlist_title = Some(val.to_string());
        } else if let Some(num) = k_low.strip_prefix("file").and_then(|s| s.parse::<i32>().ok()) {
            files.insert(num, val.to_string());
        } else if let Some(num) = k_low.strip_prefix("title").and_then(|s| s.parse::<i32>().ok()) {
            titles.insert(num, val.to_string());
        }
    }

    let mut keys: Vec<i32> = files.keys().copied().collect();
    keys.sort_unstable();
    let entries = keys
        .into_iter()
        .map(|k| {
            let raw_title = titles.remove(&k);
            let (artist, title) = match raw_title {
                Some(ref s) if s.contains(" - ") => {
                    let (a, t) = s.split_once(" - ").unwrap();
                    (
                        (!a.trim().is_empty()).then(|| a.trim().to_string()),
                        (!t.trim().is_empty()).then(|| t.trim().to_string()),
                    )
                }
                other => (None, other),
            };
            PlaylistEntry {
                location: files.remove(&k).unwrap_or_default(),
                title,
                artist,
                track_number: Some(k),
                clip_start_ms: None,
                clip_end_ms: None,
            }
        })
        .collect();

    ParsedPlaylist {
        title: playlist_title,
        entries,
        album_artist: None,
        year: None,
        release_date: None,
        genre: None,
    }
}

pub fn parse_xspf(content: &str) -> ParsedPlaylist {
    let before_track_list = content
        .find("<trackList")
        .or_else(|| content.find("<tracklist"))
        .map(|idx| &content[..idx])
        .unwrap_or(content);
    let playlist_title = XSPF_TITLE_RE
        .captures(before_track_list)
        .and_then(|c| c.get(1))
        .map(|m| xml_unescape(m.as_str().trim()))
        .filter(|s| !s.is_empty());

    let mut entries = Vec::new();
    for caps in XSPF_TRACK_RE.captures_iter(content) {
        let block = &caps[1];
        let Some(loc) = XSPF_LOC_RE
            .captures(block)
            .and_then(|c| c.get(1))
            .map(|m| xml_unescape(m.as_str().trim()))
            .filter(|s| !s.is_empty())
        else {
            continue;
        };
        let title = XSPF_TITLE_RE
            .captures(block)
            .and_then(|c| c.get(1))
            .map(|m| xml_unescape(m.as_str().trim()))
            .filter(|s| !s.is_empty());
        let artist = XSPF_CREATOR_RE
            .captures(block)
            .and_then(|c| c.get(1))
            .map(|m| xml_unescape(m.as_str().trim()))
            .filter(|s| !s.is_empty());
        entries.push(PlaylistEntry {
            location: loc,
            title,
            artist,
            track_number: None,
            clip_start_ms: None,
            clip_end_ms: None,
        });
    }
    ParsedPlaylist {
        title: playlist_title,
        entries,
        album_artist: None,
        year: None,
        release_date: None,
        genre: None,
    }
}

pub fn parse_wpl(content: &str) -> ParsedPlaylist {
    let head = content
        .find("</head>")
        .or_else(|| content.find("</HEAD>"))
        .map(|idx| &content[..idx])
        .unwrap_or("");
    let playlist_title = XSPF_TITLE_RE
        .captures(head)
        .and_then(|c| c.get(1))
        .map(|m| xml_unescape(m.as_str().trim()))
        .filter(|s| !s.is_empty());

    let entries = WPL_MEDIA_RE
        .captures_iter(content)
        .filter_map(|c| c.get(1).or_else(|| c.get(2)))
        .map(|m| xml_unescape(m.as_str().trim()))
        .filter(|s| !s.is_empty())
        .map(|location| PlaylistEntry {
            location,
            title: None,
            artist: None,
            track_number: None,
            clip_start_ms: None,
            clip_end_ms: None,
        })
        .collect();
    ParsedPlaylist {
        title: playlist_title,
        entries,
        album_artist: None,
        year: None,
        release_date: None,
        genre: None,
    }
}

pub fn parse_cue(content: &str) -> ParsedPlaylist {
    let mut album_title: Option<String> = None;
    let mut album_artist: Option<String> = None;
    let mut year: Option<i32> = None;
    let mut release_date: Option<String> = None;
    let mut genre: Option<String> = None;

    let mut current_file: Option<String> = None;
    let mut in_track = false;
    let mut in_audio_track = false;
    let mut entries: Vec<PlaylistEntry> = Vec::new();
    let mut cur_track: Option<PlaylistEntry> = None;

    let flush_track = |cur: &mut Option<PlaylistEntry>, out: &mut Vec<PlaylistEntry>| {
        if let Some(entry) = cur.take() {
            if !entry.location.is_empty() {
                out.push(entry);
            }
        }
    };

    for raw in content.lines() {
        let line = raw.trim();
        if line.is_empty() {
            continue;
        }
        if let Some(caps) = CUE_FILE_RE.captures(line) {
            let next_file = caps
                .get(1)
                .or_else(|| caps.get(2))
                .map(|m| m.as_str().trim().to_string());
            // EAC gap-appended layout: TRACK N + INDEX 00 appear before FILE, and INDEX 01
            // appears after FILE. Keep an un-indexed pending track open so INDEX 01 binds it
            // to the newly declared FILE instead of flushing it onto the previous FILE.
            if let Some(ref trk) = cur_track {
                if trk.clip_start_ms.is_some() {
                    flush_track(&mut cur_track, &mut entries);
                    in_track = false;
                    in_audio_track = false;
                }
            } else {
                in_track = false;
                in_audio_track = false;
            }
            current_file = next_file;
            continue;
        }
        if let Some(caps) = CUE_TRACK_RE.captures(line) {
            flush_track(&mut cur_track, &mut entries);
            in_track = true;
            let track_type = caps.get(2).map(|m| m.as_str()).unwrap_or("");
            in_audio_track = track_type.eq_ignore_ascii_case("AUDIO");
            if in_audio_track {
                let num = caps.get(1).and_then(|m| m.as_str().parse::<i32>().ok());
                cur_track = Some(PlaylistEntry {
                    location: current_file.clone().unwrap_or_default(),
                    title: None,
                    artist: None,
                    track_number: num,
                    clip_start_ms: None,
                    clip_end_ms: None,
                });
            }
            continue;
        }
        if let Some(caps) = CUE_INDEX_RE.captures(line) {
            if in_audio_track {
                if let Some(ref mut trk) = cur_track {
                    let idx_num: i32 = caps[1].parse().unwrap_or(0);
                    if idx_num == 1 {
                        let mins: i64 = caps[2].parse().unwrap_or(0);
                        let secs: i64 = caps[3].parse().unwrap_or(0);
                        let frames: i64 = caps[4].parse().unwrap_or(0);
                        let ms = (mins * 60 + secs) * 1000 + (frames * 1000) / 75;
                        trk.clip_start_ms = Some(ms);
                        if let Some(ref f) = current_file {
                            trk.location = f.clone();
                        }
                    }
                }
            }
            continue;
        }
        if let Some(caps) = CUE_QUOTED_RE.captures(line) {
            let key = caps[1].to_ascii_uppercase();
            let val = caps
                .get(2)
                .or_else(|| caps.get(3))
                .map(|m| m.as_str().trim().to_string())
                .filter(|s| !s.is_empty());
            if in_track {
                if in_audio_track {
                    if let Some(ref mut trk) = cur_track {
                        match key.as_str() {
                            "TITLE" => trk.title = val,
                            "PERFORMER" => trk.artist = val,
                            _ => {}
                        }
                    }
                }
            } else {
                match key.as_str() {
                    "TITLE" => album_title = val,
                    "PERFORMER" => album_artist = val,
                    _ => {}
                }
            }
            continue;
        }
        if !in_track {
            if let Some(caps) = CUE_REM_RE.captures(line) {
                let key = caps[1].to_ascii_uppercase();
                let val = caps
                    .get(2)
                    .or_else(|| caps.get(3))
                    .map(|m| m.as_str().trim().to_string())
                    .filter(|s| !s.is_empty());
                if let Some(v) = val {
                    match key.as_str() {
                        "DATE" => {
                            release_date = parse_release_date(Some(&v));
                            year = parse_year(Some(&v));
                        }
                        "GENRE" => genre = Some(v),
                        _ => {}
                    }
                }
            }
        }
    }
    flush_track(&mut cur_track, &mut entries);

    // Fill clip_end_ms for consecutive tracks sharing the same FILE container.
    for i in 0..entries.len().saturating_sub(1) {
        if entries[i].location == entries[i + 1].location {
            if let Some(next_start) = entries[i + 1].clip_start_ms {
                entries[i].clip_end_ms = Some(next_start);
            }
        }
    }

    // If every track references its own distinct file with INDEX 01 00:00:00, clear clipStartMs.
    let mut file_counts: HashMap<String, usize> = HashMap::new();
    for e in &entries {
        *file_counts.entry(e.location.clone()).or_insert(0) += 1;
    }
    for e in &mut entries {
        if file_counts.get(&e.location).copied().unwrap_or(0) == 1 && e.clip_start_ms == Some(0) {
            e.clip_start_ms = None;
            e.clip_end_ms = None;
        }
        if e.artist.is_none() {
            e.artist = album_artist.clone();
        }
    }

    ParsedPlaylist {
        title: album_title,
        entries,
        album_artist,
        year,
        release_date,
        genre,
    }
}

fn strip_prefix_ignore_ascii_case<'a>(s: &'a str, prefix: &str) -> Option<&'a str> {
    if s.len() < prefix.len() || !s.is_char_boundary(prefix.len()) {
        return None;
    }
    s[..prefix.len()]
        .eq_ignore_ascii_case(prefix)
        .then(|| &s[prefix.len()..])
}

/// Single-pass XML entity decoder (handles named + decimal/hex numeric entities without double-decoding).
fn xml_unescape(s: &str) -> String {
    if !s.contains('&') {
        return s.to_string();
    }
    let mut out = String::with_capacity(s.len());
    let mut rest = s;
    while let Some(amp) = rest.find('&') {
        out.push_str(&rest[..amp]);
        let after = &rest[amp + 1..];
        if let Some(semi) = after.find(';') {
            let entity = &after[..semi];
            let decoded = match entity {
                "amp" => Some('&'),
                "lt" => Some('<'),
                "gt" => Some('>'),
                "quot" => Some('"'),
                "apos" => Some('\''),
                _ if entity.starts_with("#x") || entity.starts_with("#X") => {
                    u32::from_str_radix(&entity[2..], 16)
                        .ok()
                        .and_then(char::from_u32)
                }
                _ if entity.starts_with('#') => entity[1..]
                    .parse::<u32>()
                    .ok()
                    .and_then(char::from_u32),
                _ => None,
            };
            if let Some(ch) = decoded {
                out.push(ch);
                rest = &after[semi + 1..];
                continue;
            }
        }
        out.push('&');
        rest = after;
    }
    out.push_str(rest);
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_single_file_cue_sheet_with_clip_boundaries() {
        let cue = r#"
REM GENRE Jazz
REM DATE 1959
PERFORMER "Miles Davis"
TITLE "Kind of Blue"
FILE "Kind of Blue.flac" WAVE
  TRACK 01 AUDIO
    TITLE "So What"
    INDEX 01 00:00:00
  TRACK 02 AUDIO
    TITLE "Freddie Freeloader"
    INDEX 01 09:22:37
"#;
        let parsed = parse_playlist(cue, Some("album.cue"));
        assert_eq!(parsed.title.as_deref(), Some("Kind of Blue"));
        assert_eq!(parsed.album_artist.as_deref(), Some("Miles Davis"));
        assert_eq!(parsed.year, Some(1959));
        assert_eq!(parsed.genre.as_deref(), Some("Jazz"));
        assert_eq!(parsed.entries.len(), 2);
        assert_eq!(parsed.entries[0].clip_start_ms, Some(0));
        assert_eq!(parsed.entries[0].clip_end_ms, Some(562_493));
        assert_eq!(parsed.entries[1].clip_start_ms, Some(562_493));
        assert_eq!(parsed.entries[1].clip_end_ms, None);
    }

    #[test]
    fn parses_eac_gap_appended_cue_and_ignores_data_tracks() {
        let cue = r#"
FILE "01.wav" WAVE
  TRACK 01 AUDIO
    TITLE "Track One"
    INDEX 01 00:00:00
  TRACK 02 AUDIO
    TITLE "Track Two"
    INDEX 00 03:10:00
FILE "02.wav" WAVE
    INDEX 01 00:00:00
  TRACK 03 MODE1/2352
    TITLE "Bonus Data"
    INDEX 01 04:00:00
"#;
        let parsed = parse_playlist(cue, Some("eac.cue"));
        assert_eq!(parsed.entries.len(), 2);
        assert_eq!(parsed.entries[0].location, "01.wav");
        assert_eq!(parsed.entries[0].title.as_deref(), Some("Track One"));
        assert_eq!(parsed.entries[1].location, "02.wav");
        assert_eq!(parsed.entries[1].title.as_deref(), Some("Track Two"));
    }

    #[test]
    fn xml_unescape_single_pass_and_numeric_entities() {
        let xspf = "<playlist><trackList><track><location>a&amp;lt;b&#39;c&#x20;d.flac</location></track></trackList></playlist>";
        let parsed = parse_playlist(xspf, Some("list.xspf"));
        assert_eq!(parsed.entries.len(), 1);
        assert_eq!(parsed.entries[0].location, "a&lt;b'c d.flac");
    }

    #[test]
    fn parses_m3u8_extinf() {
        let m3u = "#EXTM3U\n#PLAYLIST:Favorites\n#EXTINF:210,Daft Punk - Digital Love\n01.flac\n";
        let parsed = parse_playlist(m3u, Some("fav.m3u8"));
        assert_eq!(parsed.title.as_deref(), Some("Favorites"));
        assert_eq!(parsed.entries.len(), 1);
        assert_eq!(parsed.entries[0].artist.as_deref(), Some("Daft Punk"));
        assert_eq!(parsed.entries[0].title.as_deref(), Some("Digital Love"));
    }
}
