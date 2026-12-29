//! Embedded lyrics extraction across MP4/M4A, FLAC, ID3v2 (v2.2/v2.3/v2.4),
//! Matroska/WebM, and Ogg Vorbis/Opus.
//!
//! Sole source of truth replacing `EmbeddedLyrics.kt`'s container parsers.
//! Prefers `BITCHORD_LYRICS` (word-timed enhanced A2 LRC) over standard lyrics tags
//! (`©lyr`, `LYRICS`, `UNSYNCEDLYRICS`, `USLT`/`ULT`).

use std::path::Path;

use crate::range_reader::{read_exact_range, FileReader, RangeReader, SliceReader};
use crate::util::{decode_latin1, find_subslice, WORD_LYRICS_FIELD};
use crate::TagError;

pub const MAX_TAG_BYTES: usize = 8 * 1024 * 1024;

const FLAC_VORBIS_COMMENT: u8 = 4;
const MATROSKA_UNKNOWN_CLUSTER_TAIL_BYTES: u64 = 1024 * 1024;
const ID_EBML: u64 = 0x1A45_DFA3;
const ID_SEGMENT: u64 = 0x1853_8067;
const ID_TAGS: u64 = 0x1254_C367;
const ID_TAGNAME: &[u8] = &[0x45, 0xA3];
const ID_TAGSTRING: &[u8] = &[0x44, 0x87];
const DATA_ATOM: &[u8] = b"data";
const LYR_ATOM: &[u8] = &[0xA9, b'l', b'y', b'r'];

pub fn extract_embedded_lyrics<R: RangeReader + ?Sized>(
    reader: &mut R,
) -> Result<Option<String>, TagError> {
    let total = reader.size();
    if total < 12 {
        return Ok(None);
    }
    let probe_len = total.min(16) as usize;
    let Some(probe) = read_exact_range(reader, 0, probe_len)? else {
        return Ok(None);
    };
    let found = if probe.starts_with(b"fLaC") {
        flac_seekable(reader)?
    } else if probe.starts_with(&[0x1A, 0x45, 0xDF, 0xA3]) {
        matroska_seekable(reader)?
    } else if is_mp4_magic(&probe) {
        mp4_seekable(reader)?
    } else if probe.starts_with(b"OggS") {
        ogg_seekable(reader)?
    } else if probe.starts_with(b"ID3") {
        id3_seekable(reader)?
    } else {
        None
    };
    Ok(found.filter(|s| !s.trim().is_empty()))
}

pub fn extract_embedded_lyrics_from_path<P: AsRef<Path>>(
    path: P,
) -> Result<Option<String>, TagError> {
    let mut reader = FileReader::open(path)?;
    extract_embedded_lyrics(&mut reader)
}

pub fn extract_embedded_lyrics_from_bytes(bytes: &[u8]) -> Option<String> {
    let found = if bytes.starts_with(b"fLaC") {
        flac_bytes(bytes)
    } else if bytes.starts_with(&[0x1A, 0x45, 0xDF, 0xA3]) {
        matroska_bytes(bytes)
    } else if is_mp4_magic(bytes) {
        mp4_bytes(bytes)
    } else if bytes.starts_with(b"OggS") {
        let mut reader = SliceReader::new(bytes);
        ogg_seekable(&mut reader).ok().flatten()
    } else if bytes.starts_with(b"ID3") {
        id3_bytes(bytes)
    } else {
        None
    };
    found.filter(|s| !s.trim().is_empty())
}

fn is_mp4_magic(bytes: &[u8]) -> bool {
    bytes.len() >= 12 && &bytes[4..8] == b"ftyp"
}

// ── MP4 / M4A ─────────────────────────────────────────────────────────────────

