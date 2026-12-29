use std::fs::{File, OpenOptions};
use std::io::{BufReader, BufWriter, Read, Seek, SeekFrom, Write};
use std::path::Path;

use crate::id3::{read_id3v2_from_seekable, rewrite_id3_tag_block};
use crate::util::{
    copy_exact, decode_latin1, parse_extended80, parse_number, parse_release_date, parse_year,
    read_exact_arr, read_exact_vec, skip_exact, trim_nul_ws, COPY_BUFFER_BYTES, MAX_METADATA_BYTES,
};
use crate::{EditableTags, FastTags};

const MAX_RIFF_FILE_BYTES: u64 = 0xFFFF_FF00;

pub fn read_wav_seekable<R: Read + Seek>(reader: &mut R) -> Option<FastTags> {
    let file_len = reader.seek(SeekFrom::End(0)).ok()?;
    if file_len < 12 {
        return None;
    }
    reader.seek(SeekFrom::Start(0)).ok()?;
    let hdr: [u8; 12] = read_exact_arr(reader)?;
    if &hdr[0..4] != b"RIFF" || &hdr[8..12] != b"WAVE" {
        return None;
    }

    let mut byte_rate = 0u32;
    let mut data_size = 0u64;
    let mut sample_rate_hz: Option<i32> = None;
    let mut bits_per_sample: Option<i32> = None;
    let mut channels: Option<i32> = None;
    let mut info_title: Option<String> = None;
    let mut info_artist: Option<String> = None;
    let mut info_album: Option<String> = None;
    let mut info_track: Option<i32> = None;
    let mut info_genre: Option<String> = None;
    let mut info_year: Option<i32> = None;
    let mut info_release_date: Option<String> = None;
    let mut has_info = false;
    let mut id3_tags: Option<FastTags> = None;
    let mut has_id3 = false;

    let mut pos = 12u64;
    let mut chunks = 0usize;
    while pos + 8 <= file_len && chunks < 4096 {
        chunks += 1;
        reader.seek(SeekFrom::Start(pos)).ok()?;
        let ch: [u8; 8] = read_exact_arr(reader)?;
        let id = &ch[0..4];
        let size = u32::from_le_bytes([ch[4], ch[5], ch[6], ch[7]]) as u64;
        let payload_start = pos + 8;
        let Some(data_end) = payload_start.checked_add(size) else {
            break;
        };
        let next_pos = data_end.saturating_add(size & 1);
        if id == b"data" {
            data_size = size;
        } else if data_end > file_len {
            break;
        } else if id == b"fmt " && (16..=4096).contains(&size) {
            let fmt = read_exact_vec(reader, size as usize)?;
            let ch_n = u16::from_le_bytes([fmt[2], fmt[3]]) as i32;
            let sr = u32::from_le_bytes([fmt[4], fmt[5], fmt[6], fmt[7]]) as i32;
            byte_rate = u32::from_le_bytes([fmt[8], fmt[9], fmt[10], fmt[11]]);
            let bps = u16::from_le_bytes([fmt[14], fmt[15]]) as i32;
            if (1..=16).contains(&ch_n) {
                channels = Some(ch_n);
            }
            if sr > 0 {
                sample_rate_hz = Some(sr);
            }
            if (1..=64).contains(&bps) {
                bits_per_sample = Some(bps);
            }
        } else if id == b"LIST" && (4..=1_048_576).contains(&size) {
            let list_data = read_exact_vec(reader, size as usize)?;
            if list_data.len() >= 4 && &list_data[0..4] == b"INFO" {
                let mut p = 4usize;
                while p + 8 <= list_data.len() {
                    let sub_id = &list_data[p..p + 4];
                    let sub_sz = u32::from_le_bytes([
                        list_data[p + 4],
                        list_data[p + 5],
                        list_data[p + 6],
                        list_data[p + 7],
                    ]) as usize;
                    p += 8;
                    if sub_sz > list_data.len().saturating_sub(p) {
                        break;
                    }
                    let raw = String::from_utf8_lossy(&list_data[p..p + sub_sz]);
                    let val = trim_nul_ws(&raw);
                    let val_opt = (!val.is_empty()).then(|| val.to_string());
                    match sub_id {
                        b"INAM" => {
                            if let Some(v) = val_opt {
                                info_title = Some(v);
                                has_info = true;
                            }
                        }
                        b"IART" => {
                            if let Some(v) = val_opt {
                                info_artist = Some(v);
                                has_info = true;
                            }
                        }
                        b"IPRD" => {
                            if let Some(v) = val_opt {
                                info_album = Some(v);
                                has_info = true;
                            }
                        }
                        b"ITRK" => {
                            if let Some(n) = parse_number(val_opt.as_deref()) {
                                info_track = Some(n);
                                has_info = true;
                            }
                        }
                        b"IGNR" => {
                            if let Some(v) = val_opt {
                                info_genre = Some(v);
                                has_info = true;
                            }
                        }
                        b"ICRD" | b"IDIT" | b"YEAR" => {
                            let parsed_date = parse_release_date(val_opt.as_deref());
                            let parsed_yr =
                                parse_year(parsed_date.as_deref().or(val_opt.as_deref()));
                            if parsed_date.is_some() {
                                info_release_date = parsed_date;
                                has_info = true;
                            }
                            if parsed_yr.is_some() {
                                info_year = parsed_yr;
                                has_info = true;
                            }
                        }
                        _ => {}
                    }
                    p += sub_sz + (sub_sz & 1);
                }
            }
        } else if (id == b"id3 " || id == b"ID3 ") && (10..=MAX_METADATA_BYTES as u64).contains(&size)
        {
            if let Some(t) = read_id3v2_from_seekable(reader, payload_start, size) {
                id3_tags = Some(t);
                has_id3 = true;
            }
        }
        if data_end > file_len {
            break;
        }
        pos = next_pos;
    }

    let duration_ms = if byte_rate > 0 && data_size > 0 {
        Some(((data_size as u128 * 1000) / byte_rate as u128) as i64)
    } else {
        None
    };
    let has_meta = has_id3 || has_info;
    if !has_meta && duration_ms.is_none() && sample_rate_hz.is_none() {
        return None;
    }
    let id3 = id3_tags.unwrap_or_default();
    Some(FastTags {
        title: id3.title.or(info_title),
        artist: id3.artist.or(info_artist),
        album: id3.album.or(info_album),
        album_artist: id3.album_artist,
        title_sort: id3.title_sort,
        artist_sort: id3.artist_sort,
        album_sort: id3.album_sort,
        album_artist_sort: id3.album_artist_sort,
        duration_ms,
        track_number: id3.track_number.or(info_track),
        disc_number: id3.disc_number,
        sample_rate_hz,
        bits_per_sample,
        channels,
        genre: id3.genre.or(info_genre),
        year: id3.year.or(info_year),
        release_date: id3.release_date.or(info_release_date),
        replay_gain_track_db: id3.replay_gain_track_db,
        replay_gain_album_db: id3.replay_gain_album_db,
        replay_gain_track_peak: id3.replay_gain_track_peak,
        replay_gain_album_peak: id3.replay_gain_album_peak,
        has_metadata_block: has_meta,
        ..Default::default()
    })
}

