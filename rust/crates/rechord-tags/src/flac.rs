use std::collections::{HashMap, HashSet};
use std::io::{Read, Seek, SeekFrom, Write};

use crate::util::{
    copy_to_end, join_unique_tag_value, parse_mqa_info, parse_number, parse_replay_gain_db,
    parse_replay_gain_peak, parse_vorbis_release_date, parse_vorbis_year, parse_year,
    read_exact_arr, read_exact_vec, skip_exact, MAX_HEADER_BYTES, MAX_METADATA_BYTES,
    WORD_LYRICS_FIELD,
};
use crate::{CoverArtSpec, EditableTags, ExtraTagPayload, FastTags};

const MAX_FLAC_BLOCK_BYTES: usize = 0xFF_FFFF;

fn is_multi_value_key(key: &str) -> bool {
    matches!(key, "ARTIST" | "ALBUMARTIST" | "ALBUM ARTIST" | "GENRE")
}

pub fn parse_vorbis_comment_map(data: &[u8]) -> HashMap<String, String> {
    let mut result = HashMap::new();
    if data.len() < 8 {
        return result;
    }
    let mut off = 0usize;
    let vendor_len = u32::from_le_bytes([data[0], data[1], data[2], data[3]]) as usize;
    off += 4;
    if vendor_len > data.len().saturating_sub(off + 4) {
        return result;
    }
    off += vendor_len;
    let count = u32::from_le_bytes([data[off], data[off + 1], data[off + 2], data[off + 3]]) as usize;
    off += 4;
    if count == 0 || count > 2048 {
        return result;
    }
    for _ in 0..count {
        if off + 4 > data.len() {
            break;
        }
        let len = u32::from_le_bytes([data[off], data[off + 1], data[off + 2], data[off + 3]]) as usize;
        off += 4;
        if len > data.len().saturating_sub(off) {
            break;
        }
        let entry = String::from_utf8_lossy(&data[off..off + len]);
        off += len;
        if let Some(eq) = entry.find('=') {
            if eq > 0 {
                let key = entry[..eq].to_ascii_uppercase();
                let value = entry[eq + 1..].trim();
                if !value.is_empty() {
                    if let Some(prev) = result.get(&key) {
                        if is_multi_value_key(&key) {
                            let merged = join_unique_tag_value(Some(prev.as_str()), value);
                            result.insert(key, merged);
                        }
                    } else {
                        result.insert(key, value.to_string());
                    }
                }
            }
        }
    }
    result
}

pub fn parse_vorbis_comments_preserving(
    data: &[u8],
    out: &mut Vec<(String, String)>,
) -> Option<String> {
    if data.len() < 8 {
        return None;
    }
    let mut off = 0usize;
    let vendor_len = u32::from_le_bytes([data[0], data[1], data[2], data[3]]) as usize;
    off += 4;
    if vendor_len > data.len().saturating_sub(off + 4) {
        return None;
    }
    let vendor = String::from_utf8_lossy(&data[off..off + vendor_len]).into_owned();
    off += vendor_len;
    let count = u32::from_le_bytes([data[off], data[off + 1], data[off + 2], data[off + 3]]) as usize;
    off += 4;
    for _ in 0..count.min(4096) {
        if off + 4 > data.len() {
            break;
        }
        let len = u32::from_le_bytes([data[off], data[off + 1], data[off + 2], data[off + 3]]) as usize;
        off += 4;
        if len > data.len().saturating_sub(off) {
            break;
        }
        let entry = String::from_utf8_lossy(&data[off..off + len]);
        off += len;
        if let Some(eq) = entry.find('=') {
            if eq > 0 {
                let k = entry[..eq].to_ascii_uppercase();
                let v = entry[eq + 1..].to_string();
                out.push((k, v));
            }
        }
    }
    Some(vendor)
}