fn mp4_seekable<R: RangeReader + ?Sized>(reader: &mut R) -> Result<Option<String>, TagError> {
    let total = reader.size();
    let mut pos = 0u64;
    let mut box_count = 0usize;
    while pos.saturating_add(8) <= total && box_count < 2_048 {
        box_count += 1;
        let Some(hdr) = read_exact_range(reader, pos, 8)? else {
            return Ok(None);
        };
        let declared = read_u32(&hdr, 0);
        let (header_len, size) = if declared == 1 {
            let Some(ext) = read_exact_range(reader, pos + 8, 8)? else {
                return Ok(None);
            };
            (16u64, read_u64(&ext, 0))
        } else if declared == 0 {
            (8u64, total - pos)
        } else {
            (8u64, declared)
        };
        if size < header_len {
            return Ok(None);
        }
        let Some(next_pos) = pos.checked_add(size) else {
            return Ok(None);
        };
        if next_pos > total {
            return Ok(None);
        }
        if &hdr[4..8] == b"moov" {
            if size > MAX_TAG_BYTES as u64 {
                return Ok(None);
            }
            let Some(moov_bytes) = read_exact_range(reader, pos, size as usize)? else {
                return Ok(None);
            };
            return Ok(ilst_text(&moov_bytes, 0, moov_bytes.len(), true)
                .or_else(|| ilst_text(&moov_bytes, 0, moov_bytes.len(), false)));
        }
        pos = next_pos;
    }
    Ok(None)
}

fn mp4_bytes(bytes: &[u8]) -> Option<String> {
    let (start, end) = top_level_box(bytes, b"moov")?;
    ilst_text(bytes, start, end, true).or_else(|| ilst_text(bytes, start, end, false))
}

fn top_level_box(bytes: &[u8], btype: &[u8; 4]) -> Option<(usize, usize)> {
    let mut pos = 0usize;
    while pos + 8 <= bytes.len() {
        let declared = read_u32(bytes, pos);
        let (header_len, size) = if declared == 1 {
            if pos + 16 > bytes.len() {
                return None;
            }
            (16u64, read_u64(bytes, pos + 8))
        } else if declared == 0 {
            (8u64, (bytes.len() - pos) as u64)
        } else {
            (8u64, declared)
        };
        if size < header_len || size > i32::MAX as u64 {
            return None;
        }
        let size_usize = size as usize;
        let end = pos.saturating_add(size_usize).min(bytes.len());
        if &bytes[pos + 4..pos + 8] == btype {
            return Some((pos, end));
        }
        if size_usize == 0 || pos.checked_add(size_usize).is_none() {
            return None;
        }
        pos += size_usize;
    }
    None
}

fn ilst_text(bytes: &[u8], from: usize, end_exclusive: usize, freeform: bool) -> Option<String> {
    let marker = if freeform {
        WORD_LYRICS_FIELD.as_bytes()
    } else {
        LYR_ATOM
    };
    let slice_end = end_exclusive.min(bytes.len());
    let mut at = from.min(slice_end);
    while at < slice_end {
        let rel = find_subslice(&bytes[at..slice_end], marker)?;
        let found = at + rel;
        let data_rel = find_subslice(&bytes[found..slice_end], DATA_ATOM)?;
        let data_at = found + data_rel;
        if let Some(text) = data_text(bytes, data_at, slice_end) {
            return Some(text);
        }
        at = found + marker.len();
    }
    None
}

fn data_text(bytes: &[u8], data_at: usize, end_exclusive: usize) -> Option<String> {
    let start = data_at.checked_sub(4)?;
    if data_at + 12 > end_exclusive {
        return None;
    }
    let size = read_u32(bytes, start) as usize;
    if size <= 16 || start.checked_add(size).is_none_or(|e| e > end_exclusive) {
        return None;
    }
    // Type indicator 1 is UTF-8 text (skip binary/cover 13/14).
    if read_u32(bytes, data_at + 4) != 1 {
        return None;
    }
    let text_start = data_at + 12;
    let text_end = start + size;
    if text_start >= text_end {
        return None;
    }
    Some(String::from_utf8_lossy(&bytes[text_start..text_end]).into_owned())
}

// ── FLAC ──────────────────────────────────────────────────────────────────────