pub fn read_aiff_seekable<R: Read + Seek>(reader: &mut R) -> Option<FastTags> {
    let file_len = reader.seek(SeekFrom::End(0)).ok()?;
    if file_len < 12 {
        return None;
    }
    reader.seek(SeekFrom::Start(0)).ok()?;
    let hdr: [u8; 12] = read_exact_arr(reader)?;
    if &hdr[0..4] != b"FORM" || (&hdr[8..12] != b"AIFF" && &hdr[8..12] != b"AIFC") {
        return None;
    }

    let mut duration_ms: Option<i64> = None;
    let mut sample_rate_hz: Option<i32> = None;
    let mut bits_per_sample: Option<i32> = None;
    let mut channels: Option<i32> = None;
    let mut name_title: Option<String> = None;
    let mut auth_artist: Option<String> = None;
    let mut has_basic = false;
    let mut id3_tags: Option<FastTags> = None;
    let mut has_id3 = false;

    let mut pos = 12u64;
    let mut chunks = 0usize;
    while pos + 8 <= file_len && chunks < 4096 {
        chunks += 1;
        reader.seek(SeekFrom::Start(pos)).ok()?;
        let ch: [u8; 8] = read_exact_arr(reader)?;
        let id = &ch[0..4];
        let size = u32::from_be_bytes([ch[4], ch[5], ch[6], ch[7]]) as u64;
        let payload_start = pos + 8;
        let Some(data_end) = payload_start.checked_add(size) else {
            break;
        };
        if data_end > file_len {
            break;
        }
        let next_pos = data_end.saturating_add(size & 1);

        match id {
            b"COMM" if (18..=4096).contains(&size) => {
                let comm = read_exact_vec(reader, size as usize)?;
                let ch_n = u16::from_be_bytes([comm[0], comm[1]]) as i32;
                let frames = u32::from_be_bytes([comm[2], comm[3], comm[4], comm[5]]) as u64;
                let bps = u16::from_be_bytes([comm[6], comm[7]]) as i32;
                let sr = parse_extended80(&comm[8..18]);
                if (1..=16).contains(&ch_n) {
                    channels = Some(ch_n);
                }
                if (1..=64).contains(&bps) {
                    bits_per_sample = Some(bps);
                }
                if sr > 0.0 && sr.is_finite() {
                    sample_rate_hz = Some(sr as i32);
                    if frames > 0 {
                        duration_ms = Some(((frames as f64 / sr) * 1000.0) as i64);
                    }
                }
            }
            b"NAME" if (1..=4096).contains(&size) => {
                let raw = read_exact_vec(reader, size as usize)?;
                let s = String::from_utf8_lossy(&raw);
                let clean = trim_nul_ws(&s);
                if !clean.is_empty() {
                    name_title = Some(clean.to_string());
                    has_basic = true;
                }
            }
            b"AUTH" if (1..=4096).contains(&size) => {
                let raw = read_exact_vec(reader, size as usize)?;
                let s = String::from_utf8_lossy(&raw);
                let clean = trim_nul_ws(&s);
                if !clean.is_empty() {
                    auth_artist = Some(clean.to_string());
                    has_basic = true;
                }
            }
            b"ID3 " | b"id3 " if (10..=MAX_METADATA_BYTES as u64).contains(&size) => {
                if let Some(t) = read_id3v2_from_seekable(reader, payload_start, size) {
                    id3_tags = Some(t);
                    has_id3 = true;
                }
            }
            _ => {}
        }
        pos = next_pos;
    }

    let has_meta = has_id3 || has_basic;
    if !has_meta && duration_ms.is_none() && sample_rate_hz.is_none() {
        return None;
    }
    let id3 = id3_tags.unwrap_or_default();
    Some(FastTags {
        title: id3.title.or(name_title),
        artist: id3.artist.or(auth_artist),
        album: id3.album,
        album_artist: id3.album_artist,
        title_sort: id3.title_sort,
        artist_sort: id3.artist_sort,
        album_sort: id3.album_sort,
        album_artist_sort: id3.album_artist_sort,
        duration_ms,
        track_number: id3.track_number,
        disc_number: id3.disc_number,
        sample_rate_hz,
        bits_per_sample,
        channels,
        genre: id3.genre,
        year: id3.year,
        release_date: id3.release_date,
        replay_gain_track_db: id3.replay_gain_track_db,
        replay_gain_album_db: id3.replay_gain_album_db,
        replay_gain_track_peak: id3.replay_gain_track_peak,
        replay_gain_album_peak: id3.replay_gain_album_peak,
        has_metadata_block: has_meta,
        ..Default::default()
    })
}