pub fn merge_vorbis_comments(
    existing: &[(String, String)],
    tags: Option<&EditableTags>,
    extras: &ExtraTagPayload,
) -> Vec<(String, String)> {
    let clear_year = tags.is_some_and(|t| !extras.preserve_blank_tags && t.year.trim().is_empty());
    let drop_plain_lyrics = extras
        .plain_lyrics
        .as_deref()
        .is_some_and(|s| !s.trim().is_empty());
    let drop_word_lyrics = extras
        .word_lyrics
        .as_deref()
        .is_some_and(|s| !s.trim().is_empty());
    let word_key = WORD_LYRICS_FIELD.to_ascii_uppercase();

    let mut dropped: HashSet<&'static str> = HashSet::new();
    if let Some(t) = tags {
        if !extras.preserve_blank_tags {
            for k in [
                "TITLE",
                "ARTIST",
                "ALBUM",
                "ALBUMARTIST",
                "ALBUM ARTIST",
                "TRACKNUMBER",
                "DISCNUMBER",
                "GENRE",
                "DATE",
                "YEAR",
            ] {
                dropped.insert(k);
            }
        } else {
            if !t.title.trim().is_empty() {
                dropped.insert("TITLE");
            }
            if !t.artist.trim().is_empty() {
                dropped.insert("ARTIST");
            }
            if !t.album.trim().is_empty() {
                dropped.insert("ALBUM");
            }
            if !t.album_artist.trim().is_empty() {
                dropped.insert("ALBUMARTIST");
                dropped.insert("ALBUM ARTIST");
            }
            if t.track_number.is_some() {
                dropped.insert("TRACKNUMBER");
            }
            if t.disc_number.is_some() {
                dropped.insert("DISCNUMBER");
            }
            if !t.genre.trim().is_empty() {
                dropped.insert("GENRE");
            }
            if !t.year.trim().is_empty() {
                dropped.insert("DATE");
                dropped.insert("YEAR");
            }
        }
    }

    let mut preserved: Vec<(String, String)> = Vec::with_capacity(existing.len() + 10);
    for (k, v) in existing {
        let upper = k.to_ascii_uppercase();
        let drop_basic = dropped.contains(upper.as_str()) || (clear_year && upper == "ORIGINALDATE");
        let drop_lyrics =
            (drop_plain_lyrics && upper == "LYRICS") || (drop_word_lyrics && upper == word_key);
        if !drop_basic && !drop_lyrics {
            preserved.push((k.clone(), v.clone()));
        }
    }

    let mut add_if_present = |key: &str, value: Option<&str>| {
        if let Some(trimmed) = value.map(str::trim).filter(|s| !s.is_empty()) {
            preserved.push((key.to_string(), trimmed.to_string()));
        }
    };
    if let Some(t) = tags {
        add_if_present("TITLE", Some(&t.title));
        add_if_present("ARTIST", Some(&t.artist));
        add_if_present("ALBUM", Some(&t.album));
        add_if_present("ALBUMARTIST", Some(&t.album_artist));
        let tr = t.track_number.map(|n| n.to_string());
        let dn = t.disc_number.map(|n| n.to_string());
        add_if_present("TRACKNUMBER", tr.as_deref());
        add_if_present("DISCNUMBER", dn.as_deref());
        add_if_present("GENRE", Some(&t.genre));
        add_if_present("DATE", Some(&t.year));
    }
    if drop_plain_lyrics {
        preserved.push(("LYRICS".to_string(), extras.plain_lyrics.clone().unwrap()));
    }
    if drop_word_lyrics {
        preserved.push((
            WORD_LYRICS_FIELD.to_string(),
            extras.word_lyrics.clone().unwrap(),
        ));
    }
    preserved
}

pub fn encode_vorbis_comments(vendor: &str, comments: &[(String, String)]) -> Vec<u8> {
    let mut out = Vec::new();
    let vb = vendor.as_bytes();
    out.extend_from_slice(&(vb.len() as u32).to_le_bytes());
    out.extend_from_slice(vb);
    out.extend_from_slice(&(comments.len() as u32).to_le_bytes());
    for (k, v) in comments {
        let entry = format!("{k}={v}");
        let eb = entry.as_bytes();
        out.extend_from_slice(&(eb.len() as u32).to_le_bytes());
        out.extend_from_slice(eb);
    }
    out
}