fn flac_seekable<R: RangeReader + ?Sized>(reader: &mut R) -> Result<Option<String>, TagError> {
    let total = reader.size();
    let mut pos = 4u64;
    let mut block_count = 0usize;
    while pos.saturating_add(4) <= total && block_count < 256 {
        block_count += 1;
        let Some(hdr) = read_exact_range(reader, pos, 4)? else {
            return Ok(None);
        };
        let flags = hdr[0];
        let length =
            ((hdr[1] as usize) << 16) | ((hdr[2] as usize) << 8) | (hdr[3] as usize);
        let start = pos + 4;
        if start.saturating_add(length as u64) > total {
            return Ok(None);
        }
        if (flags & 0x7F) == FLAC_VORBIS_COMMENT {
            if length > MAX_TAG_BYTES {
                return Ok(None);
            }
            let Some(payload) = read_exact_range(reader, start, length)? else {
                return Ok(None);
            };
            return Ok(vorbis_comment_lyrics(&payload, 0, payload.len()));
        }
        if (flags & 0x80) != 0 {
            return Ok(None);
        }
        pos = start + length as u64;
    }
    Ok(None)
}

fn flac_bytes(bytes: &[u8]) -> Option<String> {
    let mut pos = 4usize;
    while pos + 4 <= bytes.len() {
        let flags = bytes[pos];
        let length = ((bytes[pos + 1] as usize) << 16)
            | ((bytes[pos + 2] as usize) << 8)
            | (bytes[pos + 3] as usize);
        let start = pos + 4;
        if start.checked_add(length).is_none_or(|e| e > bytes.len()) {
            return None;
        }
        if (flags & 0x7F) == FLAC_VORBIS_COMMENT {
            return vorbis_comment_lyrics(bytes, start, start + length);
        }
        if (flags & 0x80) != 0 {
            return None;
        }
        pos = start + length;
    }
    None
}

fn vorbis_comment_lyrics(bytes: &[u8], start: usize, end: usize) -> Option<String> {
    let mut pos = start;
    let read_le = |p: &mut usize| -> Option<usize> {
        if *p + 4 > end {
            return None;
        }
        let v = u32::from_le_bytes([bytes[*p], bytes[*p + 1], bytes[*p + 2], bytes[*p + 3]]);
        *p += 4;
        Some(v as usize)
    };
    let vendor_len = read_le(&mut pos)?;
    pos = pos.checked_add(vendor_len)?;
    if pos > end {
        return None;
    }
    let count = read_le(&mut pos)?.min(4_096);
    let mut plain: Option<String> = None;
    for _ in 0..count {
        let Some(length) = read_le(&mut pos) else {
            return plain;
        };
        if pos.checked_add(length).is_none_or(|e| e > end) {
            return plain;
        }
        let entry = String::from_utf8_lossy(&bytes[pos..pos + length]);
        pos += length;
        let Some((raw_name, value)) = entry.split_once('=') else {
            continue;
        };
        if value.trim().is_empty() {
            continue;
        }
        if raw_name.eq_ignore_ascii_case(WORD_LYRICS_FIELD) {
            return Some(value.to_string());
        }
        if raw_name.eq_ignore_ascii_case("LYRICS")
            || (raw_name.eq_ignore_ascii_case("UNSYNCEDLYRICS") && plain.is_none())
        {
            plain = Some(value.to_string());
        }
    }
    plain
}

// ── Ogg Vorbis / Opus ─────────────────────────────────────────────────────────

fn ogg_seekable<R: RangeReader + ?Sized>(reader: &mut R) -> Result<Option<String>, TagError> {
    let Some(packet) = extract_ogg_comment_packet(reader)? else {
        return Ok(None);
    };
    if packet.len() > 7 && packet[0] == 3 && &packet[1..7] == b"vorbis" {
        Ok(vorbis_comment_lyrics(&packet, 7, packet.len()))
    } else if packet.len() > 8 && &packet[0..8] == b"OpusTags" {
        Ok(vorbis_comment_lyrics(&packet, 8, packet.len()))
    } else {
        Ok(None)
    }
}

