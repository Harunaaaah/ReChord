use std::collections::{HashMap, HashSet};
use std::io::{Read, Write};
use std::sync::LazyLock;

use regex::Regex;

pub const MAX_HEADER_BYTES: usize = 512 * 1024;
pub const MAX_METADATA_BYTES: usize = 24 * 1024 * 1024;
pub const COPY_BUFFER_BYTES: usize = 64 * 1024;
pub const WORD_LYRICS_FIELD: &str = "BITCHORD_LYRICS";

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

static ID3_GENRE_PAREN_PREFIX: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"(?i)^\((\d+|RX|CR)\)(?:\((?:\d+|RX|CR)\))*\s*")
        .expect("valid id3 genre paren regex")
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
    "truehd",
];

/// Standard 192-entry ID3v1 + Winamp genre table (0..191).
pub const ID3V1_GENRES: &[&str] = &[
    "Blues", "Classic Rock", "Country", "Dance", "Disco", "Funk", "Grunge", "Hip-Hop",
    "Jazz", "Metal", "New Age", "Oldies", "Other", "Pop", "R&B", "Rap",
    "Reggae", "Rock", "Techno", "Industrial", "Alternative", "Ska", "Death Metal", "Pranks",
    "Soundtrack", "Euro-Techno", "Ambient", "Trip-Hop", "Vocal", "Jazz+Funk", "Fusion", "Trance",
    "Classical", "Instrumental", "Acid", "House", "Game", "Sound Clip", "Gospel", "Noise",
    "AlternRock", "Bass", "Soul", "Punk", "Space", "Meditative", "Instrumental Pop", "Instrumental Rock",
    "Ethnic", "Gothic", "Darkwave", "Techno-Industrial", "Electronic", "Pop-Folk", "Eurodance", "Dream",
    "Southern Rock", "Comedy", "Cult", "Gangsta", "Top 40", "Christian Rap", "Pop/Funk", "Jungle",
    "Native American", "Cabaret", "New Wave", "Psychedelic", "Rave", "Showtunes", "Trailer", "Lo-Fi",
    "Tribal", "Acid Punk", "Acid Jazz", "Polka", "Retro", "Musical", "Rock & Roll", "Hard Rock",
    "Folk", "Folk-Rock", "National Folk", "Swing", "Fast Fusion", "Bebob", "Latin", "Revival",
    "Celtic", "Bluegrass", "Avantgarde", "Gothic Rock", "Progressive Rock", "Psychedelic Rock", "Symphonic Rock", "Slow Rock",
    "Big Band", "Chorus", "Easy Listening", "Acoustic", "Humour", "Speech", "Chanson", "Opera",
    "Chamber Music", "Sonata", "Symphony", "Booty Bass", "Primus", "Porn Groove", "Satire", "Slow Jam",
    "Club", "Tango", "Samba", "Folklore", "Ballad", "Power Ballad", "Rhythmic Soul", "Freestyle",
    "Duet", "Punk Rock", "Drum Solo", "A capella", "Euro-House", "Dance Hall", "Goa", "Drum & Bass",
    "Club-House", "Hardcore", "Terror", "Indie", "BritPop", "Negerpunk", "Polsk Punk", "Beat",
    "Christian Gangsta Rap", "Heavy Metal", "Black Metal", "Crossover", "Contemporary Christian", "Christian Rock", "Merengue", "Salsa",
    "Thrash Metal", "Anime", "JPop", "Synthpop", "Abstract", "Art Rock", "Baroque", "Bhangra",
    "Big Beat", "Breakbeat", "Chillout", "Downtempo", "Dub", "EBM", "Eclectic", "Electro",
    "Electroclash", "Emo", "Experimental", "Garage", "Global", "IDM", "Illbient", "Industro-Goth",
    "Jam Band", "Krautrock", "Leftfield", "Lounge", "Math Rock", "New Romantic", "Nu-Breakz", "Post-Punk",
    "Post-Rock", "Psytrance", "Shoegaze", "Space Rock", "Trop Rock", "World Music", "Neoclassical", "Audiobook",
    "Audio Theatre", "Neue Deutsche Welle", "Podcast", "Indie Rock", "G-Funk", "Dubstep", "Garage Rock", "Psybient",
];

pub fn id3v1_genre_name(index: i32) -> Option<&'static str> {
    if index < 0 {
        return None;
    }
    ID3V1_GENRES.get(index as usize).copied()
}

