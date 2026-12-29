//! Bounded ranged embedded cover-art extraction across all 10 supported audio containers:
//! ID3v2 (v2.2/v2.3/v2.4), FLAC, MP4/M4A/ALAC, Ogg Vorbis/Opus, DSF, DFF/DSDIFF,
//! WAV, AIFF/AIFC, WavPack/APE (APEv2), and Matroska/WebM.
//!
//! Sole source of truth replacing `EmbeddedArt.kt`'s container parsers.
//! Transient I/O errors from [`RangeReader`] propagate as `Err(TagError::Io(_))` so
//! remote callers (`RemoteArtReader`) never negatively cache network/offline failures.

use std::path::Path;

use crate::range_reader::{FileReader, RangeCursor, RangeReader, SliceReader};
use crate::util::base64_decode_mime;
use crate::TagError;

/// Largest single picture kept — phone screens don't need more.
pub const MAX_PICTURE_BYTES: usize = 8 * 1024 * 1024;

/// Largest tag region walked before giving up on a file.
const MAX_WALK_BYTES: usize = 16 * 1024 * 1024;

/// Maximum container chunks or APEv2 items inspected per file.
const MAX_CHUNKS: usize = 4_096;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ExtractedPicture {
    pub bytes: Vec<u8>,
    pub mime: String,
}

pub fn extract_embedded_art<R: RangeReader + ?Sized>(
    reader: &mut R,
) -> Result<Option<ExtractedPicture>, TagError> {
    let magic = reader.read_at(0, 12)?;
    if magic.len() < 12 {
        return Ok(None);
    }
    if &magic[0..3] == b"ID3" {
        return id3(reader, &magic, 0);
    }
    if &magic[0..4] == b"fLaC" {
        return flac(reader);
    }
    if &magic[4..8] == b"ftyp" {
        return mp4(reader);
    }
    if &magic[0..4] == b"OggS" {
        return ogg(reader);
    }
    if &magic[0..4] == b"DSD " {
        return dsf(reader);
    }
    if &magic[0..4] == b"FRM8" {
        return dff(reader, &magic);
    }
    if &magic[0..4] == b"RIFF" && &magic[8..12] == b"WAVE" {
        return walk_fourcc_chunks(reader, false);
    }
    if &magic[0..4] == b"FORM" && (&magic[8..12] == b"AIFF" || &magic[8..12] == b"AIFC") {
        return walk_fourcc_chunks(reader, true);
    }
    if &magic[0..4] == b"wvpk" || &magic[0..4] == b"MAC " {
        return ape_tag(reader);
    }
    if magic[0..4] == [0x1A, 0x45, 0xDF, 0xA3] {
        return matroska(reader);
    }
    Ok(None)
}

pub fn extract_embedded_art_from_path<P: AsRef<Path>>(
    path: P,
) -> Result<Option<ExtractedPicture>, TagError> {
    let mut reader = FileReader::open(path)?;
    extract_embedded_art(&mut reader)
}

pub fn extract_embedded_art_from_bytes(bytes: &[u8]) -> Option<ExtractedPicture> {
    let mut reader = SliceReader::new(bytes);
    extract_embedded_art(&mut reader).ok().flatten()
}

// ── ID3v2 (MP3, DSF, DFF, WAV, AIFF) ──────────────────────────────────────────

fn id3<R: RangeReader + ?Sized>(
    reader: &mut R,
    magic: &[u8],
    base_offset: u64,
) -> Result<Option<ExtractedPicture>, TagError> {
    if magic.len() < 10 || &magic[0..3] != b"ID3" {
        return Ok(None);
    }
    let version = magic[3];
    if !(2..=4).contains(&version) {
        return Ok(None);
    }
    let unsync = (magic[5] & 0x80) != 0;
    let Some(tag_size) = syncsafe(magic, 6) else {
        return Ok(None);
    };
    if tag_size == 0 || tag_size > MAX_WALK_BYTES {
        return Ok(None);
    }
    let total = reader.size();
    if total > 0 {
        let Some(tag_end) = base_offset.checked_add(10).and_then(|v| v.checked_add(tag_size as u64))
        else {
            return Ok(None);
        };
        if tag_end > total {
            return Ok(None);
        }
    }
    let Some(body_offset) = base_offset.checked_add(10) else {
        return Ok(None);
    };
    let tag = reader.read_at(body_offset, tag_size)?;
    if tag.len() < tag_size {
        return Ok(None);
    }

    let mut pos = 0usize;
    if (magic[5] & 0x40) != 0 && tag.len() >= 4 {
        let declared = if version == 4 {
            syncsafe(&tag, 0).unwrap_or(0)
        } else {
            u32_be_sat(&tag, 0).unwrap_or(0)
        };
        let mut candidates = Vec::with_capacity(4);
        candidates.push(declared);
        if let Some(sub4) = declared.checked_sub(4) {
            candidates.push(sub4);
        }
        candidates.push(6);
        candidates.push(10);
        let Some(found) = candidates
            .into_iter()
            .find(|&at| at <= tag.len() && frames_start(&tag, at, version))
        else {
            return Ok(None);
        };
        pos = found;
    }

    let id_len = if version == 2 { 3 } else { 4 };
    let head_len = if version == 2 { 6 } else { 10 };
    let mut fallback: Option<ExtractedPicture> = None;

    while pos + 10 <= tag.len() {
        if pos + id_len + 3 > tag.len() {
            break;
        }
        let id = &tag[pos..pos + id_len];
        if id.iter().all(|&b| b == 0) {
            break;
        }
        let is_picture = (version == 2 && id == b"PIC") || (version != 2 && id == b"APIC");
        let size = if version == 2 {
            u24_be(&tag, pos + 3).unwrap_or(0)
        } else if version == 4 {
            syncsafe(&tag, pos + 4).unwrap_or(0)
        } else {
            u32_be_sat(&tag, pos + 4).unwrap_or(0)
        };
        let valid_id = id.iter().all(|&b| b.is_ascii_alphanumeric());
        let frame_end = pos.saturating_add(head_len).saturating_add(size);
        if (size == 0 || frame_end > tag.len() + 1 || !valid_id) && !is_picture {
            break;
        }
        if is_picture && size > 0 && frame_end <= tag.len() {
            let raw = &tag[pos + head_len..frame_end];
            let payload_owned;
            let payload = if unsync {
                payload_owned = deunsync(raw);
                payload_owned.as_slice()
            } else {
                raw
            };
            if let Some((pic_type, pic)) = picture_from_apic(payload, version) {
                if pic_type == 3 {
                    return Ok(Some(pic));
                }
                if fallback.is_none() {
                    fallback = Some(pic);
                }
            }
            // If we only want one pass and already found a non-front picture, keep scanning
            // remaining frames in case a Front Cover (type 3) follows.
        }
        if size == 0 || frame_end <= pos {
            break;
        }
        pos = frame_end;
    }

    Ok(fallback)
}