fn extract_ogg_comment_packet<R: RangeReader + ?Sized>(
    reader: &mut R,
) -> Result<Option<Vec<u8>>, TagError> {
    let total = reader.size();
    let mut pos = 0u64;
    let mut packet_index = 0usize;
    let mut comment_buf: Vec<u8> = Vec::new();
    let mut collecting = false;
    let mut page_count = 0usize;

    while pos.saturating_add(27) <= total && page_count < 512 {
        page_count += 1;
        let Some(hdr) = read_exact_range(reader, pos, 27)? else {
            return Ok(None);
        };
        if !hdr.starts_with(b"OggS") {
            return Ok(None);
        }
        let seg_count = hdr[26] as usize;
        if seg_count == 0 {
            pos += 27;
            continue;
        }
        let Some(lacing) = read_exact_range(reader, pos + 27, seg_count)? else {
            return Ok(None);
        };
        let payload_off = pos + 27 + seg_count as u64;
        let page_bytes: u64 = lacing.iter().map(|&b| b as u64).sum();
        if payload_off.saturating_add(page_bytes) > total {
            return Ok(None);
        }

        let mut seg_cursor = payload_off;
        for &seg_len_u8 in &lacing {
            let seg_len = seg_len_u8 as usize;
            if packet_index == 1 {
                collecting = true;
                if seg_len > 0 {
                    if comment_buf.len().saturating_add(seg_len) > MAX_TAG_BYTES {
                        return Ok(None);
                    }
                    let Some(chunk) = read_exact_range(reader, seg_cursor, seg_len)? else {
                        return Ok(None);
                    };
                    comment_buf.extend_from_slice(&chunk);
                }
            }
            seg_cursor += seg_len as u64;
            if seg_len < 255 {
                if collecting {
                    return Ok(Some(comment_buf));
                }
                packet_index += 1;
                if packet_index > 1 {
                    return Ok(None);
                }
            }
        }
        pos = payload_off + page_bytes;
    }

    if collecting && !comment_buf.is_empty() {
        Ok(Some(comment_buf))
    } else {
        Ok(None)
    }
}

// ── Matroska / WebM ───────────────────────────────────────────────────────────

struct ReaderVint {
    value: u64,
    width: usize,
    is_unknown: bool,
}

fn matroska_seekable<R: RangeReader + ?Sized>(reader: &mut R) -> Result<Option<String>, TagError> {
    let total = reader.size();
    let Some(ebml_id) = read_reader_element_id(reader, 0)? else {
        return Ok(None);
    };
    if ebml_id.value != ID_EBML {
        return Ok(None);
    }
    let Some(ebml_sz) = read_reader_vint_size(reader, ebml_id.width as u64)? else {
        return Ok(None);
    };
    if ebml_sz.is_unknown {
        return Ok(None);
    }
    let Some(seg_start) = (ebml_id.width as u64)
        .checked_add(ebml_sz.width as u64)
        .and_then(|v| v.checked_add(ebml_sz.value))
    else {
        return Ok(None);
    };
    let Some(seg_id) = read_reader_element_id(reader, seg_start)? else {
        return Ok(None);
    };
    if seg_id.value != ID_SEGMENT {
        return Ok(None);
    }
    let Some(seg_sz) = read_reader_vint_size(reader, seg_start + seg_id.width as u64)? else {
        return Ok(None);
    };
    let seg_content_start = seg_start + seg_id.width as u64 + seg_sz.width as u64;
    let seg_end = if seg_sz.is_unknown {
        total
    } else {
        total.min(seg_content_start.saturating_add(seg_sz.value))
    };

    let mut pos = seg_content_start;
    let mut count = 0usize;
    let mut plain: Option<String> = None;
    while pos < seg_end && count < 65_536 {
        count += 1;
        let Some(id) = read_reader_element_id(reader, pos)? else {
            break;
        };
        let Some(sz) = read_reader_vint_size(reader, pos + id.width as u64)? else {
            break;
        };
        if sz.is_unknown {
            let tail_len = (seg_end - pos).min(MATROSKA_UNKNOWN_CLUSTER_TAIL_BYTES) as usize;
            if tail_len > 0 {
                if let Some(tail) = read_exact_range(reader, seg_end - tail_len as u64, tail_len)? {
                    if let Some(word) = matroska_find_tag(&tail, WORD_LYRICS_FIELD) {
                        return Ok(Some(word));
                    }
                    if plain.is_none() {
                        plain = matroska_find_tag(&tail, "LYRICS");
                    }
                }
            }
            break;
        }
        let content_start = pos + id.width as u64 + sz.width as u64;
        let Some(elem_end) = content_start.checked_add(sz.value) else {
            break;
        };
        if elem_end > seg_end {
            break;
        }
        if id.value == ID_TAGS && sz.value >= 1 && sz.value <= MAX_TAG_BYTES as u64 {
            if let Some(payload) = read_exact_range(reader, content_start, sz.value as usize)? {
                if let Some(word) = matroska_find_tag(&payload, WORD_LYRICS_FIELD) {
                    return Ok(Some(word));
                }
                if plain.is_none() {
                    plain = matroska_find_tag(&payload, "LYRICS");
                }
            }
        }
        pos = elem_end;
    }
    Ok(plain)
}