pub fn encode_flac_picture(cover: &CoverArtSpec) -> Vec<u8> {
    let mime = if cover.mime_type.is_empty() {
        b"image/jpeg".as_slice()
    } else {
        cover.mime_type.as_bytes()
    };
    let depth = if cover.width > 0 || cover.height > 0 { 24u32 } else { 0u32 };
    let mut out = Vec::with_capacity(32 + mime.len() + cover.bytes.len());
    out.extend_from_slice(&3u32.to_be_bytes()); // Cover (front)
    out.extend_from_slice(&(mime.len() as u32).to_be_bytes());
    out.extend_from_slice(mime);
    out.extend_from_slice(&0u32.to_be_bytes()); // description length
    out.extend_from_slice(&(cover.width.max(0) as u32).to_be_bytes());
    out.extend_from_slice(&(cover.height.max(0) as u32).to_be_bytes());
    out.extend_from_slice(&depth.to_be_bytes());
    out.extend_from_slice(&0u32.to_be_bytes()); // indexed colors
    out.extend_from_slice(&(cover.bytes.len() as u32).to_be_bytes());
    out.extend_from_slice(&cover.bytes);
    out
}

fn parse_streaminfo_34(si: &[u8; 34]) -> (Option<i32>, Option<i32>, Option<i32>, Option<i64>) {
    let sample_rate =
        ((si[10] as i32) << 12) | ((si[11] as i32) << 4) | (((si[12] & 0xF0) as i32) >> 4);
    let ch = (((si[12] & 0x0E) as i32) >> 1) + 1;
    let bps = ((((si[12] & 0x01) as i32) << 4) | (((si[13] & 0xF0) as i32) >> 4)) + 1;
    let total_samples: u64 = (((si[13] & 0x0F) as u64) << 32)
        | ((si[14] as u64) << 24)
        | ((si[15] as u64) << 16)
        | ((si[16] as u64) << 8)
        | (si[17] as u64);
    let sr_opt = (sample_rate > 0).then_some(sample_rate);
    let bps_opt = (1..=64).contains(&bps).then_some(bps);
    let ch_opt = (1..=16).contains(&ch).then_some(ch);
    let dur_opt = if sample_rate > 0 && total_samples > 0 {
        Some(((total_samples as u128 * 1000) / sample_rate as u128) as i64)
    } else {
        None
    };
    (sr_opt, bps_opt, ch_opt, dur_opt)
}

fn apply_vorbis_comments(out: &mut FastTags, comments: &HashMap<String, String>) -> bool {
    if let Some(v) = comments.get("TITLE") {
        out.title = Some(v.clone());
    }
    if let Some(v) = comments.get("ARTIST") {
        out.artist = Some(v.clone());
    }
    if let Some(v) = comments.get("ALBUM") {
        out.album = Some(v.clone());
    }
    if let Some(v) = comments.get("ALBUMARTIST").or_else(|| comments.get("ALBUM ARTIST")) {
        out.album_artist = Some(v.clone());
    }
    if let Some(v) = comments.get("TITLESORT") {
        out.title_sort = Some(v.clone());
    }
    if let Some(v) = comments.get("ARTISTSORT") {
        out.artist_sort = Some(v.clone());
    }
    if let Some(v) = comments.get("ALBUMSORT") {
        out.album_sort = Some(v.clone());
    }
    if let Some(v) = comments
        .get("ALBUMARTISTSORT")
        .or_else(|| comments.get("ALBUM ARTIST SORT"))
    {
        out.album_artist_sort = Some(v.clone());
    }
    if let Some(n) = parse_number(
        comments
            .get("TRACKNUMBER")
            .or_else(|| comments.get("TRACK"))
            .map(String::as_str),
    ) {
        out.track_number = Some(n);
    }
    if let Some(n) = parse_number(
        comments
            .get("DISCNUMBER")
            .or_else(|| comments.get("DISC"))
            .map(String::as_str),
    ) {
        out.disc_number = Some(n);
    }
    if let Some(v) = comments.get("GENRE") {
        out.genre = Some(v.clone());
    }
    if let Some(parsed_date) = parse_vorbis_release_date(comments) {
        if let Some(y) = parse_year(Some(&parsed_date)) {
            out.year = Some(y);
        }
        out.release_date = Some(parsed_date);
    } else if let Some(y) = parse_vorbis_year(comments) {
        out.year = Some(y);
    }
    if let Some(v) = parse_replay_gain_db(comments.get("REPLAYGAIN_TRACK_GAIN").map(String::as_str))
    {
        out.replay_gain_track_db = Some(v);
    }
    if let Some(v) = parse_replay_gain_db(comments.get("REPLAYGAIN_ALBUM_GAIN").map(String::as_str))
    {
        out.replay_gain_album_db = Some(v);
    }
    if let Some(v) =
        parse_replay_gain_peak(comments.get("REPLAYGAIN_TRACK_PEAK").map(String::as_str))
    {
        out.replay_gain_track_peak = Some(v);
    }
    if let Some(v) =
        parse_replay_gain_peak(comments.get("REPLAYGAIN_ALBUM_PEAK").map(String::as_str))
    {
        out.replay_gain_album_peak = Some(v);
    }
    let (mqa, mqa_rate) = parse_mqa_info(comments);
    if mqa {
        out.is_mqa = true;
        if mqa_rate.is_some() {
            out.mqa_original_sample_rate_hz = mqa_rate;
        }
    }
    out.title.is_some()
        || out.artist.is_some()
        || out.album.is_some()
        || out.album_artist.is_some()
        || out.title_sort.is_some()
        || out.artist_sort.is_some()
        || out.album_sort.is_some()
        || out.album_artist_sort.is_some()
        || out.track_number.is_some()
        || out.disc_number.is_some()
        || out.genre.is_some()
        || out.year.is_some()
        || out.replay_gain_track_db.is_some()
        || out.replay_gain_album_db.is_some()
        || out.replay_gain_track_peak.is_some()
        || out.replay_gain_album_peak.is_some()
}