fn frames_start(tag: &[u8], at: usize, version: u8) -> bool {
    if at + 4 > tag.len() {
        return false;
    }
    if tag[at..at + 4].iter().all(|&b| b == 0) {
        return true;
    }
    let id_len = if version == 2 { 3 } else { 4 };
    if at + id_len > tag.len() {
        return false;
    }
    tag[at..at + id_len].iter().all(|&b| b.is_ascii_alphanumeric())
}

fn deunsync(raw: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(raw.len());
    let mut r = 0usize;
    while r < raw.len() {
        out.push(raw[r]);
        if raw[r] == 0xFF && r + 1 < raw.len() && raw[r + 1] == 0x00 {
            r += 1;
        }
        r += 1;
    }
    out
}

fn picture_from_apic(payload: &[u8], version: u8) -> Option<(u8, ExtractedPicture)> {
    if payload.is_empty() {
        return None;
    }
    if version == 2 {
        // encoding(1) + format(3) + type(1) + description + data
        if payload.len() < 6 {
            return None;
        }
        let format = String::from_utf8_lossy(&payload[1..4]).to_ascii_uppercase();
        let mime = if format == "PNG" {
            "image/png"
        } else {
            "image/jpeg"
        };
        let pic_type = payload[4];
        let at = skip_null(payload, 5, 1)?;
        let pic = make_picture(payload[at..].to_vec(), Some(mime))?;
        Some((pic_type, pic))
    } else {
        let mime_end = payload[1..].iter().position(|&b| b == 0).map(|p| p + 1)?;
        let mime_raw = String::from_utf8_lossy(&payload[1..mime_end]);
        let mime = (!mime_raw.trim().is_empty()).then_some(mime_raw.as_ref());
        let type_idx = mime_end + 1;
        if type_idx >= payload.len() {
            return None;
        }
        let pic_type = payload[type_idx];
        let encoding = payload[0];
        let width = if encoding == 1 || encoding == 2 { 2 } else { 1 };
        let at = skip_null(payload, type_idx + 1, width)?;
        let pic = make_picture(payload[at..].to_vec(), mime)?;
        Some((pic_type, pic))
    }
}

fn skip_null(payload: &[u8], mut i: usize, width: usize) -> Option<usize> {
    while i + width <= payload.len() {
        if payload[i..i + width].iter().all(|&b| b == 0) {
            return Some(i + width);
        }
        i += if width == 2 && payload[i] != 0 { 2 } else { 1 };
    }
    None
}

// ── FLAC ──────────────────────────────────────────────────────────────────────

fn flac<R: RangeReader + ?Sized>(reader: &mut R) -> Result<Option<ExtractedPicture>, TagError> {
    let mut cursor = RangeCursor::new(reader);
    cursor.seek(4);
    let mut walked = 0usize;
    let mut fallback: Option<ExtractedPicture> = None;
    loop {
        let head = match cursor.bytes(4) {
            Ok(h) => h,
            Err(e) => return if fallback.is_some() { Ok(fallback) } else { Err(e) },
        };
        if head.len() < 4 {
            return Ok(fallback);
        }
        let last = (head[0] & 0x80) != 0;
        let block_type = head[0] & 0x7F;
        let length = u24_be(&head, 1).unwrap_or(0);
        if length > MAX_PICTURE_BYTES + 1024 {
            return Ok(fallback);
        }
        walked = walked.saturating_add(4);
        if walked > MAX_WALK_BYTES {
            return Ok(fallback);
        }
        let block_pos = cursor.position;
        if block_type == 6 {
            let pic_res = match flac_picture_at(&mut cursor, block_pos, length) {
                Ok(p) => p,
                Err(e) => return if fallback.is_some() { Ok(fallback) } else { Err(e) },
            };
            if let Some((pic_type, pic)) = pic_res {
                if pic_type == 3 {
                    return Ok(Some(pic));
                }
                if fallback.is_none() {
                    fallback = Some(pic);
                }
            }
        }
        cursor.seek(block_pos.saturating_add(length as u64));
        if last {
            return Ok(fallback);
        }
    }
}

fn flac_picture_at<R: RangeReader + ?Sized>(
    cursor: &mut RangeCursor<'_, R>,
    at: u64,
    length: usize,
) -> Result<Option<(u32, ExtractedPicture)>, TagError> {
    let header_fetch = length.min(4096);
    cursor.seek(at);
    let head = cursor.bytes(header_fetch)?;
    if head.len() < 8 {
        return Ok(None);
    }
    let Some(pic_type) = u32_be_raw(&head, 0) else {
        return Ok(None);
    };
    let Some(mime_len) = u32_be_sat(&head, 4) else {
        return Ok(None);
    };
    let mut pos = 8usize;
    if pos.checked_add(mime_len).is_none_or(|e| e > head.len()) {
        return Ok(None);
    }
    let mime_str = String::from_utf8_lossy(&head[pos..pos + mime_len]).into_owned();
    pos += mime_len;
    let Some(desc_len) = u32_be_sat(&head, pos) else {
        return Ok(None);
    };
    pos += 4;
    // Skip description + width(4) + height(4) + depth(4) + colors(4) + data_len(4)
    let Some(data_len_pos) = pos.checked_add(desc_len).and_then(|v| v.checked_add(16)) else {
        return Ok(None);
    };
    let data_len = if data_len_pos + 4 <= head.len() {
        u32_be_sat(&head, data_len_pos).unwrap_or(0)
    } else if data_len_pos + 4 <= length {
        cursor.seek(at.saturating_add(data_len_pos as u64));
        let len_bytes = cursor.bytes(4)?;
        if len_bytes.len() < 4 {
            return Ok(None);
        }
        u32_be_sat(&len_bytes, 0).unwrap_or(0)
    } else {
        return Ok(None);
    };
    if data_len == 0 || data_len > MAX_PICTURE_BYTES {
        return Ok(None);
    }
    let data_offset = at.saturating_add((data_len_pos + 4) as u64);
    cursor.seek(data_offset);
    let data = cursor.bytes(data_len)?;
    if data.len() != data_len {
        return Ok(None);
    }
    let mime = (!mime_str.trim().is_empty()).then_some(mime_str.as_str());
    Ok(make_picture(data, mime).map(|p| (pic_type, p)))
}

