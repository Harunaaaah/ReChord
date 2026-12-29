//! Pure download folder/filename path template parser, validator, and UTF-8 renderer.
//!
//! Sole source of truth replacing `DownloadPathTemplate.kt`'s parser, validator,
//! sanitiser, UTF-8 byte-boundary truncator, Levenshtein tag suggester, and renderer.

use std::sync::LazyLock;

use regex::Regex;

pub const DEFAULT_TEMPLATE: &str = "{albumartist}/{album}/{artist} - {title}";
pub const DEFAULT_PLAYLIST_TEMPLATE: &str = "Playlists/{playlist}/{tracknumber} - {artist} - {title}";

pub const ALLOWED_TAGS: &[&str] = &[
    "artist",
    "albumartist",
    "title",
    "album",
    "tracknumber",
    "playlist",
];

pub const MAX_FOLDER_BYTES: usize = 100;
pub const MAX_STEM_BYTES: usize = 180;
pub const MAX_FILE_NAME_BYTES: usize = 255;

static RE_ILLEGAL_CHARS: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r#"[\\/:*?"<>|\x00-\x1F]"#).expect("valid regex"));
static RE_WHITESPACE: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"(?-u:\s)+").expect("valid regex"));
static RE_SEPARATOR_ONLY: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"^(?:(?-u:\s)|[\-–—_.,])+$").expect("valid regex"));
static RE_DRIVE_OR_SCHEME: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"^[A-Za-z][A-Za-z0-9+.\-]*:").expect("valid regex"));
static RE_YEAR_TOKEN: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"^\d{4}$").expect("valid regex"));
static RE_TRACK_COUNT_TOKEN: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"^\d+\s+(song|songs|track|tracks)$").expect("valid regex"));

const RESERVED_DEVICE_NAMES: &[&str] = &[
    "CON", "PRN", "AUX", "NUL", "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8",
    "COM9", "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
];