// ── Streaming WAV & AIFF Writers ─────────────────────────────────────────────

fn parse_unknown_info_subchunks(info_body: &[u8], out: &mut Vec<([u8; 4], Vec<u8>)>) {
    let mut pos = 0usize;
    while pos + 8 <= info_body.len() {
        let id: [u8; 4] = info_body[pos..pos + 4].try_into().unwrap();
        let sz = u32::from_le_bytes(info_body[pos + 4..pos + 8].try_into().unwrap()) as usize;
        pos += 8;
        if sz > info_body.len().saturating_sub(pos) {
            break;
        }
        let replaced = matches!(&id, b"INAM" | b"IART" | b"IPRD" | b"ITRK" | b"IGNR" | b"ICRD");
        if !replaced {
            out.push((id, info_body[pos..pos + sz].to_vec()));
        }
        pos += sz + (sz & 1);
    }
}

fn build_list_info_chunk(
    tags: &EditableTags,
    preserved: &[([u8; 4], Vec<u8>)],
) -> Option<Vec<u8>> {
    let mut body = Vec::new();
    for (id, raw) in preserved {
        body.extend_from_slice(id);
        body.extend_from_slice(&(raw.len() as u32).to_le_bytes());
        body.extend_from_slice(raw);
        if (raw.len() & 1) != 0 {
            body.push(0);
        }
    }
    let mut add_sub = |id: &[u8; 4], val: Option<&str>| {
        if let Some(v) = val.map(str::trim).filter(|s| !s.is_empty()) {
            let mut raw = v.as_bytes().to_vec();
            raw.push(0);
            body.extend_from_slice(id);
            body.extend_from_slice(&(raw.len() as u32).to_le_bytes());
            body.extend_from_slice(&raw);
            if (raw.len() & 1) != 0 {
                body.push(0);
            }
        }
    };
    add_sub(b"INAM", Some(&tags.title));
    add_sub(b"IART", Some(&tags.artist));
    add_sub(b"IPRD", Some(&tags.album));
    let tr = tags.track_number.map(|n| n.to_string());
    add_sub(b"ITRK", tr.as_deref());
    add_sub(b"IGNR", Some(&tags.genre));
    add_sub(b"ICRD", Some(&tags.year));
    if body.is_empty() {
        return None;
    }
    let mut chunk = Vec::with_capacity(12 + body.len());
    chunk.extend_from_slice(b"LIST");
    chunk.extend_from_slice(&((4 + body.len()) as u32).to_le_bytes());
    chunk.extend_from_slice(b"INFO");
    chunk.extend_from_slice(&body);
    Some(chunk)
}