fn flac_picture_bytes(payload: &[u8]) -> Option<ExtractedPicture> {
    if payload.len() < 32 {
        return None;
    }
    let mut pos = 4usize; // skip picture type
    let mime_len = u32_be_sat(payload, pos)?;
    pos += 4;
    if pos.checked_add(mime_len).is_none_or(|e| e > payload.len()) {
        return None;
    }
    let mime_raw = String::from_utf8_lossy(&payload[pos..pos + mime_len]);
    let mime = (!mime_raw.trim().is_empty()).then_some(mime_raw.as_ref());
    pos += mime_len;
    let desc_len = u32_be_sat(payload, pos)?;
    pos += 4;
    let data_len_pos = pos.checked_add(desc_len)?.checked_add(16)?;
    if data_len_pos + 4 > payload.len() {
        return None;
    }
    let data_len = u32_be_sat(payload, data_len_pos)?;
    let data_start = data_len_pos + 4;
    if data_len == 0
        || data_len > MAX_PICTURE_BYTES
        || data_start.checked_add(data_len).is_none_or(|e| e > payload.len())
    {
        return None;
    }
    make_picture(payload[data_start..data_start + data_len].to_vec(), mime)
}

// ── MP4 / M4A / ALAC ──────────────────────────────────────────────────────────

#[derive(Clone, Copy)]
struct BoxSpan {
    start: u64,
    end: u64,
}

fn mp4<R: RangeReader + ?Sized>(reader: &mut R) -> Result<Option<ExtractedPicture>, TagError> {
    let mut cursor = RangeCursor::new(reader);
    let total = cursor.size();
    let Some(moov) = find_box(&mut cursor, 0, total, b"moov", 0)? else {
        return Ok(None);
    };
    let Some(udta) = find_box(&mut cursor, moov.start, moov.end, b"udta", 1)? else {
        return Ok(None);
    };
    let Some(meta) = find_box(&mut cursor, udta.start, udta.end, b"meta", 2)? else {
        return Ok(None);
    };
    let Some(meta_children_start) = meta.start.checked_add(4) else {
        return Ok(None);
    };
    let Some(ilst) = find_box(&mut cursor, meta_children_start, meta.end, b"ilst", 3)? else {
        return Ok(None);
    };
    let Some(covr) = find_box(&mut cursor, ilst.start, ilst.end, b"covr", 4)? else {
        return Ok(None);
    };
    let Some(data) = find_box(&mut cursor, covr.start, covr.end, b"data", 5)? else {
        return Ok(None);
    };
    cursor.seek(data.start);
    let head = cursor.bytes(8)?;
    if head.len() < 8 {
        return Ok(None);
    }
    let kind = u32_be_raw(&head, 0).unwrap_or(0);
    let mime = match kind {
        13 => Some("image/jpeg"),
        14 => Some("image/png"),
        27 => Some("image/bmp"),
        _ => None,
    };
    let payload_len = data.end.saturating_sub(data.start).saturating_sub(8);
    if payload_len == 0 || payload_len > MAX_PICTURE_BYTES as u64 {
        return Ok(None);
    }
    let bytes = cursor.bytes(payload_len as usize)?;
    if bytes.len() != payload_len as usize {
        return Ok(None);
    }
    Ok(make_picture(bytes, mime))
}

fn box_header<R: RangeReader + ?Sized>(
    cursor: &mut RangeCursor<'_, R>,
    at: u64,
    until: u64,
) -> Result<Option<([u8; 4], u64, u64)>, TagError> {
    cursor.seek(at);
    let head = cursor.bytes(8)?;
    if head.len() < 8 {
        return Ok(None);
    }
    let mut size = u32_be_raw(&head, 0).unwrap_or(0) as u64;
    let btype: [u8; 4] = [head[4], head[5], head[6], head[7]];
    let mut header_len = 8u64;
    if size == 1 {
        let ext = cursor.bytes(8)?;
        if ext.len() < 8 {
            return Ok(None);
        }
        size = u64_be(&ext, 0).unwrap_or(0);
        header_len = 16;
        if size < header_len {
            return Ok(None);
        }
    } else if size == 0 {
        size = until.saturating_sub(at).min(MAX_WALK_BYTES as u64);
    }
    if size < header_len {
        return Ok(None);
    }
    // Allow skipping large media payload boxes (`mdat`) when seeking to a trailing `moov`.
    if &btype != b"mdat" && size > (MAX_WALK_BYTES as u64) * 4 {
        return Ok(None);
    }
    let Some(end) = at.checked_add(size) else {
        return Ok(None);
    };
    if end > until {
        return Ok(None);
    }
    let Some(payload_start) = at.checked_add(header_len) else {
        return Ok(None);
    };
    Ok(Some((btype, payload_start, end)))
}

fn find_box<R: RangeReader + ?Sized>(
    cursor: &mut RangeCursor<'_, R>,
    from: u64,
    until: u64,
    want: &[u8; 4],
    depth: u8,
) -> Result<Option<BoxSpan>, TagError> {
    if depth > 8 || from >= until {
        return Ok(None);
    }
    let mut at = from;
    let mut boxes = 0usize;
    while at.saturating_add(8) <= until && boxes < 256 {
        let Some((btype, payload_start, payload_end)) = box_header(cursor, at, until)? else {
            return Ok(None);
        };
        if &btype == want {
            return Ok(Some(BoxSpan {
                start: payload_start,
                end: payload_end,
            }));
        }
        boxes += 1;
        if payload_end <= at {
            break;
        }
        at = payload_end;
    }
    Ok(None)
}