/// Seek-backed FLAC reader: O(1) seek past multi-MB PICTURE/PADDING/SEEKTABLE blocks,
/// and reads ONLY 34 bytes of STREAMINFO so malformed 0xFFFFFF lengths never OOM.
pub fn read_flac_seekable<R: Read + Seek>(reader: &mut R) -> Option<FastTags> {
    let file_len = reader.seek(SeekFrom::End(0)).ok()?;
    if file_len < 8 {
        return None;
    }
    reader.seek(SeekFrom::Start(0)).ok()?;
    let magic: [u8; 4] = read_exact_arr(reader)?;
    if &magic != b"fLaC" {
        return None;
    }

    let mut out = FastTags::default();
    let mut got_vorbis = false;
    let mut pos = 4u64;
    let mut blocks_walked = 0usize;

    while pos + 4 <= file_len && blocks_walked < 128 {
        blocks_walked += 1;
        reader.seek(SeekFrom::Start(pos)).ok()?;
        let bh: [u8; 4] = read_exact_arr(reader)?;
        let is_last = (bh[0] & 0x80) != 0;
        let block_type = bh[0] & 0x7F;
        let length = ((bh[1] as u64) << 16) | ((bh[2] as u64) << 8) | (bh[3] as u64);
        let payload_start = pos + 4;
        let Some(next_block) = payload_start.checked_add(length) else {
            break;
        };

        if block_type == 0 && length >= 34 {
            if payload_start + 34 > file_len {
                break;
            }
            let si: [u8; 34] = read_exact_arr(reader)?;
            let (sr, bps, ch, dur) = parse_streaminfo_34(&si);
            if sr.is_some() {
                out.sample_rate_hz = sr;
            }
            if bps.is_some() {
                out.bits_per_sample = bps;
            }
            if ch.is_some() {
                out.channels = ch;
            }
            if dur.is_some() {
                out.duration_ms = dur;
            }
        } else if block_type == 4 && (8..=MAX_HEADER_BYTES as u64).contains(&length) {
            if next_block > file_len {
                break;
            }
            let payload = read_exact_vec(reader, length as usize)?;
            let comments = parse_vorbis_comment_map(&payload);
            got_vorbis = apply_vorbis_comments(&mut out, &comments) || got_vorbis;
        }

        pos = next_block;
        if is_last || (out.duration_ms.is_some() && got_vorbis) {
            break;
        }
    }

    if out.title.is_none()
        && out.artist.is_none()
        && out.album.is_none()
        && out.duration_ms.is_none()
        && out.sample_rate_hz.is_none()
    {
        return None;
    }
    out.has_metadata_block = got_vorbis;
    Some(out)
}