pub fn rewrite_wav_streaming(input_path: &Path, output_path: &Path, tags: &EditableTags) -> bool {
    let Ok(in_file) = File::open(input_path) else {
        return false;
    };
    let Ok(meta) = in_file.metadata() else {
        return false;
    };
    let file_len = meta.len();
    if !(12..=MAX_RIFF_FILE_BYTES).contains(&file_len) {
        return false;
    }

    let mut input = BufReader::with_capacity(COPY_BUFFER_BYTES, in_file);
    let Some(hdr) = read_exact_arr::<_, 12>(&mut input) else {
        return false;
    };
    if &hdr[0..4] != b"RIFF" || &hdr[8..12] != b"WAVE" {
        return false;
    }
    let declared_size = u32::from_le_bytes(hdr[4..8].try_into().unwrap()) as u64;
    if declared_size < 4 {
        return false;
    }
    let declared_end = 8 + declared_size;
    if declared_end < file_len.saturating_sub(1) || declared_end > file_len + 1 {
        return false;
    }
    let limit = file_len.min(declared_end);

    let Ok(out_file) = File::create(output_path) else {
        return false;
    };
    let mut output = BufWriter::with_capacity(COPY_BUFFER_BYTES, out_file);
    if output.write_all(&hdr).is_err() {
        return false;
    }

    let mut existing_id3: Option<Vec<u8>> = None;
    let mut preserved_info: Vec<([u8; 4], Vec<u8>)> = Vec::new();
    let mut saw_data_chunk = false;
    let mut pos = 12u64;
    let mut chunks = 0usize;

    while pos + 8 <= limit && chunks < 4096 {
        chunks += 1;
        let Some(ch) = read_exact_arr::<_, 8>(&mut input) else {
            return false;
        };
        pos += 8;
        let id = decode_latin1(&ch[0..4]);
        let size = u32::from_le_bytes(ch[4..8].try_into().unwrap()) as u64;
        let pad = size & 1;
        if pos + size > file_len {
            return false;
        }
        if id == "id3 " || id == "ID3 " {
            if size > MAX_METADATA_BYTES as u64 {
                return false;
            }
            let Some(buf) = read_exact_vec(&mut input, size as usize) else {
                return false;
            };
            existing_id3 = Some(buf);
            if pad == 1 && pos + size < file_len && !skip_exact(&mut input, 1) {
                return false;
            }
        } else if id == "LIST" && (4..=MAX_METADATA_BYTES as u64).contains(&size) {
            let Some(list_type) = read_exact_arr::<_, 4>(&mut input) else {
                return false;
            };
            let remain = size - 4;
            if &list_type == b"INFO" {
                let Some(info_body) = read_exact_vec(&mut input, remain as usize) else {
                    return false;
                };
                parse_unknown_info_subchunks(&info_body, &mut preserved_info);
                if pad == 1 && pos + size < file_len && !skip_exact(&mut input, 1) {
                    return false;
                }
            } else {
                if output.write_all(&ch).is_err() || output.write_all(&list_type).is_err() {
                    return false;
                }
                if !copy_exact(&mut input, &mut output, remain) {
                    return false;
                }
                if pad == 1 {
                    if pos + size < file_len && !skip_exact(&mut input, 1) {
                        return false;
                    }
                    if output.write_all(&[0]).is_err() {
                        return false;
                    }
                }
            }
        } else {
            if id == "data" {
                saw_data_chunk = true;
            }
            if output.write_all(&ch).is_err() {
                return false;
            }
            if !copy_exact(&mut input, &mut output, size) {
                return false;
            }
            if pad == 1 {
                if pos + size < file_len && !skip_exact(&mut input, 1) {
                    return false;
                }
                if output.write_all(&[0]).is_err() {
                    return false;
                }
            }
        }
        pos += size + pad;
    }

    if !saw_data_chunk || pos < limit.saturating_sub(1) {
        return false;
    }

    if let Some(info_chunk) = build_list_info_chunk(tags, &preserved_info) {
        if output.write_all(&info_chunk).is_err() {
            return false;
        }
    }
    let Some(id3_bytes) = rewrite_id3_tag_block(existing_id3.as_deref(), tags) else {
        return false;
    };
    if output.write_all(b"id3 ").is_err()
        || output
            .write_all(&(id3_bytes.len() as u32).to_le_bytes())
            .is_err()
        || output.write_all(&id3_bytes).is_err()
    {
        return false;
    }
    if (id3_bytes.len() & 1) != 0 && output.write_all(&[0]).is_err() {
        return false;
    }
    if output.flush().is_err() {
        return false;
    }
    drop(output);

    let Ok(mut out_rw) = OpenOptions::new().read(true).write(true).open(output_path) else {
        return false;
    };
    let Ok(out_len) = out_rw.metadata().map(|m| m.len()) else {
        return false;
    };
    if !(12..=MAX_RIFF_FILE_BYTES).contains(&out_len) {
        return false;
    }
    out_rw.seek(SeekFrom::Start(4)).is_ok()
        && out_rw
            .write_all(&((out_len - 8) as u32).to_le_bytes())
            .is_ok()
}