// ── Ogg Vorbis / Opus ─────────────────────────────────────────────────────────

fn ogg<R: RangeReader + ?Sized>(reader: &mut R) -> Result<Option<ExtractedPicture>, TagError> {
    let mut cursor = RangeCursor::new(reader);
    let mut pages = 0usize;
    let mut packet: Vec<u8> = Vec::new();
    let mut at = 0u64;
    while pages < 64 {
        pages += 1;
        cursor.seek(at);
        let head = cursor.bytes(27)?;
        if head.len() < 27 || &head[0..4] != b"OggS" {
            return Ok(None);
        }
        let continued = (head[5] & 0x01) != 0;
        let seg_count = head[26] as usize;
        let table = cursor.bytes(seg_count)?;
        if table.len() < seg_count {
            return Ok(None);
        }
        let body_len: usize = table.iter().map(|&b| b as usize).sum();
        if packet.len().saturating_add(body_len) > MAX_WALK_BYTES {
            return Ok(None);
        }
        let body = cursor.bytes(body_len)?;
        if body.len() < body_len {
            return Ok(None);
        }
        if continued {
            packet.extend_from_slice(&body);
        } else {
            packet = body;
        }
        at = cursor.position;
        if table.last().is_some_and(|&last| last < 255) {
            if packet.len() > 7 && packet[0] == 0x03 && &packet[1..7] == b"vorbis" {
                return Ok(vorbis_picture(&packet, false));
            }
            if packet.len() > 8 && &packet[0..8] == b"OpusTags" {
                return Ok(vorbis_picture(&packet, true));
            }
            packet.clear();
            if pages > 4 {
                return Ok(None);
            }
        }
        if cursor.position > MAX_WALK_BYTES as u64 {
            return Ok(None);
        }
    }
    Ok(None)
}

fn vorbis_picture(packet: &[u8], opus: bool) -> Option<ExtractedPicture> {
    let mut pos = if opus { 8 } else { 7 };
    let vendor_len = u32_le_usize(packet, pos)?;
    pos = pos.checked_add(4)?.checked_add(vendor_len)?;
    if pos > packet.len() {
        return None;
    }
    let count = u32_le_usize(packet, pos)?;
    pos += 4;
    if count > 10_000 {
        return None;
    }
    for _ in 0..count {
        let len = u32_le_usize(packet, pos)?;
        pos += 4;
        if pos.checked_add(len).is_none_or(|e| e > packet.len()) {
            return None;
        }
        let field = String::from_utf8_lossy(&packet[pos..pos + len]);
        pos += len;
        if field
            .as_bytes()
            .get(..23)
            .is_some_and(|p| p.eq_ignore_ascii_case(b"METADATA_BLOCK_PICTURE="))
        {
            if let Some(decoded) = base64_decode_mime(&field[23..]) {
                if let Some(pic) = flac_picture_bytes(&decoded) {
                    return Some(pic);
                }
            }
        }
    }
    None
}

// ── DSF (trailing ID3v2 at metadataOffset) ────────────────────────────────────

fn dsf<R: RangeReader + ?Sized>(reader: &mut R) -> Result<Option<ExtractedPicture>, TagError> {
    let head = reader.read_at(0, 28)?;
    if head.len() < 28 {
        return Ok(None);
    }
    let Some(metadata_offset) = u64_le(&head, 20) else {
        return Ok(None);
    };
    let total = reader.size();
    if metadata_offset <= 28 || metadata_offset > total.saturating_sub(10) {
        return Ok(None);
    }
    let id3_magic = reader.read_at(metadata_offset, 10)?;
    if id3_magic.len() < 10 {
        return Ok(None);
    }
    id3(reader, &id3_magic, metadata_offset)
}

// ── DFF / DSDIFF (`FRM8` + `DSD `, chunk walk to `ID3 `) ──────────────────────

fn dff<R: RangeReader + ?Sized>(
    reader: &mut R,
    magic: &[u8],
) -> Result<Option<ExtractedPicture>, TagError> {
    let form_type = reader.read_at(12, 4)?;
    if form_type.len() < 4 || form_type.as_slice() != b"DSD " {
        return Ok(None);
    }
    let form_data_size = u64_be(magic, 4).unwrap_or(0);
    let total = reader.size();
    let limit = if form_data_size > 0 {
        total.min(12u64.saturating_add(form_data_size))
    } else {
        total
    };
    let mut at = 16u64;
    let mut chunks = 0usize;
    while at.saturating_add(12) <= limit && chunks < MAX_CHUNKS {
        chunks += 1;
        let head = reader.read_at(at, 12)?;
        if head.len() < 12 {
            return Ok(None);
        }
        let id = &head[0..4];
        let raw_size = i64::from_be_bytes(head[4..12].try_into().unwrap());
        if raw_size < 0 {
            return Ok(None);
        }
        let chunk_size = raw_size as u64;
        let payload_start = at + 12;
        if (id == b"ID3 " || id == b"id3 ")
            && chunk_size >= 10
            && chunk_size <= (MAX_WALK_BYTES as u64) + 10
        {
            let id3_magic = reader.read_at(payload_start, 10)?;
            if id3_magic.len() >= 10 {
                if let Some(pic) = id3(reader, &id3_magic, payload_start)? {
                    return Ok(Some(pic));
                }
            }
        }
        let Some(padded) = chunk_size.checked_add(chunk_size & 1) else {
            return Ok(None);
        };
        let Some(next) = payload_start.checked_add(padded) else {
            return Ok(None);
        };
        if next <= at || next > limit {
            break;
        }
        at = next;
    }
    Ok(None)
}

// ── WAV (`RIFF`/`WAVE`) & AIFF/AIFC (`FORM`/`AIFF`|`AIFC`) ────────────────────