fn matroska_bytes(bytes: &[u8]) -> Option<String> {
    if let Some(word) = matroska_find_tag(bytes, WORD_LYRICS_FIELD) {
        return Some(word);
    }
    matroska_find_tag(bytes, "LYRICS")
}

fn matroska_find_tag(bytes: &[u8], name: &str) -> Option<String> {
    let needle = name.as_bytes();
    let mut from = 0usize;
    while from < bytes.len() {
        let rel = find_subslice(&bytes[from..], needle)?;
        let at = from + rel;
        from = at + needle.len();
        if at < 3 || bytes[at - 3] != ID_TAGNAME[0] || bytes[at - 2] != ID_TAGNAME[1] {
            continue;
        }
        if (bytes[at - 1] & 0x7F) as usize != needle.len() {
            continue;
        }
        let Some(str_rel) = find_subslice(&bytes[from..], ID_TAGSTRING) else {
            continue;
        };
        let str_at = from + str_rel;
        let Some((val_len, width)) = read_vint_slice(bytes, str_at + 2) else {
            continue;
        };
        let value_at = str_at + 2 + width;
        let Ok(val_usize) = usize::try_from(val_len) else {
            continue;
        };
        if val_usize == 0
            || value_at
                .checked_add(val_usize)
                .is_none_or(|e| e > bytes.len())
        {
            continue;
        }
        let val = String::from_utf8_lossy(&bytes[value_at..value_at + val_usize]);
        if !val.trim().is_empty() {
            return Some(val.into_owned());
        }
    }
    None
}

fn read_reader_element_id<R: RangeReader + ?Sized>(
    reader: &mut R,
    offset: u64,
) -> Result<Option<ReaderVint>, TagError> {
    let Some(first_buf) = read_exact_range(reader, offset, 1)? else {
        return Ok(None);
    };
    let b0 = first_buf[0];
    let mut width = 1usize;
    let mut mask = 0x80u8;
    while mask != 0 && (b0 & mask) == 0 {
        mask >>= 1;
        width += 1;
    }
    if mask == 0 || width > 4 {
        return Ok(None);
    }
    let bytes = if width == 1 {
        first_buf
    } else {
        let Some(b) = read_exact_range(reader, offset, width)? else {
            return Ok(None);
        };
        b
    };
    let mut value = b0 as u64;
    for &b in &bytes[1..width] {
        value = (value << 8) | (b as u64);
    }
    Ok(Some(ReaderVint {
        value,
        width,
        is_unknown: false,
    }))
}

fn read_reader_vint_size<R: RangeReader + ?Sized>(
    reader: &mut R,
    offset: u64,
) -> Result<Option<ReaderVint>, TagError> {
    let Some(first_buf) = read_exact_range(reader, offset, 1)? else {
        return Ok(None);
    };
    let b0 = first_buf[0];
    let mut width = 1usize;
    let mut mask = 0x80u8;
    while mask != 0 && (b0 & mask) == 0 {
        mask >>= 1;
        width += 1;
    }
    if mask == 0 || width > 8 {
        return Ok(None);
    }
    let bytes = if width == 1 {
        first_buf
    } else {
        let Some(b) = read_exact_range(reader, offset, width)? else {
            return Ok(None);
        };
        b
    };
    let mut value = (b0 & (mask - 1)) as u64;
    for &b in &bytes[1..width] {
        value = (value << 8) | (b as u64);
    }
    let max_val = (1u64 << (7 * width)) - 1;
    Ok(Some(ReaderVint {
        value,
        width,
        is_unknown: value == max_val,
    }))
}

