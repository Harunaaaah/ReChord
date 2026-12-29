use std::collections::HashMap;
use std::sync::LazyLock;

use regex::Regex;

static YEAR_REGEX: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"(?:^|[^0-9])([12]\d{3})(?:$|[^0-9])").expect("valid year regex"));

static FULL_DATE_REGEX: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"(?:^|[^0-9])([12]\d{3})[-/.](\d{1,2})[-/.](\d{1,2})(?:$|[^0-9])")
        .expect("valid full date regex")
});

static COMPACT_DATE_REGEX: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"(?:^|[^0-9])([12]\d{3})(\d{2})(\d{2})(?:$|[^0-9])")
        .expect("valid compact date regex")
});

static YEAR_MONTH_REGEX: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"(?:^|[^0-9])([12]\d{3})[-/.](\d{1,2})(?:$|[^0-9])").expect("valid ym regex")
});

const LOSSLESS_FORMATS: &[&str] = &[
    "flac",
    "alac",
    "apple lossless",
    "wav",
    "wave",
    "aiff",
    "aif",
    "aifc",
    "pcm",
    "dsd",
    "dsf",
    "dff",
    "wv",
    "wavpack",
    "ape",
    "tta",
    "tak",
];

pub fn parse_year(raw: Option<&str>) -> Option<i32> {
    let text = raw?.trim();
    if text.is_empty() {
        return None;
    }
    let caps = YEAR_REGEX.captures(text)?;
    let y: i32 = caps.get(1)?.as_str().parse().ok()?;
    (1000..=2999).contains(&y).then_some(y)
}

/// Parses a tag or API release date string into canonical ISO precision:
/// `"YYYY-MM-DD"`, `"YYYY-MM"`, or `"YYYY"`.
pub fn parse_release_date(raw: Option<&str>) -> Option<String> {
    let text = raw?.trim();
    if text.is_empty() {
        return None;
    }
    if let Some(caps) = FULL_DATE_REGEX.captures(text) {
        let y: i32 = caps.get(1)?.as_str().parse().ok()?;
        let mo: u32 = caps.get(2)?.as_str().parse().ok()?;
        let d: u32 = caps.get(3)?.as_str().parse().ok()?;
        if (1000..=2999).contains(&y) && (1..=12).contains(&mo) && (1..=31).contains(&d) {
            return Some(format!("{y:04}-{mo:02}-{d:02}"));
        }
    }
    if let Some(caps) = COMPACT_DATE_REGEX.captures(text) {
        let y: i32 = caps.get(1)?.as_str().parse().ok()?;
        let mo: u32 = caps.get(2)?.as_str().parse().ok()?;
        let d: u32 = caps.get(3)?.as_str().parse().ok()?;
        if (1000..=2999).contains(&y) && (1..=12).contains(&mo) && (1..=31).contains(&d) {
            return Some(format!("{y:04}-{mo:02}-{d:02}"));
        }
    }
    if let Some(caps) = YEAR_MONTH_REGEX.captures(text) {
        let y: i32 = caps.get(1)?.as_str().parse().ok()?;
        let mo: u32 = caps.get(2)?.as_str().parse().ok()?;
        if (1000..=2999).contains(&y) && (1..=12).contains(&mo) {
            return Some(format!("{y:04}-{mo:02}"));
        }
    }
    parse_year(Some(text)).map(|y| format!("{y:04}"))
}

pub fn release_date_key(release_date: Option<&str>, local_year: Option<i32>) -> Option<i32> {
    if let Some(iso) = parse_release_date(release_date) {
        let mut parts = iso.split('-');
        let y: i32 = parts.next()?.parse().ok()?;
        if (1000..=2999).contains(&y) {
            let m: i32 = parts
                .next()
                .and_then(|s| s.parse().ok())
                .filter(|v| (1..=12).contains(v))
                .unwrap_or(0);
            let d: i32 = parts
                .next()
                .and_then(|s| s.parse().ok())
                .filter(|v| (1..=31).contains(v))
                .unwrap_or(0);
            return Some(y * 10_000 + m * 100 + d);
        }
    }
    let y = local_year.filter(|v| (1000..=2999).contains(v))?;
    Some(y * 10_000)
}

pub fn parse_replay_gain_db(raw: Option<&str>) -> Option<f32> {
    let text = raw?.trim();
    if text.is_empty() {
        return None;
    }
    let cleaned = text
        .replace("dB", "")
        .replace("db", "")
        .replace("DB", "")
        .replace("LU", "")
        .replace("lu", "")
        .replace(',', ".");
    let token = cleaned.split_whitespace().next()?;
    let val: f32 = token.parse().ok()?;
    (val.is_finite() && (-60.0..=60.0).contains(&val)).then_some(val)
}

pub fn parse_replay_gain_peak(raw: Option<&str>) -> Option<f32> {
    let text = raw?.trim().replace(',', ".");
    let val: f32 = text.parse().ok()?;
    (val.is_finite() && val > 0.0 && val <= 4.0).then_some(val)
}

pub fn parse_mqa_info(comments: &HashMap<String, String>) -> (bool, Option<i32>) {
    let is_mqa = comments.contains_key("MQAENCODER")
        || comments
            .get("ENCODER")
            .map(|v| v.trim().to_ascii_lowercase().starts_with("mqaencode"))
            .unwrap_or(false);
    if !is_mqa {
        return (false, None);
    }
    let orig = comments
        .get("ORIGINALSAMPLERATE")
        .and_then(|v| v.trim().parse::<i32>().ok())
        .filter(|&v| v > 0);
    (true, orig)
}