fn walk_fourcc_chunks<R: RangeReader + ?Sized>(
    reader: &mut R,
    big_endian_size: bool,
) -> Result<Option<ExtractedPicture>, TagError> {
    let mut at = 12u64;
    let mut chunks = 0usize;
    let total = reader.size();
    while at.saturating_add(8) <= total && chunks < MAX_CHUNKS {
        chunks += 1;
        let head = reader.read_at(at, 8)?;
        if head.len() < 8 {
            return Ok(None);
        }
        let id = &head[0..4];
        let chunk_size = if big_endian_size {
            u32_be_raw(&head, 4).unwrap_or(0) as u64
        } else {
            u32_le_raw(&head, 4).unwrap_or(0) as u64
        };
        let payload_start = at + 8;
        if (id == b"id3 " || id == b"ID3 ")
            && chunk_size >= 10
            && chunk_size <= (MAX_WALK_BYTES as u64) + 10
        {
            let id3_magic = reader.read_at(payload_start, 10)?;
            if id3_magic.len() >= 10 {
                if let Some(pic) = id3(reader, &id3_magic, payload_start)? {
                    return Ok(Some(pic));
                }
            }
        }
        let Some(padded) = chunk_size.checked_add(chunk_size & 1) else {
            return Ok(None);
        };
        let Some(next) = payload_start.checked_add(padded) else {
            return Ok(None);
        };
        if next <= at || next > total {
            break;
        }
        at = next;
    }
    Ok(None)
}

// ── WavPack (`wvpk`) & Monkey's Audio (`MAC `) — trailing APEv2 ───────────────

fn ape_tag<R: RangeReader + ?Sized>(reader: &mut R) -> Result<Option<ExtractedPicture>, TagError> {
    let file_size = reader.size();
    if file_size < 32 || file_size >= i64::MAX as u64 {
        return Ok(None);
    }
    let ape_end = if file_size >= 160 {
        let id3v1 = reader.read_at(file_size - 128, 3)?;
        if id3v1.as_slice() == b"TAG" {
            file_size - 128
        } else {
            file_size
        }
    } else {
        file_size
    };
    if ape_end < 32 {
        return Ok(None);
    }
    let footer = reader.read_at(ape_end - 32, 32)?;
    if footer.len() < 32 || &footer[0..8] != b"APETAGEX" {
        return Ok(None);
    }
    let version = u32_le_raw(&footer, 8).unwrap_or(0);
    if version != 2000 && version != 1000 {
        return Ok(None);
    }
    let tag_size = u32_le_raw(&footer, 12).unwrap_or(0) as u64;
    let item_count = u32_le_raw(&footer, 16).unwrap_or(0) as usize;
    if tag_size < 32 || tag_size > MAX_WALK_BYTES as u64 {
        return Ok(None);
    }
    if item_count == 0 || item_count > MAX_CHUNKS {
        return Ok(None);
    }
    let items_size = (tag_size - 32) as usize;
    if items_size == 0 || (items_size as u64) > ape_end - 32 {
        return Ok(None);
    }
    let items_start = ape_end - tag_size;
    let body = reader.read_at(items_start, items_size)?;
    if body.len() < items_size {
        return Ok(None);
    }

    let mut pos = 0usize;
    let mut fallback: Option<ExtractedPicture> = None;
    for _ in 0..item_count {
        if pos + 8 > body.len() {
            break;
        }
        let value_len = u32_le_raw(&body, pos).unwrap_or(0) as usize;
        let flags = u32_le_raw(&body, pos + 4).unwrap_or(0);
        pos += 8;
        let Some(key_end) = body[pos..].iter().position(|&b| b == 0).map(|p| p + pos) else {
            break;
        };
        let key = String::from_utf8_lossy(&body[pos..key_end]).to_ascii_lowercase();
        pos = key_end + 1;
        if pos.checked_add(value_len).is_none_or(|e| e > body.len()) {
            break;
        }
        let is_binary = ((flags >> 1) & 3) == 1;
        if is_binary && value_len > 4 && value_len <= MAX_PICTURE_BYTES + 512 {
            let is_front = key == "cover art (front)";
            if is_front || (fallback.is_none() && key.starts_with("cover art")) {
                if let Some(pic) = extract_ape_picture(&body[pos..pos + value_len]) {
                    if is_front {
                        return Ok(Some(pic));
                    }
                    fallback = Some(pic);
                }
            }
        }
        pos += value_len;
    }
    Ok(fallback)
}

fn extract_ape_picture(value: &[u8]) -> Option<ExtractedPicture> {
    if let Some(nul_idx) = value.iter().position(|&b| b == 0) {
        if nul_idx + 4 < value.len() {
            if let Some(pic) = make_picture(value[nul_idx + 1..].to_vec(), None) {
                return Some(pic);
            }
        }
    }
    if sniff_mime(value).is_some() {
        return make_picture(value.to_vec(), None);
    }
    None
}

// ── Matroska / WebM ───────────────────────────────────────────────────────────