fn read_vint_slice(bytes: &[u8], offset: usize) -> Option<(u64, usize)> {
    if offset >= bytes.len() {
        return None;
    }
    let first = bytes[offset];
    if first == 0 {
        return None;
    }
    let mut width = 1usize;
    let mut mask = 0x80u8;
    while (first & mask) == 0 {
        mask >>= 1;
        width += 1;
    }
    if offset + width > bytes.len() || width > 8 {
        return None;
    }
    let mut value = (first & !mask) as u64;
    for &b in &bytes[offset + 1..offset + width] {
        value = (value << 8) | (b as u64);
    }
    Some((value, width))
}

// ── ID3v2 (MP3) ───────────────────────────────────────────────────────────────

fn id3_seekable<R: RangeReader + ?Sized>(reader: &mut R) -> Result<Option<String>, TagError> {
    let Some(hdr) = read_exact_range(reader, 0, 10)? else {
        return Ok(None);
    };
    let tag_body_size = syncsafe(&hdr, 6);
    if tag_body_size == 0 {
        return Ok(None);
    }
    let total = reader
        .size()
        .min((10u64 + tag_body_size as u64).min(MAX_TAG_BYTES as u64)) as usize;
    let Some(buf) = read_exact_range(reader, 0, total)? else {
        return Ok(None);
    };
    Ok(id3_bytes(&buf))
}

fn id3_bytes(head: &[u8]) -> Option<String> {
    if head.len() < 10 {
        return None;
    }
    let major = head[3];
    if !(2..=4).contains(&major) {
        return None;
    }
    let flags = head[5];
    let tag_end = head.len().min(10usize.saturating_add(syncsafe(head, 6)));
    let owned;
    let bytes = if (flags & 0x80) != 0 && major < 4 {
        owned = de_unsync(&head[10..tag_end]);
        owned.as_slice()
    } else {
        &head[10..tag_end]
    };

    let mut at = 0usize;
    if (flags & 0x40) != 0 && major >= 3 && bytes.len() >= 4 {
        at = if major == 4 {
            syncsafe(bytes, 0)
        } else {
            (read_u32(bytes, 0) as usize).saturating_add(4)
        };
    }

    let id_len = if major == 2 { 3 } else { 4 };
    let header_len = if major == 2 { 6 } else { 10 };
    let wanted_uslt: &[u8] = if major == 2 { b"ULT" } else { b"USLT" };
    let mut plain: Option<String> = None;

    while at.checked_add(header_len).is_some_and(|e| e <= bytes.len()) {
        if bytes[at] == 0 {
            break;
        }
        let id = &bytes[at..at + id_len];
        let size = match major {
            2 => {
                ((bytes[at + 3] as usize) << 16)
                    | ((bytes[at + 4] as usize) << 8)
                    | (bytes[at + 5] as usize)
            }
            4 => syncsafe(bytes, at + 4),
            _ => read_u32(bytes, at + 4) as usize,
        };
        let body = at + header_len;
        if size == 0 || body.checked_add(size).is_none_or(|e| e > bytes.len()) {
            break;
        }
        let frame = &bytes[body..body + size];
        if id == b"TXXX" {
            if let Some(word) = txxx_word_lyrics(frame) {
                return Some(word);
            }
        } else if id == wanted_uslt && plain.is_none() {
            plain = uslt_text(frame);
        }
        at = body + size;
    }
    plain
}