/// Sequential FLAC stream reader with 34-byte STREAMINFO OOM guard.
pub fn read_flac_stream<R: Read>(reader: &mut R) -> Option<FastTags> {
    let magic: [u8; 4] = read_exact_arr(reader)?;
    if &magic != b"fLaC" {
        return None;
    }

    let mut out = FastTags::default();
    let mut got_vorbis = false;
    let mut total_read = 4usize;

    while total_read < MAX_HEADER_BYTES {
        let Some(bh) = read_exact_arr::<_, 4>(reader) else {
            break;
        };
        total_read += 4;
        let is_last = (bh[0] & 0x80) != 0;
        let block_type = bh[0] & 0x7F;
        let length = ((bh[1] as usize) << 16) | ((bh[2] as usize) << 8) | (bh[3] as usize);

        if block_type == 0 && length >= 34 {
            let si: [u8; 34] = read_exact_arr(reader)?;
            total_read += 34;
            let (sr, bps, ch, dur) = parse_streaminfo_34(&si);
            if sr.is_some() {
                out.sample_rate_hz = sr;
            }
            if bps.is_some() {
                out.bits_per_sample = bps;
            }
            if ch.is_some() {
                out.channels = ch;
            }
            if dur.is_some() {
                out.duration_ms = dur;
            }
            if length > 34 {
                let excess = length - 34;
                if total_read.saturating_add(excess) > MAX_HEADER_BYTES {
                    break;
                }
                if !skip_exact(reader, excess as u64) {
                    break;
                }
                total_read += excess;
            }
        } else if block_type == 4 && (8..=MAX_HEADER_BYTES).contains(&length) {
            if total_read.saturating_add(length) > MAX_HEADER_BYTES {
                break;
            }
            let Some(payload) = read_exact_vec(reader, length) else {
                break;
            };
            total_read += length;
            let comments = parse_vorbis_comment_map(&payload);
            got_vorbis = apply_vorbis_comments(&mut out, &comments) || got_vorbis;
        } else {
            if total_read.saturating_add(length) > MAX_HEADER_BYTES {
                break;
            }
            if !skip_exact(reader, length as u64) {
                break;
            }
            total_read += length;
        }

        if is_last || (out.duration_ms.is_some() && got_vorbis) {
            break;
        }
    }

    if out.title.is_none()
        && out.artist.is_none()
        && out.album.is_none()
        && out.duration_ms.is_none()
        && out.sample_rate_hz.is_none()
    {
        return None;
    }
    out.has_metadata_block = got_vorbis;
    Some(out)
}

pub fn read_flac_picture<R: Read>(reader: &mut R, max_bytes: usize) -> Option<Vec<u8>> {
    let magic: [u8; 4] = read_exact_arr(reader)?;
    if &magic != b"fLaC" {
        return None;
    }
    let mut total_walked = 4u64;
    let max_walk = (max_bytes as u64).saturating_add(2 * 1024 * 1024);

    while total_walked < max_walk {
        let bh: [u8; 4] = read_exact_arr(reader)?;
        total_walked += 4;
        let is_last = (bh[0] & 0x80) != 0;
        let block_type = bh[0] & 0x7F;
        let length = ((bh[1] as usize) << 16) | ((bh[2] as usize) << 8) | (bh[3] as usize);

        if block_type == 6 && length >= 32 && length <= max_bytes {
            let payload = read_exact_vec(reader, length)?;
            let mut pos = 4usize; // picture type
            if pos + 4 > payload.len() {
                return None;
            }
            let mime_len =
                u32::from_be_bytes([payload[pos], payload[pos + 1], payload[pos + 2], payload[pos + 3]])
                    as usize;
            pos = pos.checked_add(4)?.checked_add(mime_len)?;
            if pos + 4 > payload.len() {
                return None;
            }
            let desc_len =
                u32::from_be_bytes([payload[pos], payload[pos + 1], payload[pos + 2], payload[pos + 3]])
                    as usize;
            pos = pos.checked_add(4)?.checked_add(desc_len)?.checked_add(16)?;
            if pos + 4 > payload.len() {
                return None;
            }
            let data_len =
                u32::from_be_bytes([payload[pos], payload[pos + 1], payload[pos + 2], payload[pos + 3]])
                    as usize;
            pos += 4;
            if data_len >= 1 && data_len <= max_bytes && pos + data_len <= payload.len() {
                return Some(payload[pos..pos + data_len].to_vec());
            }
            return None;
        } else {
            if !skip_exact(reader, length as u64) {
                return None;
            }
            total_walked += length as u64;
        }
        if is_last {
            break;
        }
    }
    None
}