fn matroska<R: RangeReader + ?Sized>(reader: &mut R) -> Result<Option<ExtractedPicture>, TagError> {
    let mut c = RangeCursor::new(reader);
    let size = c.size();
    if read_ebml_id(&mut c, size)? != Some(0x1A45_DFA3) {
        return Ok(None);
    }
    let Some(Some(ebml_sz)) = read_ebml_sz(&mut c, size)? else {
        return Ok(None);
    };
    c.seek(c.position.saturating_add(ebml_sz));
    if read_ebml_id(&mut c, size)? != Some(0x1853_8067) {
        return Ok(None);
    }
    let Some(seg_sz_opt) = read_ebml_sz(&mut c, size)? else {
        return Ok(None);
    };
    let seg_end = match seg_sz_opt {
        Some(seg_sz) => size.min(c.position.saturating_add(seg_sz)),
        None => size,
    };

    let mut elems = 0usize;
    while c.position < seg_end && elems < MAX_CHUNKS {
        elems += 1;
        let Some(id) = read_ebml_id(&mut c, seg_end)? else {
            break;
        };
        let Some(Some(sz)) = read_ebml_sz(&mut c, seg_end)? else {
            break;
        };
        let Some(next) = c.position.checked_add(sz) else {
            break;
        };
        if next > seg_end {
            break;
        }
        if id == 0x1941_A469 && sz >= 1 && sz <= MAX_WALK_BYTES as u64 {
            // Attachments
            let att_end = next;
            let mut best: Option<ExtractedPicture> = None;
            let mut att_count = 0usize;
            while c.position < att_end && att_count < 64 {
                att_count += 1;
                let Some(aid) = read_ebml_id(&mut c, att_end)? else {
                    break;
                };
                let Some(Some(asz)) = read_ebml_sz(&mut c, att_end)? else {
                    break;
                };
                let Some(anext) = c.position.checked_add(asz) else {
                    break;
                };
                if anext > att_end {
                    break;
                }
                if aid == 0x61A7 {
                    // AttachedFile
                    let mut file_name: Option<String> = None;
                    let mut mime: Option<String> = None;
                    let mut data: Option<Vec<u8>> = None;
                    while c.position < anext {
                        let Some(fid) = read_ebml_id(&mut c, anext)? else {
                            break;
                        };
                        let Some(Some(fsz)) = read_ebml_sz(&mut c, anext)? else {
                            break;
                        };
                        let Some(fnext) = c.position.checked_add(fsz) else {
                            break;
                        };
                        if fnext > anext {
                            break;
                        }
                        match fid {
                            0x466E if (1..=1024).contains(&fsz) => {
                                let b = c.bytes(fsz as usize)?;
                                file_name = Some(String::from_utf8_lossy(&b).trim().to_string());
                            }
                            0x4660 if (1..=256).contains(&fsz) => {
                                let b = c.bytes(fsz as usize)?;
                                mime = Some(String::from_utf8_lossy(&b).trim().to_string());
                            }
                            0x465C if fsz >= 1 && fsz <= MAX_PICTURE_BYTES as u64 => {
                                data = Some(c.bytes(fsz as usize)?);
                            }
                            _ => {}
                        }
                        c.seek(fnext);
                    }
                    if let Some(pic_bytes) = data {
                        let is_image = mime.as_deref().is_some_and(|m| {
                            m.as_bytes()
                                .get(..6)
                                .is_some_and(|p| p.eq_ignore_ascii_case(b"image/"))
                        }) || sniff_mime(&pic_bytes).is_some();
                        if is_image {
                            if let Some(candidate) = make_picture(pic_bytes, mime.as_deref()) {
                                let preferred = file_name.as_deref().is_some_and(|n| {
                                    let lower = n.to_ascii_lowercase();
                                    lower.contains("cover") || lower.contains("front")
                                });
                                if preferred {
                                    return Ok(Some(candidate));
                                }
                                if best.is_none() {
                                    best = Some(candidate);
                                }
                            }
                        }
                    }
                }
                c.seek(anext);
            }
            if best.is_some() {
                return Ok(best);
            }
        }
        c.seek(next);
    }
    Ok(None)
}

fn read_ebml_id<R: RangeReader + ?Sized>(
    c: &mut RangeCursor<'_, R>,
    limit: u64,
) -> Result<Option<u64>, TagError> {
    if c.position >= limit {
        return Ok(None);
    }
    let b0 = c.bytes(1)?;
    if b0.is_empty() {
        return Ok(None);
    }
    let first = b0[0];
    let mut w = 1usize;
    let mut mask = 0x80u8;
    while mask != 0 && (first & mask) == 0 {
        mask >>= 1;
        w += 1;
    }
    if mask == 0 || w > 4 || c.position.saturating_add((w - 1) as u64) > limit {
        return Ok(None);
    }
    let mut v = first as u64;
    if w > 1 {
        let rest = c.bytes(w - 1)?;
        if rest.len() < w - 1 {
            return Ok(None);
        }
        for b in rest {
            v = (v << 8) | (b as u64);
        }
    }
    Ok(Some(v))
}

/// Returns `Ok(None)` on EOF/malformed, `Ok(Some(None))` on unknown EBML size (all 1s),
/// `Ok(Some(Some(val)))` on known size.
fn read_ebml_sz<R: RangeReader + ?Sized>(
    c: &mut RangeCursor<'_, R>,
    limit: u64,
) -> Result<Option<Option<u64>>, TagError> {
    if c.position >= limit {
        return Ok(None);
    }
    let b0 = c.bytes(1)?;
    if b0.is_empty() {
        return Ok(None);
    }
    let first = b0[0];
    let mut w = 1usize;
    let mut mask = 0x80u8;
    while mask != 0 && (first & mask) == 0 {
        mask >>= 1;
        w += 1;
    }
    if mask == 0 || w > 8 || c.position.saturating_add((w - 1) as u64) > limit {
        return Ok(None);
    }
    let mut v = (first & (mask - 1)) as u64;
    if w > 1 {
        let rest = c.bytes(w - 1)?;
        if rest.len() < w - 1 {
            return Ok(None);
        }
        for b in rest {
            v = (v << 8) | (b as u64);
        }
    }
    let max_val = (1u64 << (7 * w)) - 1;
    if v == max_val {
        Ok(Some(None))
    } else {
        Ok(Some(Some(v)))
    }
}

// ── Byte & MIME helpers ───────────────────────────────────────────────────────

fn make_picture(bytes: Vec<u8>, mime: Option<&str>) -> Option<ExtractedPicture> {
    if bytes.is_empty() || bytes.len() > MAX_PICTURE_BYTES {
        return None;
    }
    let resolved_mime = mime
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .or_else(|| sniff_mime(&bytes))
        .unwrap_or("image/jpeg")
        .to_string();
    Some(ExtractedPicture {
        bytes,
        mime: resolved_mime,
    })
}

pub fn sniff_mime(bytes: &[u8]) -> Option<&'static str> {
    if bytes.len() < 4 {
        return None;
    }
    if bytes[0] == 0xFF && bytes[1] == 0xD8 {
        Some("image/jpeg")
    } else if bytes[0] == 0x89 && bytes[1] == 0x50 {
        Some("image/png")
    } else if bytes[0] == b'G' && bytes[1] == b'I' {
        Some("image/gif")
    } else if bytes[0] == b'B' && bytes[1] == b'M' {
        Some("image/bmp")
    } else if bytes.len() >= 12 && bytes[8] == b'W' && bytes[9] == b'E' {
        Some("image/webp")
    } else {
        None
    }
}