pub fn clean_id3_genre(raw: Option<&str>, allow_bare_numeric: bool) -> Option<String> {
    let text = raw?.trim();
    if text.is_empty() || text.eq_ignore_ascii_case("<unknown>") {
        return None;
    }
    // ID3v2.3 escaped literal leading "(" uses "(("
    if let Some(rest) = text.strip_prefix("((") {
        let unescaped = format!("({rest}");
        let trimmed = unescaped.trim();
        return (!trimmed.is_empty()).then(|| trimmed.to_string());
    }
    // ID3v2.4 bare numeric code ("17") or refinement ("RX", "CR")
    if allow_bare_numeric {
        if text.eq_ignore_ascii_case("RX") {
            return Some("Remix".to_string());
        }
        if text.eq_ignore_ascii_case("CR") {
            return Some("Cover".to_string());
        }
        if let Ok(code) = text.parse::<i32>() {
            return Some(id3v1_genre_name(code).unwrap_or(text).to_string());
        }
    }
    // ID3v2.3 parenthesized code(s), optionally followed by custom refinement text: "(17)", "(17)Alt Rock", "(RX)"
    if let Some(caps) = ID3_GENRE_PAREN_PREFIX.captures(text) {
        let full = caps.get(0)?;
        let remainder = text[full.end()..].trim();
        if !remainder.is_empty() {
            return Some(remainder.to_string());
        }
        let token = caps.get(1)?.as_str();
        if token.eq_ignore_ascii_case("RX") {
            return Some("Remix".to_string());
        }
        if token.eq_ignore_ascii_case("CR") {
            return Some("Cover".to_string());
        }
        return token
            .parse::<i32>()
            .ok()
            .and_then(id3v1_genre_name)
            .map(ToString::to_string);
    }
    Some(text.to_string())
}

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

pub fn resolve_id3_release_date(
    year: Option<i32>,
    primary_date: Option<&str>,
    fallback_date: Option<&str>,
    tdat_raw: Option<&str>,
) -> Option<String> {
    if let Some(pd) = primary_date {
        if pd.len() >= 10 {
            return Some(pd.to_string());
        }
    }
    if let (Some(y), Some(tdat)) = (year.filter(|y| (1000..=2999).contains(y)), tdat_raw) {
        let digits: String = tdat.trim().chars().filter(char::is_ascii_digit).collect();
        if digits.len() == 4 {
            // ID3v2.3 TDAT format is DDMM (day first, then month).
            let dd = digits[0..2].parse::<u32>().ok();
            let mm = digits[2..4].parse::<u32>().ok();
            if let (Some(d), Some(m)) = (dd, mm) {
                if (1..=12).contains(&m) && (1..=31).contains(&d) {
                    return Some(format!("{y:04}-{m:02}-{d:02}"));
                }
            }
        }
    }
    if let Some(pd) = primary_date {
        if pd.len() >= 7 {
            return Some(pd.to_string());
        }
    }
    if let Some(fd) = fallback_date {
        if primary_date.is_none_or(|pd| fd.len() > pd.len()) {
            return Some(fd.to_string());
        }
    }
    primary_date
        .map(ToString::to_string)
        .or_else(|| fallback_date.map(ToString::to_string))
        .or_else(|| year.map(|y| format!("{y:04}")))
}

pub fn parse_vorbis_year(comments: &HashMap<String, String>) -> Option<i32> {
    let raw = comments
        .get("DATE")
        .or_else(|| comments.get("YEAR"))
        .or_else(|| comments.get("ORIGINALDATE"))
        .or_else(|| comments.get("ORIGINALYEAR"))
        .or_else(|| comments.get("RELEASEDATE"))
        .or_else(|| comments.get("RELEASE_DATE"))
        .or_else(|| comments.get("CREATION_TIME"));
    parse_year(raw.map(String::as_str))
}

pub fn parse_vorbis_release_date(comments: &HashMap<String, String>) -> Option<String> {
    let raw = comments
        .get("DATE")
        .or_else(|| comments.get("RELEASEDATE"))
        .or_else(|| comments.get("RELEASE_DATE"))
        .or_else(|| comments.get("ORIGINALDATE"))
        .or_else(|| comments.get("YEAR"))
        .or_else(|| comments.get("ORIGINALYEAR"))
        .or_else(|| comments.get("CREATION_TIME"));
    parse_release_date(raw.map(String::as_str))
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
        .replace("Db", "")
        .replace("LU", "")
        .replace("lu", "")
        .replace("Lu", "")
        .replace("lU", "")
        .replace(',', ".");
    let trimmed = cleaned.trim();
    let val: f32 = trimmed.parse().ok()?;
    (val.is_finite() && (-40.0..=40.0).contains(&val)).then_some(val)
}