// ── Streaming FLAC Writer ────────────────────────────────────────────────────

pub fn rewrite_flac_stream<R: Read, W: Write>(
    input: &mut R,
    output: &mut W,
    tags: Option<&EditableTags>,
    extras: &ExtraTagPayload,
) -> bool {
    let Some(magic) = read_exact_arr::<_, 4>(input) else {
        return false;
    };
    if &magic != b"fLaC" {
        return false;
    }

    let mut blocks: Vec<(u8, Vec<u8>)> = Vec::new();
    let mut vendor = "ReChord".to_string();
    let mut existing_comments: Vec<(String, String)> = Vec::new();
    let mut had_vorbis_block = false;
    let mut had_picture_block = false;
    let mut total_block_bytes = 0usize;

    let modify_comments = tags.is_some()
        || extras
            .plain_lyrics
            .as_deref()
            .is_some_and(|s| !s.trim().is_empty())
        || extras
            .word_lyrics
            .as_deref()
            .is_some_and(|s| !s.trim().is_empty());

    let new_picture_payload = extras
        .cover_art
        .as_ref()
        .filter(|c| !c.bytes.is_empty())
        .and_then(|cover| {
            let encoded = encode_flac_picture(cover);
            (encoded.len() <= MAX_FLAC_BLOCK_BYTES).then_some(encoded)
        });
    let replace_picture =
        (extras.replace_cover && extras.cover_art.is_none()) || new_picture_payload.is_some();

    loop {
        let Some(hdr) = read_exact_arr::<_, 4>(input) else {
            return false;
        };
        let is_last = (hdr[0] & 0x80) != 0;
        let block_type = hdr[0] & 0x7F;
        let len = ((hdr[1] as usize) << 16) | ((hdr[2] as usize) << 8) | (hdr[3] as usize);
        total_block_bytes = total_block_bytes.saturating_add(len);
        if total_block_bytes > MAX_METADATA_BYTES {
            return false;
        }
        let Some(payload) = read_exact_vec(input, len) else {
            return false;
        };
        match block_type {
            1 => {
                // Spend/drop PADDING blocks on rewrite (valid FLAC and keeps files compact).
            }
            4 => {
                had_vorbis_block = true;
                if modify_comments {
                    if let Some(v) = parse_vorbis_comments_preserving(&payload, &mut existing_comments)
                    {
                        vendor = v;
                    }
                } else {
                    blocks.push((4, payload));
                }
            }
            6 => {
                had_picture_block = true;
                if !replace_picture {
                    blocks.push((6, payload));
                }
            }
            _ => blocks.push((block_type, payload)),
        }
        if is_last {
            break;
        }
    }

    if blocks.is_empty() || blocks[0].0 != 0 {
        return false;
    }

    if modify_comments {
        let updated = merge_vorbis_comments(&existing_comments, tags, extras);
        if updated.is_empty()
            && !had_vorbis_block
            && new_picture_payload.is_none()
            && !(replace_picture && had_picture_block)
        {
            return false;
        }
        let vorbis_payload = encode_vorbis_comments(&vendor, &updated);
        if vorbis_payload.len() > MAX_FLAC_BLOCK_BYTES {
            return false;
        }
        blocks.insert(1, (4, vorbis_payload));
    }

    if let Some(pic) = new_picture_payload {
        blocks.push((6, pic));
    }

    if output.write_all(&magic).is_err() {
        return false;
    }
    let last_idx = blocks.len() - 1;
    for (i, (btype, payload)) in blocks.iter().enumerate() {
        let last_bit = if i == last_idx { 0x80u8 } else { 0u8 };
        let len = payload.len();
        let bh = [
            last_bit | (btype & 0x7F),
            ((len >> 16) & 0xFF) as u8,
            ((len >> 8) & 0xFF) as u8,
            (len & 0xFF) as u8,
        ];
        if output.write_all(&bh).is_err() || output.write_all(payload).is_err() {
            return false;
        }
    }
    copy_to_end(input, output) && output.flush().is_ok()
}