fn syncsafe(bytes: &[u8], at: usize) -> Option<usize> {
    if at + 4 > bytes.len() {
        return None;
    }
    Some(
        (((bytes[at] & 0x7F) as usize) << 21)
            | (((bytes[at + 1] & 0x7F) as usize) << 14)
            | (((bytes[at + 2] & 0x7F) as usize) << 7)
            | ((bytes[at + 3] & 0x7F) as usize),
    )
}

fn u24_be(bytes: &[u8], at: usize) -> Option<usize> {
    if at + 3 > bytes.len() {
        return None;
    }
    Some(
        ((bytes[at] as usize) << 16)
            | ((bytes[at + 1] as usize) << 8)
            | (bytes[at + 2] as usize),
    )
}

fn u32_be_raw(bytes: &[u8], at: usize) -> Option<u32> {
    if at + 4 > bytes.len() {
        return None;
    }
    Some(u32::from_be_bytes([
        bytes[at],
        bytes[at + 1],
        bytes[at + 2],
        bytes[at + 3],
    ]))
}

fn u32_be_sat(bytes: &[u8], at: usize) -> Option<usize> {
    let v = u32_be_raw(bytes, at)?;
    Some((v as usize).min(i32::MAX as usize))
}

fn u32_le_raw(bytes: &[u8], at: usize) -> Option<u32> {
    if at + 4 > bytes.len() {
        return None;
    }
    Some(u32::from_le_bytes([
        bytes[at],
        bytes[at + 1],
        bytes[at + 2],
        bytes[at + 3],
    ]))
}

fn u32_le_usize(bytes: &[u8], at: usize) -> Option<usize> {
    u32_le_raw(bytes, at).map(|v| v as usize)
}

fn u64_be(bytes: &[u8], at: usize) -> Option<u64> {
    if at + 8 > bytes.len() {
        return None;
    }
    Some(u64::from_be_bytes(bytes[at..at + 8].try_into().ok()?))
}