pub fn is_lossless_format(
    ext: Option<&str>,
    codec: Option<&str>,
    explicit_lossless: Option<bool>,
) -> bool {
    if let Some(v) = explicit_lossless {
        return v;
    }
    if let Some(c) = codec.map(str::trim).filter(|s| !s.is_empty()) {
        let low = c.to_ascii_lowercase();
        // When inner codec is known, it is authoritative over the container extension
        // (e.g. a `.wav` carrying `adpcm` or `.m4a` carrying `aac` is lossy).
        return LOSSLESS_FORMATS.contains(&low.as_str());
    }
    if let Some(e) = ext {
        let low = e.trim().trim_start_matches('.').to_ascii_lowercase();
        if LOSSLESS_FORMATS.contains(&low.as_str()) {
            return true;
        }
    }
    false
}

/// Hi-Res rule: lossless format/codec AND (bit depth > 16-bit OR sample rate > 44.1 kHz).
/// DSD (`dsf`/`dff`) is always Hi-Res. Lossy formats never get the badge.
pub fn is_hi_res_audio(
    ext: Option<&str>,
    sample_rate_hz: Option<i32>,
    bits_per_sample: Option<i32>,
    codec: Option<&str>,
    is_lossless: Option<bool>,
) -> bool {
    if let Some(e) = ext {
        let low = e.trim().trim_start_matches('.').to_ascii_lowercase();
        if low == "dsf" || low == "dff" {
            return true;
        }
    }
    if let Some(c) = codec {
        if c.eq_ignore_ascii_case("DSD") {
            return true;
        }
    }
    if !is_lossless_format(ext, codec, is_lossless) {
        return false;
    }
    let high_bits = bits_per_sample.is_some_and(|b| b > 16);
    let high_rate = sample_rate_hz.is_some_and(|r| r > 44_100);
    high_bits || high_rate
}

/// Safety net for BOM-less UTF-16LE ASCII/Latin-1 tags misread as UTF-16BE
/// (e.g. `"一椀渀愀"` -> `"Nina"`). Preserves genuine CJK/Korean titles untouched.
pub fn repair_swapped_utf16_ascii(text: &str) -> String {
    let chars: Vec<char> = text.chars().collect();
    if chars.len() < 3 {
        return text.to_string();
    }
    let mut ascii_count = 0usize;
    let mut repaired = String::with_capacity(chars.len());
    for &ch in &chars {
        let code = ch as u32;
        if code > 0xFFFF {
            return text.to_string();
        }
        let low = code & 0xFF;
        let high = (code >> 8) & 0xFF;
        if low != 0 {
            return text.to_string();
        }
        let is_ascii = (0x20..=0x7E).contains(&high);
        let is_latin1 = (0xA0..=0xFF).contains(&high);
        if !is_ascii && !is_latin1 {
            return text.to_string();
        }
        if is_ascii {
            ascii_count += 1;
        }
        if let Some(c) = char::from_u32(high) {
            repaired.push(c);
        } else {
            return text.to_string();
        }
    }
    if ascii_count >= 2 {
        repaired
    } else {
        text.to_string()
    }
}

pub fn clean_tag_string(raw: Option<&str>) -> Option<String> {
    let trimmed = raw?.trim().trim_end_matches('\0').trim();
    if trimmed.is_empty() {
        return None;
    }
    let repaired = repair_swapped_utf16_ascii(trimmed);
    let final_s = repaired.trim();
    (!final_s.is_empty()).then(|| final_s.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn repairs_byte_swapped_utf16le_but_preserves_genuine_cjk() {
        // "Nina" encoded as UTF-16LE (4E 00 69 00 6E 00 61 00) misread as UTF-16BE:
        let mangled = "\u{4E00}\u{6900}\u{6E00}\u{6100}";
        assert_eq!(repair_swapped_utf16_ascii(mangled), "Nina");
        // Genuine Japanese stays untouched
        assert_eq!(repair_swapped_utf16_ascii("夜に駆ける"), "夜に駆ける");
        assert_eq!(repair_swapped_utf16_ascii("宇多田ヒカル"), "宇多田ヒカル");
    }

    #[test]
    fn date_and_replaygain_parsing_matches_spec() {
        assert_eq!(parse_release_date(Some("2024-05-17T00:00:00Z")).as_deref(), Some("2024-05-17"));
        assert_eq!(parse_release_date(Some("20240517")).as_deref(), Some("2024-05-17"));
        assert_eq!(parse_release_date(Some("2024-05")).as_deref(), Some("2024-05"));
        assert_eq!(parse_release_date(Some("2024")).as_deref(), Some("2024"));
        assert_eq!(release_date_key(Some("2024-05-17"), None), Some(20240517));
        assert_eq!(parse_replay_gain_db(Some("-7.42 dB")), Some(-7.42));
        assert_eq!(parse_replay_gain_peak(Some("0.985")), Some(0.985));
        assert_eq!(parse_replay_gain_peak(Some("0.0")), None);
    }

    #[test]
    fn hi_res_rules_match_spec() {
        assert!(is_hi_res_audio(Some("dsf"), Some(2822400), Some(1), None, None));
        assert!(is_hi_res_audio(Some("flac"), Some(96000), Some(16), None, None));
        assert!(is_hi_res_audio(Some("flac"), Some(44100), Some(24), None, None));
        assert!(!is_hi_res_audio(Some("flac"), Some(44100), Some(16), None, None));
        assert!(!is_hi_res_audio(Some("mp3"), Some(48000), Some(24), None, None));
        assert!(!is_hi_res_audio(Some("wav"), Some(96000), Some(16), Some("adpcm"), None));
    }
}