fn txxx_word_lyrics(frame: &[u8]) -> Option<String> {
    if frame.len() < 2 {
        return None;
    }
    let encoding = frame[0];
    let wide = encoding == 1 || encoding == 2;
    let body = &frame[1..];
    let term_pos = find_terminator(body, wide)?;
    let desc = decode_id3_str(encoding, &body[..term_pos])?;
    if !desc.trim().eq_ignore_ascii_case(WORD_LYRICS_FIELD) {
        return None;
    }
    let val_start = term_pos + if wide { 2 } else { 1 };
    if val_start >= body.len() {
        return None;
    }
    let val = decode_id3_str(encoding, &body[val_start..])?;
    let trimmed = val.trim_end_matches('\0');
    (!trimmed.trim().is_empty()).then(|| trimmed.to_string())
}

fn uslt_text(frame: &[u8]) -> Option<String> {
    if frame.len() < 5 {
        return None;
    }
    let encoding = frame[0];
    if encoding > 3 {
        return None;
    }
    let wide = encoding == 1 || encoding == 2;
    let rest = &frame[4..];
    let term_pos = find_terminator(rest, wide)?;
    let text_start = term_pos + if wide { 2 } else { 1 };
    if text_start >= rest.len() {
        return None;
    }
    let decoded = decode_id3_str(encoding, &rest[text_start..])?;
    let trimmed = decoded.trim_end_matches('\0');
    (!trimmed.trim().is_empty()).then(|| trimmed.to_string())
}

fn find_terminator(bytes: &[u8], wide: bool) -> Option<usize> {
    let mut i = 0usize;
    if !wide {
        while i < bytes.len() {
            if bytes[i] == 0 {
                return Some(i);
            }
            i += 1;
        }
    } else {
        while i + 1 < bytes.len() {
            if bytes[i] == 0 && bytes[i + 1] == 0 {
                return Some(i);
            }
            i += 2;
        }
    }
    None
}

fn decode_id3_str(encoding: u8, bytes: &[u8]) -> Option<String> {
    match encoding {
        0 => Some(decode_latin1(bytes)),
        1 => Some(decode_utf16_with_bom(bytes, false)),
        2 => Some(decode_utf16_with_bom(bytes, true)),
        3 => Some(String::from_utf8_lossy(bytes).into_owned()),
        _ => None,
    }
}

fn decode_utf16_with_bom(bytes: &[u8], force_be: bool) -> String {
    let (slice, is_le) = if !force_be && bytes.len() >= 2 {
        if bytes[0] == 0xFF && bytes[1] == 0xFE {
            (&bytes[2..], true)
        } else if bytes[0] == 0xFE && bytes[1] == 0xFF {
            (&bytes[2..], false)
        } else {
            (bytes, false)
        }
    } else {
        (bytes, false)
    };
    let units: Vec<u16> = slice
        .as_chunks::<2>()
        .0
        .iter()
        .map(|&[b0, b1]| {
            if is_le {
                u16::from_le_bytes([b0, b1])
            } else {
                u16::from_be_bytes([b0, b1])
            }
        })
        .collect();
    String::from_utf16_lossy(&units)
}

fn syncsafe(b: &[u8], off: usize) -> usize {
    (((b[off] & 0x7F) as usize) << 21)
        | (((b[off + 1] & 0x7F) as usize) << 14)
        | (((b[off + 2] & 0x7F) as usize) << 7)
        | ((b[off + 3] & 0x7F) as usize)
}

fn de_unsync(bytes: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0usize;
    while i < bytes.len() {
        out.push(bytes[i]);
        if bytes[i] == 0xFF && i + 1 < bytes.len() && bytes[i + 1] == 0x00 {
            i += 2;
        } else {
            i += 1;
        }
    }
    out
}

fn read_u32(b: &[u8], off: usize) -> u64 {
    u32::from_be_bytes([b[off], b[off + 1], b[off + 2], b[off + 3]]) as u64
}