fn u64_le(bytes: &[u8], at: usize) -> Option<u64> {
    if at + 8 > bytes.len() {
        return None;
    }
    Some(u64::from_le_bytes(bytes[at..at + 8].try_into().ok()?))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::util::base64_encode;

    const JPEG: &[u8] = &[0xFF, 0xD8, 0xFF, 0xE0, 1, 2, 3, 4];
    const PNG: &[u8] = &[0x89, 0x50, 0x4E, 0x47, 5, 6, 7, 8];

    fn make_syncsafe(v: usize) -> [u8; 4] {
        [
            ((v >> 21) & 0x7F) as u8,
            ((v >> 14) & 0x7F) as u8,
            ((v >> 7) & 0x7F) as u8,
            (v & 0x7F) as u8,
        ]
    }

    fn make_mp4_box(btype: &[u8; 4], payload: &[u8]) -> Vec<u8> {
        let mut out = Vec::with_capacity(8 + payload.len());
        out.extend_from_slice(&((8 + payload.len()) as u32).to_be_bytes());
        out.extend_from_slice(btype);
        out.extend_from_slice(payload);
        out
    }

    fn make_flac_picture(mime: &str, art: &[u8]) -> Vec<u8> {
        let mut p = Vec::new();
        p.extend_from_slice(&3u32.to_be_bytes());
        p.extend_from_slice(&(mime.len() as u32).to_be_bytes());
        p.extend_from_slice(mime.as_bytes());
        p.extend_from_slice(&0u32.to_be_bytes()); // desc
        p.extend_from_slice(&[0u8; 16]);
        p.extend_from_slice(&(art.len() as u32).to_be_bytes());
        p.extend_from_slice(art);
        p
    }

    #[test]
    fn extracts_id3_v23_and_unsync() {
        let stored = [0xFFu8, 0xD8, 0xFF, 0x00, 0xE0, 9];
        let mut apic = vec![0u8];
        apic.extend_from_slice(b"image/jpeg\0");
        apic.push(3);
        apic.extend_from_slice(b"d\0");
        apic.extend_from_slice(&stored);
        let mut frame = b"APIC".to_vec();
        frame.extend_from_slice(&(apic.len() as u32).to_be_bytes());
        frame.extend_from_slice(&[0, 0]);
        frame.extend_from_slice(&apic);
        let mut file = b"ID3".to_vec();
        file.extend_from_slice(&[3, 0, 0x80]);
        file.extend_from_slice(&make_syncsafe(frame.len()));
        file.extend_from_slice(&frame);
        file.extend_from_slice(&[0u8; 64]);

        let pic = extract_embedded_art_from_bytes(&file).unwrap();
        assert_eq!(pic.mime, "image/jpeg");
        assert_eq!(pic.bytes, vec![0xFF, 0xD8, 0xFF, 0xE0, 9]);
    }

    #[test]
    fn extracts_flac_and_rejects_absurd_size() {
        let pic_body = make_flac_picture("image/png", PNG);
        let mut flac = b"fLaC".to_vec();
        flac.extend_from_slice(&[0x00, 0, 0, 34]);
        flac.extend_from_slice(&[0u8; 34]);
        flac.extend_from_slice(&[
            0x86,
            ((pic_body.len() >> 16) & 0xFF) as u8,
            ((pic_body.len() >> 8) & 0xFF) as u8,
            (pic_body.len() & 0xFF) as u8,
        ]);
        flac.extend_from_slice(&pic_body);
        let pic = extract_embedded_art_from_bytes(&flac).unwrap();
        assert_eq!(pic.mime, "image/png");
        assert_eq!(pic.bytes, PNG);

        // Absurd size inside picture block -> None without OOM
        let mut evil = Vec::new();
        evil.extend_from_slice(&3u32.to_be_bytes());
        evil.extend_from_slice(&3u32.to_be_bytes());
        evil.extend_from_slice(b"jpg");
        evil.extend_from_slice(&0u32.to_be_bytes());
        evil.extend_from_slice(&[0u8; 16]);
        evil.extend_from_slice(&(i32::MAX as u32).to_be_bytes());
        evil.extend_from_slice(&[1, 2, 3]);
        let mut evil_flac = b"fLaC".to_vec();
        evil_flac.extend_from_slice(&[0x86, 0, 0, evil.len() as u8]);
        evil_flac.extend_from_slice(&evil);
        assert!(extract_embedded_art_from_bytes(&evil_flac).is_none());
    }

    #[test]
    fn extracts_mp4_after_large_virtual_mdat() {
        let mut data_payload = Vec::new();
        data_payload.extend_from_slice(&14u32.to_be_bytes());
        data_payload.extend_from_slice(&0u32.to_be_bytes());
        data_payload.extend_from_slice(PNG);
        let covr = make_mp4_box(b"covr", &make_mp4_box(b"data", &data_payload));
        let ilst = make_mp4_box(b"ilst", &covr);
        let mut meta_body = vec![0, 0, 0, 0];
        meta_body.extend_from_slice(&ilst);
        let moov = make_mp4_box(b"moov", &make_mp4_box(b"udta", &make_mp4_box(b"meta", &meta_body)));
        let ftyp = make_mp4_box(b"ftyp", b"isom");
        let mdat_size = 32_000_000u64;
        let mut mdat_hdr = (mdat_size as u32).to_be_bytes().to_vec();
        mdat_hdr.extend_from_slice(b"mdat");
        let moov_offset = ftyp.len() as u64 + mdat_size;
        let total = moov_offset + moov.len() as u64;

        struct VirtualMp4 {
            total: u64,
            ftyp: Vec<u8>,
            mdat_hdr: Vec<u8>,
            moov_offset: u64,
            moov: Vec<u8>,
        }
        impl RangeReader for VirtualMp4 {
            fn size(&self) -> u64 {
                self.total
            }
            fn read_at(&mut self, offset: u64, length: usize) -> Result<Vec<u8>, TagError> {
                if offset >= self.total || length == 0 {
                    return Ok(Vec::new());
                }
                let out_len = (length as u64).min(self.total - offset) as usize;
                let mut out = vec![0u8; out_len];
                let segs: [(u64, &[u8]); 3] = [
                    (0, &self.ftyp),
                    (self.ftyp.len() as u64, &self.mdat_hdr),
                    (self.moov_offset, &self.moov),
                ];
                for (seg_start, seg) in segs {
                    let s = offset.max(seg_start);
                    let e = (offset + out_len as u64).min(seg_start + seg.len() as u64);
                    if e > s {
                        out[(s - offset) as usize..(e - offset) as usize]
                            .copy_from_slice(&seg[(s - seg_start) as usize..(e - seg_start) as usize]);
                    }
                }
                Ok(out)
            }
        }
        let mut vr = VirtualMp4 {
            total,
            ftyp,
            mdat_hdr,
            moov_offset,
            moov,
        };
        let pic = extract_embedded_art(&mut vr).unwrap().unwrap();
        assert_eq!(pic.mime, "image/png");
        assert_eq!(pic.bytes, PNG);
    }

    #[test]
    fn extracts_ogg_and_ape_and_propagates_io_errors() {
        // Ogg Opus with multibyte Cyrillic TITLE whose 23rd byte lands mid-character
        let cyrillic = "TITLE=Привет мир привет";
        let b64 = base64_encode(&make_flac_picture("image/jpeg", JPEG));
        let field = format!("METADATA_BLOCK_PICTURE={b64}");
        let mut pkt = b"OpusTags".to_vec();
        pkt.extend_from_slice(&1u32.to_le_bytes());
        pkt.push(b'X');
        pkt.extend_from_slice(&2u32.to_le_bytes());
        pkt.extend_from_slice(&(cyrillic.len() as u32).to_le_bytes());
        pkt.extend_from_slice(cyrillic.as_bytes());
        pkt.extend_from_slice(&(field.len() as u32).to_le_bytes());
        pkt.extend_from_slice(field.as_bytes());
        let mut ogg = Vec::new();
        for body in [b"OpusHead\0\0\0\0\0\0\0\0\0\0\0".as_slice(), pkt.as_slice()] {
            let mut segs = Vec::new();
            let mut rem = body.len();
            while rem >= 255 {
                segs.push(255u8);
                rem -= 255;
            }
            segs.push(rem as u8);
            ogg.extend_from_slice(b"OggS");
            ogg.extend_from_slice(&[0, 0]);
            ogg.extend_from_slice(&[0u8; 20]);
            ogg.push(segs.len() as u8);
            ogg.extend_from_slice(&segs);
            ogg.extend_from_slice(body);
        }
        let pic = extract_embedded_art_from_bytes(&ogg).unwrap();
        assert_eq!(pic.mime, "image/jpeg");
        assert_eq!(pic.bytes, JPEG);

        // APEv2 on WavPack
        let mut ape_val = b"cover.png\0".to_vec();
        ape_val.extend_from_slice(PNG);
        let mut item = Vec::new();
        item.extend_from_slice(&(ape_val.len() as u32).to_le_bytes());
        item.extend_from_slice(&(1u32 << 1).to_le_bytes()); // binary flag
        item.extend_from_slice(b"Cover Art (Front)\0");
        item.extend_from_slice(&ape_val);
        let tag_size = (item.len() + 32) as u32;
        let mut footer = b"APETAGEX".to_vec();
        footer.extend_from_slice(&2000u32.to_le_bytes());
        footer.extend_from_slice(&tag_size.to_le_bytes());
        footer.extend_from_slice(&1u32.to_le_bytes());
        footer.extend_from_slice(&[0u8; 12]);
        let mut wv = b"wvpk".to_vec();
        wv.extend_from_slice(&[0u8; 20]);
        wv.extend_from_slice(&item);
        wv.extend_from_slice(&footer);
        let ape_pic = extract_embedded_art_from_bytes(&wv).unwrap();
        assert_eq!(ape_pic.mime, "image/png");
        assert_eq!(ape_pic.bytes, PNG);

        // Transient I/O error MUST propagate (not swallow as Ok(None))
        struct FailingReader;
        impl RangeReader for FailingReader {
            fn size(&self) -> u64 {
                1024
            }
            fn read_at(&mut self, _offset: u64, _length: usize) -> Result<Vec<u8>, TagError> {
                Err(TagError::Io(std::io::Error::new(
                    std::io::ErrorKind::TimedOut,
                    "network timeout",
                )))
            }
        }
        assert!(extract_embedded_art(&mut FailingReader).is_err());
    }
}