pub fn rewrite_aiff_streaming(input_path: &Path, output_path: &Path, tags: &EditableTags) -> bool {
    let Ok(in_file) = File::open(input_path) else {
        return false;
    };
    let Ok(meta) = in_file.metadata() else {
        return false;
    };
    let file_len = meta.len();
    if !(12..=MAX_RIFF_FILE_BYTES).contains(&file_len) {
        return false;
    }

    let mut input = BufReader::with_capacity(COPY_BUFFER_BYTES, in_file);
    let Some(hdr) = read_exact_arr::<_, 12>(&mut input) else {
        return false;
    };
    if &hdr[0..4] != b"FORM" || (&hdr[8..12] != b"AIFF" && &hdr[8..12] != b"AIFC") {
        return false;
    }
    let declared_size = u32::from_be_bytes(hdr[4..8].try_into().unwrap()) as u64;
    if declared_size < 4 {
        return false;
    }
    let declared_end = 8 + declared_size;
    if declared_end < file_len.saturating_sub(1) || declared_end > file_len + 1 {
        return false;
    }
    let limit = file_len.min(declared_end);

    let Ok(out_file) = File::create(output_path) else {
        return false;
    };
    let mut output = BufWriter::with_capacity(COPY_BUFFER_BYTES, out_file);
    if output.write_all(&hdr).is_err() {
        return false;
    }

    let mut existing_id3: Option<Vec<u8>> = None;
    let mut saw_ssnd = false;
    let mut pos = 12u64;
    let mut chunks = 0usize;

    while pos + 8 <= limit && chunks < 4096 {
        chunks += 1;
        let Some(ch) = read_exact_arr::<_, 8>(&mut input) else {
            return false;
        };
        pos += 8;
        let id = &ch[0..4];
        let size = u32::from_be_bytes(ch[4..8].try_into().unwrap()) as u64;
        let pad = size & 1;
        if pos + size > file_len {
            return false;
        }
        match id {
            b"ID3 " | b"id3 " => {
                if size > MAX_METADATA_BYTES as u64 {
                    return false;
                }
                let Some(buf) = read_exact_vec(&mut input, size as usize) else {
                    return false;
                };
                existing_id3 = Some(buf);
                if pad == 1 && pos + size < file_len && !skip_exact(&mut input, 1) {
                    return false;
                }
            }
            b"NAME" | b"AUTH" => {
                if !skip_exact(&mut input, size) {
                    return false;
                }
                if pad == 1 && pos + size < file_len && !skip_exact(&mut input, 1) {
                    return false;
                }
            }
            _ => {
                if id == b"SSND" {
                    saw_ssnd = true;
                }
                if output.write_all(&ch).is_err() || !copy_exact(&mut input, &mut output, size) {
                    return false;
                }
                if pad == 1 {
                    if pos + size < file_len && !skip_exact(&mut input, 1) {
                        return false;
                    }
                    if output.write_all(&[0]).is_err() {
                        return false;
                    }
                }
            }
        }
        pos += size + pad;
    }

    if !saw_ssnd || pos < limit.saturating_sub(1) {
        return false;
    }

    for (id, val) in [(b"NAME", &tags.title), (b"AUTH", &tags.artist)] {
        let trimmed = val.trim();
        if !trimmed.is_empty() {
            let raw = trimmed.as_bytes();
            if output.write_all(id).is_err()
                || output.write_all(&(raw.len() as u32).to_be_bytes()).is_err()
                || output.write_all(raw).is_err()
            {
                return false;
            }
            if (raw.len() & 1) != 0 && output.write_all(&[0]).is_err() {
                return false;
            }
        }
    }

    let Some(id3_bytes) = rewrite_id3_tag_block(existing_id3.as_deref(), tags) else {
        return false;
    };
    if output.write_all(b"ID3 ").is_err()
        || output
            .write_all(&(id3_bytes.len() as u32).to_be_bytes())
            .is_err()
        || output.write_all(&id3_bytes).is_err()
    {
        return false;
    }
    if (id3_bytes.len() & 1) != 0 && output.write_all(&[0]).is_err() {
        return false;
    }
    if output.flush().is_err() {
        return false;
    }
    drop(output);

    let Ok(mut out_rw) = OpenOptions::new().read(true).write(true).open(output_path) else {
        return false;
    };
    let Ok(out_len) = out_rw.metadata().map(|m| m.len()) else {
        return false;
    };
    if !(12..=MAX_RIFF_FILE_BYTES).contains(&out_len) {
        return false;
    }
    out_rw.seek(SeekFrom::Start(4)).is_ok()
        && out_rw
            .write_all(&((out_len - 8) as u32).to_be_bytes())
            .is_ok()
}