fn read_u64(b: &[u8], off: usize) -> u64 {
    u64::from_be_bytes([
        b[off],
        b[off + 1],
        b[off + 2],
        b[off + 3],
        b[off + 4],
        b[off + 5],
        b[off + 6],
        b[off + 7],
    ])
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{rewrite_audio_tags_bytes, EditableTags, ExtraTagPayload};

    fn make_mp4_box(btype: &[u8; 4], payload: &[u8]) -> Vec<u8> {
        let mut out = Vec::with_capacity(8 + payload.len());
        out.extend_from_slice(&((8 + payload.len()) as u32).to_be_bytes());
        out.extend_from_slice(btype);
        out.extend_from_slice(payload);
        out
    }

    #[test]
    fn round_trips_word_lyrics_across_mp4_flac_webm() {
        let plain = "[00:01.00]two words";
        let enhanced = "[00:01.00]<00:01.00>two <00:01.40>words<00:02.00>";
        let tags = EditableTags {
            title: "t".into(),
            artist: "a".into(),
            album: String::new(),
            album_artist: String::new(),
            track_number: None,
            disc_number: None,
            genre: String::new(),
            year: String::new(),
        };
        let extras = ExtraTagPayload {
            plain_lyrics: Some(plain.into()),
            word_lyrics: Some(enhanced.into()),
            preserve_blank_tags: true,
            ..Default::default()
        };

        // MP4
        let mut mp4 = make_mp4_box(b"ftyp", b"isom");
        mp4.extend_from_slice(&make_mp4_box(b"moov", &[]));
        let tagged_mp4 = rewrite_audio_tags_bytes(&mp4, "m4a", Some(&tags), &extras).unwrap();
        assert_eq!(
            extract_embedded_lyrics_from_bytes(&tagged_mp4).as_deref(),
            Some(enhanced)
        );
        let mut sr = SliceReader::new(&tagged_mp4);
        assert_eq!(
            extract_embedded_lyrics(&mut sr).unwrap().as_deref(),
            Some(enhanced)
        );

        // FLAC
        let mut flac = b"fLaC".to_vec();
        flac.extend_from_slice(&[0x80, 0, 0, 34]);
        flac.extend_from_slice(&[0u8; 34]);
        flac.push(0xFF);
        let tagged_flac = rewrite_audio_tags_bytes(&flac, "flac", Some(&tags), &extras).unwrap();
        assert_eq!(
            extract_embedded_lyrics_from_bytes(&tagged_flac).as_deref(),
            Some(enhanced)
        );

        // WebM
        let mut webm = vec![0x1A, 0x45, 0xDF, 0xA3, 0x84, 0, 0, 0, 0];
        let body = [0x1F, 0x43, 0xB6, 0x75, 0x83, 0xE7, 0x81, 0x00];
        webm.extend_from_slice(&[0x18, 0x53, 0x80, 0x67, 0x01, 0, 0, 0, 0, 0, 0, body.len() as u8]);
        webm.extend_from_slice(&body);
        let tagged_webm = rewrite_audio_tags_bytes(&webm, "webm", Some(&tags), &extras).unwrap();
        assert_eq!(
            extract_embedded_lyrics_from_bytes(&tagged_webm).as_deref(),
            Some(enhanced)
        );
    }

    #[test]
    fn reads_id3_uslt_utf16_with_bom() {
        let lyrics = "слова песни";
        let mut utf16 = vec![0xFEu8, 0xFF];
        for u in lyrics.encode_utf16() {
            utf16.extend_from_slice(&u.to_be_bytes());
        }
        let mut body = vec![1u8]; // UTF-16
        body.extend_from_slice(b"eng");
        body.extend_from_slice(&[0, 0]); // empty desc terminator
        body.extend_from_slice(&utf16);
        let mut frame = b"USLT".to_vec();
        frame.extend_from_slice(&(body.len() as u32).to_be_bytes());
        frame.extend_from_slice(&[0, 0]);
        frame.extend_from_slice(&body);
        let mut id3 = b"ID3".to_vec();
        id3.extend_from_slice(&[3, 0, 0]);
        let sz = frame.len();
        id3.extend_from_slice(&[
            ((sz >> 21) & 0x7F) as u8,
            ((sz >> 14) & 0x7F) as u8,
            ((sz >> 7) & 0x7F) as u8,
            (sz & 0x7F) as u8,
        ]);
        id3.extend_from_slice(&frame);
        id3.extend_from_slice(&[0xFF, 0xFB, 0x90, 0x00]);
        assert_eq!(
            extract_embedded_lyrics_from_bytes(&id3).as_deref(),
            Some(lyrics)
        );
    }
}