const RELEASE_TYPE_TOKENS: &[&str] = &[
    "album",
    "single",
    "ep",
    "compilation",
    "live",
    "playlist",
];

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TemplateMetadata {
    pub title: String,
    pub artist: String,
    pub album_artist: Option<String>,
    pub album: Option<String>,
    pub track_number: Option<i32>,
    pub playlist: Option<String>,
    pub id: String,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RenderedPath {
    pub folders: Vec<String>,
    pub file_name: String,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum TemplateValidationError {
    Empty,
    LeadingSlash,
    TrailingSlash,
    EmptySegment,
    ParentTraversal,
    DriveOrSchemePrefix,
    UnclosedBrace,
    StrayClosingBrace,
    NestedBrace,
    EmptyTag,
    UnknownTag {
        found: String,
        suggestion: Option<String>,
    },
    IllegalCharacter {
        ch: String,
    },
    MissingUniqueTag,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TemplateValidationWarning {
    PlaylistTagInSongTemplate,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TemplateValidationResult {
    pub error: Option<TemplateValidationError>,
    pub warning: Option<TemplateValidationWarning>,
}

impl TemplateValidationResult {
    pub fn is_valid(&self) -> bool {
        self.error.is_none()
    }
}

enum Token {
    Literal(String),
    Tag(String),
}

struct ParsedSegment {
    tokens: Vec<Token>,
    error: Option<TemplateValidationError>,
}

pub fn validate_template(raw_template: &str, is_playlist: bool) -> TemplateValidationResult {
    let template = raw_template.trim();
    if template.is_empty() {
        return TemplateValidationResult {
            error: Some(TemplateValidationError::Empty),
            warning: None,
        };
    }
    if template.starts_with('/') {
        return TemplateValidationResult {
            error: Some(TemplateValidationError::LeadingSlash),
            warning: None,
        };
    }
    if template.ends_with('/') {
        return TemplateValidationResult {
            error: Some(TemplateValidationError::TrailingSlash),
            warning: None,
        };
    }
    if RE_DRIVE_OR_SCHEME.is_match(template) {
        return TemplateValidationResult {
            error: Some(TemplateValidationError::DriveOrSchemePrefix),
            warning: None,
        };
    }

    let segments: Vec<&str> = template.split('/').collect();
    let last_idx = segments.len() - 1;
    let mut uses_playlist_tag = false;
    let mut last_segment_has_unique_tag = false;

    for (index, segment) in segments.iter().enumerate() {
        let trimmed = segment.trim();
        if trimmed.is_empty() {
            return TemplateValidationResult {
                error: Some(TemplateValidationError::EmptySegment),
                warning: None,
            };
        }
        if trimmed == ".." || trimmed == "." {
            return TemplateValidationResult {
                error: Some(TemplateValidationError::ParentTraversal),
                warning: None,
            };
        }

        let parsed = parse_segment(segment);
        if let Some(err) = parsed.error {
            return TemplateValidationResult {
                error: Some(err),
                warning: None,
            };
        }

        for token in parsed.tokens {
            match token {
                Token::Literal(text) => {
                    if let Some(bad) = text.chars().find(|&c| is_illegal_template_char(c)) {
                        return TemplateValidationResult {
                            error: Some(TemplateValidationError::IllegalCharacter {
                                ch: bad.to_string(),
                            }),
                            warning: None,
                        };
                    }
                }
                Token::Tag(name) => {
                    if !ALLOWED_TAGS.contains(&name.as_str()) {
                        return TemplateValidationResult {
                            error: Some(TemplateValidationError::UnknownTag {
                                suggestion: suggest_tag(&name),
                                found: name,
                            }),
                            warning: None,
                        };
                    }
                    if name == "playlist" {
                        uses_playlist_tag = true;
                    }
                    if index == last_idx && name == "title" {
                        last_segment_has_unique_tag = true;
                    }
                }
            }
        }
    }

    if !last_segment_has_unique_tag {
        return TemplateValidationResult {
            error: Some(TemplateValidationError::MissingUniqueTag),
            warning: None,
        };
    }

    let warning = if !is_playlist && uses_playlist_tag {
        Some(TemplateValidationWarning::PlaylistTagInSongTemplate)
    } else {
        None
    };
    TemplateValidationResult {
        error: None,
        warning,
    }
}

pub fn effective_template(raw_template: Option<&str>, is_playlist: bool) -> String {
    let candidate = raw_template
        .map(str::trim)
        .unwrap_or("")
        .replace("{track}", "{tracknumber}");
    if !candidate.is_empty() && validate_template(&candidate, is_playlist).is_valid() {
        candidate
    } else if is_playlist {
        DEFAULT_PLAYLIST_TEMPLATE.to_string()
    } else {
        DEFAULT_TEMPLATE.to_string()
    }
}

pub fn extract_album_artist_from_subtitle(subtitle: Option<&str>) -> Option<String> {
    let raw = subtitle?;
    if raw.trim().is_empty() {
        return None;
    }
    for part in raw.split(['•', '·']).map(str::trim).filter(|s| !s.is_empty()) {
        let lower = part.to_lowercase();
        if !RELEASE_TYPE_TOKENS.contains(&lower.as_str())
            && !RE_YEAR_TOKEN.is_match(part)
            && !RE_TRACK_COUNT_TOKEN.is_match(&lower)
        {
            return Some(part.to_string());
        }
    }
    None
}

pub fn render_template(
    template: Option<&str>,
    meta: &TemplateMetadata,
    extension: &str,
    is_playlist: bool,
) -> RenderedPath {
    let active = effective_template(template, is_playlist);
    let segments: Vec<&str> = active.split('/').collect();
    let mut folders = Vec::new();
    for seg in &segments[..segments.len() - 1] {
        let rendered = render_segment(seg, meta, MAX_FOLDER_BYTES);
        if !rendered.is_empty() {
            folders.push(rendered);
        }
    }
    let mut stem = render_segment(segments[segments.len() - 1], meta, MAX_STEM_BYTES);
    if stem.is_empty() {
        stem = truncate_utf8(&sanitise_segment(&meta.id), MAX_STEM_BYTES);
        if stem.is_empty() {
            stem = "track".to_string();
        }
    }
    let clean_ext = extension.trim().trim_start_matches('.');
    let file_name = if clean_ext.is_empty() {
        stem
    } else {
        format!("{stem}.{clean_ext}")
    };
    RenderedPath { folders, file_name }
}

pub fn sanitise_segment(raw: &str) -> String {
    let no_illegal = RE_ILLEGAL_CHARS.replace_all(raw, " ");
    let collapsed = RE_WHITESPACE.replace_all(&no_illegal, " ");
    let cleaned = collapsed.trim().trim_matches('.').trim();
    if cleaned.is_empty() {
        return String::new();
    }
    let upper = cleaned.to_ascii_uppercase();
    let base = upper.split('.').next().unwrap_or("");
    if RESERVED_DEVICE_NAMES.contains(&base) {
        format!("{cleaned}_")
    } else {
        cleaned.to_string()
    }
}

pub fn truncate_utf8(input: &str, max_bytes: usize) -> String {
    if max_bytes == 0 || input.is_empty() {
        return String::new();
    }
    if input.len() <= max_bytes {
        return input.to_string();
    }
    let mut end = 0usize;
    for (idx, ch) in input.char_indices() {
        let next = idx + ch.len_utf8();
        if next > max_bytes {
            break;
        }
        end = next;
    }
    input[..end]
        .trim_end()
        .trim_end_matches('.')
        .trim_end()
        .to_string()
}

/// Formats `stem (suffix).ext` guaranteed to fit within `max_bytes` UTF-8 bytes.
pub fn format_numbered_file_name(name: &str, suffix: u32, max_bytes: usize) -> String {
    let (stem, extension) = match name.rfind('.') {
        Some(dot) if dot > 0 => (&name[..dot], &name[dot..]),
        _ => (name, ""),
    };
    let tag = format!(" ({suffix})");
    let allowed_stem_bytes = max_bytes
        .saturating_sub(extension.len())
        .saturating_sub(tag.len())
        .max(1);
    let mut fitted = truncate_utf8(stem, allowed_stem_bytes);
    if fitted.is_empty() {
        fitted = "track".to_string();
    }
    format!("{fitted}{tag}{extension}")
}

struct ResolvedPart {
    text: String,
    is_tag: bool,
    is_empty_tag: bool,
}

fn render_segment(segment: &str, meta: &TemplateMetadata, max_bytes: usize) -> String {
    let tokens = parse_segment(segment).tokens;
    if tokens.is_empty() {
        return String::new();
    }

    let resolved: Vec<ResolvedPart> = tokens
        .into_iter()
        .map(|tok| match tok {
            Token::Literal(text) => ResolvedPart {
                text,
                is_tag: false,
                is_empty_tag: false,
            },
            Token::Tag(name) => {
                let value = sanitise_segment(&value_for_tag(&name, meta));
                let empty = value.is_empty();
                ResolvedPart {
                    text: value,
                    is_tag: true,
                    is_empty_tag: empty,
                }
            }
        })
        .collect();

    let mut kept: Vec<ResolvedPart> = Vec::with_capacity(resolved.len());
    let mut i = 0usize;
    while i < resolved.len() {
        if resolved[i].is_empty_tag {
            let next_is_sep = resolved
                .get(i + 1)
                .is_some_and(|n| !n.is_tag && is_separator_literal(&n.text));
            if next_is_sep {
                i += 2;
                continue;
            }
            if kept
                .last()
                .is_some_and(|p| !p.is_tag && is_separator_literal(&p.text))
            {
                kept.pop();
            }
            i += 1;
            continue;
        }
        kept.push(ResolvedPart {
            text: resolved[i].text.clone(),
            is_tag: resolved[i].is_tag,
            is_empty_tag: resolved[i].is_empty_tag,
        });
        i += 1;
    }

    let mut start = 0usize;
    while start < kept.len() && !kept[start].is_tag && is_separator_literal(&kept[start].text) {
        start += 1;
    }
    let mut end = kept.len();
    while end > start && !kept[end - 1].is_tag && is_separator_literal(&kept[end - 1].text) {
        end -= 1;
    }

    let mut joined = String::new();
    for part in &kept[start..end] {
        joined.push_str(&part.text);
    }
    let sanitised = sanitise_segment(&joined);
    truncate_utf8(&sanitised, max_bytes)
}

fn is_separator_literal(text: &str) -> bool {
    !text.is_empty() && RE_SEPARATOR_ONLY.is_match(text)
}

fn value_for_tag(name: &str, meta: &TemplateMetadata) -> String {
    match name {
        "artist" => meta.artist.clone(),
        "albumartist" => meta.album_artist.clone().unwrap_or_default(),
        "title" => meta.title.clone(),
        "album" => meta.album.clone().unwrap_or_default(),
        "tracknumber" => meta
            .track_number
            .filter(|&n| n > 0)
            .map(|n| format!("{n:02}"))
            .unwrap_or_default(),
        "playlist" => meta.playlist.clone().unwrap_or_default(),
        _ => String::new(),
    }
}

fn parse_segment(segment: &str) -> ParsedSegment {
    let mut tokens = Vec::new();
    let mut literal = String::new();
    let bytes = segment.as_bytes();
    let mut i = 0usize;
    while i < bytes.len() {
        let ch = segment[i..].chars().next().unwrap();
        match ch {
            '{' => {
                if !literal.is_empty() {
                    tokens.push(Token::Literal(std::mem::take(&mut literal)));
                }
                let Some(rel_close) = segment[i + 1..].find('}') else {
                    return ParsedSegment {
                        tokens: Vec::new(),
                        error: Some(TemplateValidationError::UnclosedBrace),
                    };
                };
                let close = i + 1 + rel_close;
                let inner = &segment[i + 1..close];
                if inner.contains('{') {
                    return ParsedSegment {
                        tokens: Vec::new(),
                        error: Some(TemplateValidationError::NestedBrace),
                    };
                }
                if inner.is_empty() {
                    return ParsedSegment {
                        tokens: Vec::new(),
                        error: Some(TemplateValidationError::EmptyTag),
                    };
                }
                tokens.push(Token::Tag(inner.to_string()));
                i = close + 1;
            }
            '}' => {
                return ParsedSegment {
                    tokens: Vec::new(),
                    error: Some(TemplateValidationError::StrayClosingBrace),
                };
            }
            _ => {
                literal.push(ch);
                i += ch.len_utf8();
            }
        }
    }
    if !literal.is_empty() {
        tokens.push(Token::Literal(literal));
    }
    ParsedSegment {
        tokens,
        error: None,
    }
}

fn is_illegal_template_char(ch: char) -> bool {
    (ch as u32) < 0x20 || matches!(ch, '\\' | ':' | '*' | '?' | '"' | '<' | '>' | '|')
}

pub fn suggest_tag(found: &str) -> Option<String> {
    let lower = found.to_lowercase();
    if matches!(lower.as_str(), "track" | "trackno" | "tracknum") {
        return Some("tracknumber".to_string());
    }
    if let Some(&exact) = ALLOWED_TAGS.iter().find(|&&t| t == lower) {
        return Some(exact.to_string());
    }
    let mut best: Option<&str> = None;
    let mut best_dist = usize::MAX;
    for &candidate in ALLOWED_TAGS {
        let d = levenshtein(&lower, candidate);
        if d < best_dist {
            best_dist = d;
            best = Some(candidate);
        }
    }
    best.filter(|_| best_dist <= 2).map(ToString::to_string)
}

fn levenshtein(a: &str, b: &str) -> usize {
    let a_chars: Vec<char> = a.chars().collect();
    let b_chars: Vec<char> = b.chars().collect();
    if a_chars == b_chars {
        return 0;
    }
    if a_chars.is_empty() {
        return b_chars.len();
    }
    if b_chars.is_empty() {
        return a_chars.len();
    }
    let mut prev: Vec<usize> = (0..=b_chars.len()).collect();
    let mut curr = vec![0usize; b_chars.len() + 1];
    for (i, &ac) in a_chars.iter().enumerate() {
        curr[0] = i + 1;
        for (j, &bc) in b_chars.iter().enumerate() {
            let cost = usize::from(ac != bc);
            curr[j + 1] = (curr[j] + 1)
                .min(prev[j + 1] + 1)
                .min(prev[j] + cost);
        }
        std::mem::swap(&mut prev, &mut curr);
    }
    prev[b_chars.len()]
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn validates_errors_warnings_and_suggestions() {
        assert_eq!(
            validate_template("", false).error,
            Some(TemplateValidationError::Empty)
        );
        assert_eq!(
            validate_template("/foo/{title}", false).error,
            Some(TemplateValidationError::LeadingSlash)
        );
        assert_eq!(
            validate_template("C:/{title}", false).error,
            Some(TemplateValidationError::DriveOrSchemePrefix)
        );
        assert_eq!(
            validate_template("../{title}", false).error,
            Some(TemplateValidationError::ParentTraversal)
        );
        assert_eq!(
            validate_template("{artst} - {title}", false).error,
            Some(TemplateValidationError::UnknownTag {
                found: "artst".into(),
                suggestion: Some("artist".into())
            })
        );
        let warn_res = validate_template("{playlist}/{title}", false);
        assert!(warn_res.is_valid());
        assert_eq!(
            warn_res.warning,
            Some(TemplateValidationWarning::PlaylistTagInSongTemplate)
        );
        assert_eq!(
            effective_template(Some("{track} - {title}"), false),
            "{tracknumber} - {title}"
        );
    }

    #[test]
    fn renders_paths_sanitises_reserved_names_and_truncates_utf8() {
        let meta = TemplateMetadata {
            title: "夜に駆ける 🎵".into(),
            artist: "YOASOBI".into(),
            album_artist: Some("CON".into()),
            album: None,
            track_number: Some(3),
            playlist: None,
            id: "abc".into(),
        };
        let rendered = render_template(
            Some("{albumartist}/{album}/{tracknumber} - {artist} - {title}"),
            &meta,
            ".flac",
            false,
        );
        assert_eq!(rendered.folders, vec!["CON_"]);
        assert_eq!(rendered.file_name, "03 - YOASOBI - 夜に駆ける 🎵.flac");

        // CJK + emoji truncation never splits UTF-8 code points
        let long_cjk = "あ".repeat(100); // 300 bytes
        let truncated = truncate_utf8(&long_cjk, 10);
        assert_eq!(truncated, "あああ");
        assert!(truncated.len() <= 10);

        let numbered = format_numbered_file_name(&format!("{long_cjk}.flac"), 2, 20);
        assert!(numbered.len() <= 20);
        assert!(numbered.ends_with(" (2).flac"));

        // Ideographic full-width space U+3000 is preserved (matches Java ASCII-only \s)
        assert_eq!(sanitise_segment("夜に\u{3000}駆ける"), "夜に\u{3000}駆ける");
    }
}