pub fn parse_replay_gain_peak(raw: Option<&str>) -> Option<f32> {
    let text = raw?.trim().replace(',', ".");
    let val: f32 = text.parse().ok()?;
    (val.is_finite() && val > 0.0 && val <= 4.0).then_some(val)
}

/// Parses an ID3v2.4 `RVA2` (Relative Volume Adjustment) frame payload.
/// Returns `(identification, gain_db, optional_peak)`. Prefers Master volume (`0x01`).
pub fn decode_id3_rva2(data: &[u8]) -> Option<(String, f32, Option<f32>)> {
    if data.len() < 5 {
        return None;
    }
    let nul = data.iter().position(|&b| b == 0)?;
    let ident = decode_latin1(&data[..nul]).trim().to_string();
    let mut pos = nul + 1;
    let mut fallback_gain: Option<f32> = None;
    let mut fallback_peak: Option<f32> = None;

    while pos + 4 <= data.len() {
        let channel_type = data[pos];
        let raw_gain = i16::from_be_bytes([data[pos + 1], data[pos + 2]]) as i32;
        let gain_db = raw_gain as f32 / 512.0;
        let peak_bits = data[pos + 3] as usize;
        let peak_bytes = peak_bits.div_ceil(8);
        pos += 4;
        if pos + peak_bytes > data.len() {
            break;
        }
        let peak = if (1..=32).contains(&peak_bits) && (1..=4).contains(&peak_bytes) {
            let mut raw_peak: u64 = 0;
            for &b in &data[pos..pos + peak_bytes] {
                raw_peak = (raw_peak << 8) | (b as u64);
            }
            let denom = (1u64 << (peak_bits - 1)).max(1) as f64;
            let p = (raw_peak as f64 / denom) as f32;
            (p.is_finite() && p > 0.0 && p <= 4.0).then_some(p)
        } else {
            None
        };
        pos += peak_bytes;
        if !gain_db.is_finite() || !(-40.0..=40.0).contains(&gain_db) {
            continue;
        }
        if channel_type == 1 {
            return Some((ident, gain_db, peak));
        }
        if fallback_gain.is_none() {
            fallback_gain = Some(gain_db);
            fallback_peak = peak;
        }
    }
    fallback_gain.map(|g| (ident, g, fallback_peak))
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

pub fn join_unique_tag_value(existing: Option<&str>, addition: &str) -> String {
    let mut out: Vec<String> = Vec::new();
    let mut seen: HashSet<String> = HashSet::new();
    if let Some(ex) = existing {
        if !ex.trim().is_empty() {
            for part in ex.split(';') {
                let clean = part.trim();
                if !clean.is_empty() && seen.insert(clean.to_lowercase()) {
                    out.push(clean.to_string());
                }
            }
        }
    }
    for part in addition.split(';') {
        let clean = part.trim();
        if !clean.is_empty() && seen.insert(clean.to_lowercase()) {
            out.push(clean.to_string());
        }
    }
    out.join("; ")
}

pub fn parse_number(raw: Option<&str>) -> Option<i32> {
    let head = raw?.split('/').next()?.trim();
    let n = head.parse::<i32>().ok()?;
    (1..=999).contains(&n).then_some(n)
}

/// Decodes IEEE-754 80-bit extended floating point (used by AIFF `COMM` sample rate).
pub fn parse_extended80(data: &[u8]) -> f64 {
    if data.len() < 10 {
        return 0.0;
    }
    let exp = (((data[0] & 0x7F) as i32) << 8) | (data[1] as i32);
    let mut mantissa: u64 = 0;
    for &b in &data[2..10] {
        mantissa = (mantissa << 8) | (b as u64);
    }
    if exp == 0 && mantissa == 0 {
        return 0.0;
    }
    let unbiased = exp - 16383 - 63;
    (mantissa as f64) * 2.0f64.powi(unbiased)
}

pub fn decode_latin1(bytes: &[u8]) -> String {
    bytes.iter().map(|&b| b as char).collect()
}

pub fn trim_nul_ws(s: &str) -> &str {
    s.trim_matches(|c: char| c == '\0' || c == '\u{FEFF}' || c.is_whitespace())
}

pub fn find_subslice(haystack: &[u8], needle: &[u8]) -> Option<usize> {
    if needle.is_empty() || needle.len() > haystack.len() {
        return None;
    }
    haystack.windows(needle.len()).position(|w| w == needle)
}

pub fn read_exact_vec<R: Read>(reader: &mut R, len: usize) -> Option<Vec<u8>> {
    let mut buf = vec![0u8; len];
    let mut off = 0usize;
    while off < len {
        match reader.read(&mut buf[off..]) {
            Ok(0) => return None,
            Ok(n) => off += n,
            Err(e) if e.kind() == std::io::ErrorKind::Interrupted => continue,
            Err(_) => return None,
        }
    }
    Some(buf)
}

pub fn read_exact_arr<R: Read, const N: usize>(reader: &mut R) -> Option<[u8; N]> {
    let mut buf = [0u8; N];
    let mut off = 0usize;
    while off < N {
        match reader.read(&mut buf[off..]) {
            Ok(0) => return None,
            Ok(n) => off += n,
            Err(e) if e.kind() == std::io::ErrorKind::Interrupted => continue,
            Err(_) => return None,
        }
    }
    Some(buf)
}

pub fn read_up_to<R: Read>(reader: &mut R, max_bytes: usize) -> Vec<u8> {
    let mut out = Vec::with_capacity(max_bytes.min(16 * 1024));
    let mut chunk = [0u8; 8192];
    while out.len() < max_bytes {
        let want = chunk.len().min(max_bytes - out.len());
        match reader.read(&mut chunk[..want]) {
            Ok(0) => break,
            Ok(n) => out.extend_from_slice(&chunk[..n]),
            Err(e) if e.kind() == std::io::ErrorKind::Interrupted => continue,
            Err(_) => break,
        }
    }
    out
}

pub fn skip_exact<R: Read>(reader: &mut R, mut count: u64) -> bool {
    let mut buf = [0u8; 8192];
    while count > 0 {
        let want = (buf.len() as u64).min(count) as usize;
        match reader.read(&mut buf[..want]) {
            Ok(0) => return false,
            Ok(n) => count -= n as u64,
            Err(e) if e.kind() == std::io::ErrorKind::Interrupted => continue,
            Err(_) => return false,
        }
    }
    true
}

pub fn copy_exact<R: Read, W: Write>(reader: &mut R, writer: &mut W, mut count: u64) -> bool {
    let mut buf = vec![0u8; COPY_BUFFER_BYTES];
    while count > 0 {
        let want = (buf.len() as u64).min(count) as usize;
        match reader.read(&mut buf[..want]) {
            Ok(0) => return false,
            Ok(n) => {
                if writer.write_all(&buf[..n]).is_err() {
                    return false;
                }
                count -= n as u64;
            }
            Err(e) if e.kind() == std::io::ErrorKind::Interrupted => continue,
            Err(_) => return false,
        }
    }
    true
}

pub fn copy_to_end<R: Read, W: Write>(reader: &mut R, writer: &mut W) -> bool {
    let mut buf = vec![0u8; COPY_BUFFER_BYTES];
    loop {
        match reader.read(&mut buf) {
            Ok(0) => return true,
            Ok(n) => {
                if writer.write_all(&buf[..n]).is_err() {
                    return false;
                }
            }
            Err(e) if e.kind() == std::io::ErrorKind::Interrupted => continue,
            Err(_) => return false,
        }
    }
}

static OGG_CRC_TABLE: LazyLock<[u32; 256]> = LazyLock::new(|| {
    let mut table = [0u32; 256];
    for (i, slot) in table.iter_mut().enumerate() {
        let mut r = (i as u32) << 24;
        for _ in 0..8 {
            if (r & 0x8000_0000) != 0 {
                r = (r << 1) ^ 0x04C1_1DB7;
            } else {
                r <<= 1;
            }
        }
        *slot = r;
    }
    table
});

pub fn ogg_crc32(bytes: &[u8]) -> u32 {
    let table = &*OGG_CRC_TABLE;
    let mut crc = 0u32;
    for &b in bytes {
        let idx = ((crc >> 24) ^ (b as u32)) as usize;
        crc = (crc << 8) ^ table[idx];
    }
    crc
}

/// Standard RFC 4648 Base64 encoder (used for Ogg `METADATA_BLOCK_PICTURE`).
pub fn base64_encode(input: &[u8]) -> String {
    const TABLE: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::with_capacity(input.len().div_ceil(3) * 4);
    let mut i = 0;
    while i + 3 <= input.len() {
        let n = ((input[i] as u32) << 16) | ((input[i + 1] as u32) << 8) | (input[i + 2] as u32);
        out.push(TABLE[((n >> 18) & 0x3F) as usize] as char);
        out.push(TABLE[((n >> 12) & 0x3F) as usize] as char);
        out.push(TABLE[((n >> 6) & 0x3F) as usize] as char);
        out.push(TABLE[(n & 0x3F) as usize] as char);
        i += 3;
    }
    let rem = input.len() - i;
    if rem == 1 {
        let n = (input[i] as u32) << 16;
        out.push(TABLE[((n >> 18) & 0x3F) as usize] as char);
        out.push(TABLE[((n >> 12) & 0x3F) as usize] as char);
        out.push('=');
        out.push('=');
    } else if rem == 2 {
        let n = ((input[i] as u32) << 16) | ((input[i + 1] as u32) << 8);
        out.push(TABLE[((n >> 18) & 0x3F) as usize] as char);
        out.push(TABLE[((n >> 12) & 0x3F) as usize] as char);
        out.push(TABLE[((n >> 6) & 0x3F) as usize] as char);
        out.push('=');
    }
    out
}

/// RFC 4648 MIME Base64 decoder (ignores ASCII whitespace and non-alphabet line breaks,
/// matching `java.util.Base64.getMimeDecoder()`). Returns `None` on invalid padding/length.
pub fn base64_decode_mime(input: &str) -> Option<Vec<u8>> {
    let mut vals: Vec<u8> = Vec::with_capacity(input.len());
    let mut pad = 0usize;
    for b in input.bytes() {
        if pad > 0 {
            if b == b'=' {
                pad += 1;
                if pad > 2 {
                    return None;
                }
            }
            continue;
        }
        let v = match b {
            b'A'..=b'Z' => b - b'A',
            b'a'..=b'z' => b - b'a' + 26,
            b'0'..=b'9' => b - b'0' + 52,
            b'+' => 62,
            b'/' => 63,
            b'=' => {
                pad = 1;
                continue;
            }
            _ => continue,
        };
        vals.push(v);
    }
    let rem = vals.len() % 4;
    if rem == 1 {
        return None;
    }
    let mut out = Vec::with_capacity((vals.len() / 4) * 3 + 2);
    let full = vals.len() - rem;
    let mut i = 0;
    while i < full {
        let n = ((vals[i] as u32) << 18)
            | ((vals[i + 1] as u32) << 12)
            | ((vals[i + 2] as u32) << 6)
            | (vals[i + 3] as u32);
        out.push(((n >> 16) & 0xFF) as u8);
        out.push(((n >> 8) & 0xFF) as u8);
        out.push((n & 0xFF) as u8);
        i += 4;
    }
    if rem == 2 {
        let n = ((vals[full] as u32) << 18) | ((vals[full + 1] as u32) << 12);
        out.push(((n >> 16) & 0xFF) as u8);
    } else if rem == 3 {
        let n = ((vals[full] as u32) << 18)
            | ((vals[full + 1] as u32) << 12)
            | ((vals[full + 2] as u32) << 6);
        out.push(((n >> 16) & 0xFF) as u8);
        out.push(((n >> 8) & 0xFF) as u8);
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn repairs_byte_swapped_utf16le_but_preserves_genuine_cjk() {
        let mangled = "\u{4E00}\u{6900}\u{6E00}\u{6100}";
        assert_eq!(repair_swapped_utf16_ascii(mangled), "Nina");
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
        assert_eq!(parse_replay_gain_db(Some("-6,45 dB")), Some(-6.45));
        assert_eq!(parse_replay_gain_db(Some("-8.2 LU")), Some(-8.2));
        assert_eq!(parse_replay_gain_peak(Some("0.985")), Some(0.985));
        assert_eq!(parse_replay_gain_peak(Some("0.0")), None);
        assert_eq!(clean_id3_genre(Some("(17)Rock"), true).as_deref(), Some("Rock"));
        assert_eq!(clean_id3_genre(Some("(17)"), true).as_deref(), Some("Rock"));
        assert_eq!(clean_id3_genre(Some("(999)"), true), None);
        assert_eq!(clean_id3_genre(Some("((Pop)"), true).as_deref(), Some("(Pop)"));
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

    #[test]
    fn base64_and_extended80_match_reference() {
        assert_eq!(base64_encode(b"f"), "Zg==");
        assert_eq!(base64_encode(b"fo"), "Zm8=");
        assert_eq!(base64_encode(b"foo"), "Zm9v");
        assert_eq!(base64_encode(b"foobar"), "Zm9vYmFy");
        let ext44100 = [0x40, 0x0E, 0xAC, 0x44, 0, 0, 0, 0, 0, 0];
        assert_eq!(parse_extended80(&ext44100) as i32, 44_100);
    }
}
