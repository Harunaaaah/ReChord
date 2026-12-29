use std::fs::{File, OpenOptions};
use std::io::{BufReader, BufWriter, Read, Seek, SeekFrom, Write};
use std::path::Path;

use crate::id3::{read_id3v2_from_seekable, rewrite_id3_tag_block};
use crate::util::{
    copy_exact, read_exact_arr, read_exact_vec, skip_exact, trim_nul_ws, COPY_BUFFER_BYTES,
    MAX_METADATA_BYTES,
};
use crate::{EditableTags, FastTags};

pub fn read_dsf_seekable<R: Read + Seek>(reader: &mut R) -> Option<FastTags> {
    let file_len = reader.seek(SeekFrom::End(0)).ok()?;
    if file_len < 80 {
        return None;
    }
    reader.seek(SeekFrom::Start(0)).ok()?;
    let dsd_hdr: [u8; 28] = read_exact_arr(reader)?;
    if &dsd_hdr[0..4] != b"DSD " {
        return None;
    }
    let metadata_offset = u64::from_le_bytes(dsd_hdr[20..28].try_into().unwrap());
    let fmt_chunk: [u8; 52] = read_exact_arr(reader)?;

    let mut duration_ms: Option<i64> = None;
    let mut sample_rate_hz: Option<i32> = None;
    let mut channels: Option<i32> = None;
    let mut bits_per_sample: Option<i32> = None;

    if &fmt_chunk[0..4] == b"fmt " {
        let ch = u32::from_le_bytes(fmt_chunk[24..28].try_into().unwrap()) as i32;
        let freq = u32::from_le_bytes(fmt_chunk[28..32].try_into().unwrap()) as i32;
        let bps = u32::from_le_bytes(fmt_chunk[32..36].try_into().unwrap()) as i32;
        let sample_count = u64::from_le_bytes(fmt_chunk[36..44].try_into().unwrap());
        if (1..=16).contains(&ch) {
            channels = Some(ch);
        }
        if freq > 0 {
            sample_rate_hz = Some(freq);
        }
        if (1..=64).contains(&bps) {
            bits_per_sample = Some(bps);
        }
        if freq > 0 && sample_count > 0 {
            duration_ms = Some(((sample_count as u128 * 1000) / freq as u128) as i64);
        }
    }

    let mut id3: Option<FastTags> = None;
    let mut has_id3 = false;
    if metadata_offset >= 80 && metadata_offset < file_len {
        let id3_len = file_len - metadata_offset;
        if (10..=MAX_METADATA_BYTES as u64).contains(&id3_len) {
            if let Some(t) = read_id3v2_from_seekable(reader, metadata_offset, id3_len) {
                id3 = Some(t);
                has_id3 = true;
            }
        }
    }

    if !has_id3 && duration_ms.is_none() && sample_rate_hz.is_none() {
        return None;
    }
    let mut out = id3.unwrap_or_default();
    out.duration_ms = duration_ms.or(out.duration_ms);
    out.sample_rate_hz = sample_rate_hz.or(out.sample_rate_hz);
    out.channels = channels.or(out.channels);
    out.bits_per_sample = bits_per_sample.or(out.bits_per_sample);
    out.has_metadata_block = has_id3;
    Some(out)
}

pub fn read_dsf_bytes(bytes: &[u8], file_size: i64) -> Option<FastTags> {
    if bytes.len() < 80 || &bytes[0..4] != b"DSD " {
        return None;
    }
    let metadata_offset = u64::from_le_bytes(bytes[20..28].try_into().unwrap());
    let fmt_chunk = &bytes[28..80];

    let mut duration_ms: Option<i64> = None;
    let mut sample_rate_hz: Option<i32> = None;
    let mut channels: Option<i32> = None;
    let mut bits_per_sample: Option<i32> = None;

    if &fmt_chunk[0..4] == b"fmt " {
        let ch = u32::from_le_bytes(fmt_chunk[24..28].try_into().unwrap()) as i32;
        let freq = u32::from_le_bytes(fmt_chunk[28..32].try_into().unwrap()) as i32;
        let bps = u32::from_le_bytes(fmt_chunk[32..36].try_into().unwrap()) as i32;
        let sample_count = u64::from_le_bytes(fmt_chunk[36..44].try_into().unwrap());
        if (1..=16).contains(&ch) {
            channels = Some(ch);
        }
        if freq > 0 {
            sample_rate_hz = Some(freq);
        }
        if (1..=64).contains(&bps) {
            bits_per_sample = Some(bps);
        }
        if freq > 0 && sample_count > 0 {
            duration_ms = Some(((sample_count as u128 * 1000) / freq as u128) as i64);
        }
    }

    let mut id3: Option<FastTags> = None;
    let mut has_id3 = false;
    let effective_len = if file_size > 0 {
        (file_size as u64).min(bytes.len() as u64)
    } else {
        bytes.len() as u64
    };
    if metadata_offset >= 80 && metadata_offset + 10 <= effective_len {
        let mut cursor = std::io::Cursor::new(bytes);
        if let Some(t) =
            read_id3v2_from_seekable(&mut cursor, metadata_offset, effective_len - metadata_offset)
        {
            id3 = Some(t);
            has_id3 = true;
        }
    }

    if !has_id3 && duration_ms.is_none() && sample_rate_hz.is_none() {
        return None;
    }
    let mut out = id3.unwrap_or_default();
    out.duration_ms = duration_ms.or(out.duration_ms);
    out.sample_rate_hz = sample_rate_hz.or(out.sample_rate_hz);
    out.channels = channels.or(out.channels);
    out.bits_per_sample = bits_per_sample.or(out.bits_per_sample);
    out.has_metadata_block = has_id3;
    Some(out)
}

pub fn read_dff_seekable<R: Read + Seek>(reader: &mut R) -> Option<FastTags> {
    let file_len = reader.seek(SeekFrom::End(0)).ok()?;
    if file_len < 16 {
        return None;
    }
    reader.seek(SeekFrom::Start(0)).ok()?;
    let hdr: [u8; 16] = read_exact_arr(reader)?;
    if &hdr[0..4] != b"FRM8" || &hdr[12..16] != b"DSD " {
        return None;
    }

    let mut sample_rate_hz: Option<i32> = None;
    let mut channels: Option<i32> = None;
    let mut dsd_data_bytes = 0u64;
    let mut diin_title: Option<String> = None;
    let mut diin_artist: Option<String> = None;
    let mut has_diin = false;
    let mut id3: Option<FastTags> = None;
    let mut has_id3 = false;

    let mut pos = 16u64;
    let mut chunks = 0usize;
    while pos + 12 <= file_len && chunks < 4096 {
        chunks += 1;
        reader.seek(SeekFrom::Start(pos)).ok()?;
        let ch: [u8; 12] = read_exact_arr(reader)?;
        let id = &ch[0..4];
        let raw_size = i64::from_be_bytes(ch[4..12].try_into().unwrap());
        let payload_start = pos + 12;
        if raw_size < 0 {
            break;
        }
        let size = raw_size as u64;
        if size > file_len - payload_start {
            break;
        }
        let step = size.checked_add(size & 1).unwrap_or(u64::MAX);
        let next_pos = if step > file_len - payload_start {
            file_len
        } else {
            payload_start + step
        };

        match id {
            b"PROP" if (4..=65_536).contains(&size) => {
                let buf = read_exact_vec(reader, size as usize)?;
                if buf.len() >= 4 && &buf[0..4] == b"SND " {
                    let mut p = 4usize;
                    let mut sub_chunks = 0usize;
                    while p + 12 <= buf.len() && sub_chunks < 256 {
                        sub_chunks += 1;
                        let sub_id = &buf[p..p + 4];
                        let raw_sub = i64::from_be_bytes(buf[p + 4..p + 12].try_into().unwrap());
                        p += 12;
                        if raw_sub < 0 || (raw_sub as u64) > (buf.len() - p) as u64 {
                            break;
                        }
                        let sub_sz = raw_sub as usize;
                        match sub_id {
                            b"FS  " if sub_sz >= 4 => {
                                let sr = u32::from_be_bytes(buf[p..p + 4].try_into().unwrap()) as i32;
                                if sr > 0 {
                                    sample_rate_hz = Some(sr);
                                }
                            }
                            b"CHNL" if sub_sz >= 2 => {
                                let ch_n = u16::from_be_bytes([buf[p], buf[p + 1]]) as i32;
                                if (1..=16).contains(&ch_n) {
                                    channels = Some(ch_n);
                                }
                            }
                            _ => {}
                        }
                        let Some(sub_step) = sub_sz.checked_add(sub_sz & 1) else {
                            break;
                        };
                        if sub_step > buf.len() - p {
                            break;
                        }
                        p += sub_step;
                    }
                }
            }
            b"DSD " => dsd_data_bytes = size,
            b"DIIN" if (12..=65_536).contains(&size) => {
                let buf = read_exact_vec(reader, size as usize)?;
                let mut p = 0usize;
                let mut sub_chunks = 0usize;
                while p + 12 <= buf.len() && sub_chunks < 256 {
                    sub_chunks += 1;
                    let sub_id = &buf[p..p + 4];
                    let raw_sub = i64::from_be_bytes(buf[p + 4..p + 12].try_into().unwrap());
                    p += 12;
                    if raw_sub < 0 || (raw_sub as u64) > (buf.len() - p) as u64 {
                        break;
                    }
                    let sub_sz = raw_sub as usize;
                    if (sub_id == b"DITI" || sub_id == b"DIAR") && sub_sz >= 4 {
                        let str_len =
                            u32::from_be_bytes(buf[p..p + 4].try_into().unwrap()) as usize;
                        if str_len >= 1 && str_len <= sub_sz - 4 {
                            let s = String::from_utf8_lossy(&buf[p + 4..p + 4 + str_len]);
                            let clean = trim_nul_ws(&s);
                            if !clean.is_empty() {
                                has_diin = true;
                                if sub_id == b"DITI" {
                                    diin_title = Some(clean.to_string());
                                } else {
                                    diin_artist = Some(clean.to_string());
                                }
                            }
                        }
                    }
                    let Some(sub_step) = sub_sz.checked_add(sub_sz & 1) else {
                        break;
                    };
                    if sub_step > buf.len() - p {
                        break;
                    }
                    p += sub_step;
                }
            }
            b"ID3 " | b"id3 " if (10..=MAX_METADATA_BYTES as u64).contains(&size) => {
                if let Some(t) = read_id3v2_from_seekable(reader, payload_start, size) {
                    id3 = Some(t);
                    has_id3 = true;
                }
            }
            _ => {}
        }
        pos = next_pos;
    }

    let duration_ms = match (dsd_data_bytes > 0, sample_rate_hz, channels) {
        (true, Some(sr), Some(ch)) if sr > 0 && ch > 0 => {
            Some((((dsd_data_bytes as u128 * 8) / ch as u128) * 1000 / sr as u128) as i64)
        }
        _ => None,
    };
    let has_meta = has_id3 || has_diin;
    if !has_meta && duration_ms.is_none() && sample_rate_hz.is_none() {
        return None;
    }
    let id3 = id3.unwrap_or_default();
    Some(FastTags {
        title: id3.title.or(diin_title),
        artist: id3.artist.or(diin_artist),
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
        bits_per_sample: Some(1),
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

// ── Streaming DSF & DFF Writers ──────────────────────────────────────────────

pub fn rewrite_dsf_streaming(input_path: &Path, output_path: &Path, tags: &EditableTags) -> bool {
    let Ok(mut in_file) = File::open(input_path) else {
        return false;
    };
    let Ok(file_len) = in_file.metadata().map(|m| m.len()) else {
        return false;
    };
    if file_len < 80 {
        return false;
    }

    let Some(dsd_header) = read_exact_arr::<_, 28>(&mut in_file) else {
        return false;
    };
    if &dsd_header[0..4] != b"DSD " {
        return false;
    }
    let chunk_size = u64::from_le_bytes(dsd_header[4..12].try_into().unwrap());
    if chunk_size != 28 {
        return false;
    }
    let meta_offset = u64::from_le_bytes(dsd_header[20..28].try_into().unwrap());
    let audio_end = if meta_offset >= 80 && meta_offset < file_len {
        meta_offset
    } else {
        file_len
    };
    let existing_id3 = if meta_offset >= 80 && meta_offset < file_len {
        let id3_len = file_len - meta_offset;
        if id3_len > MAX_METADATA_BYTES as u64 {
            return false;
        }
        if in_file.seek(SeekFrom::Start(meta_offset)).is_err() {
            return false;
        }
        let Some(buf) = read_exact_vec(&mut in_file, id3_len as usize) else {
            return false;
        };
        Some(buf)
    } else {
        None
    };

    let Some(new_id3) = rewrite_id3_tag_block(existing_id3.as_deref(), tags) else {
        return false;
    };
    let new_meta_offset = audio_end;
    let new_total_size = audio_end + new_id3.len() as u64;
    let mut patched = dsd_header;
    patched[12..20].copy_from_slice(&new_total_size.to_le_bytes());
    patched[20..28].copy_from_slice(&new_meta_offset.to_le_bytes());

    if in_file.seek(SeekFrom::Start(28)).is_err() {
        return false;
    }
    let mut input = BufReader::with_capacity(COPY_BUFFER_BYTES, in_file);
    let Ok(out_file) = File::create(output_path) else {
        return false;
    };
    let mut output = BufWriter::with_capacity(COPY_BUFFER_BYTES, out_file);
    output.write_all(&patched).is_ok()
        && copy_exact(&mut input, &mut output, audio_end - 28)
        && output.write_all(&new_id3).is_ok()
        && output.flush().is_ok()
}

pub fn rewrite_dff_streaming(input_path: &Path, output_path: &Path, tags: &EditableTags) -> bool {
    let Ok(in_file) = File::open(input_path) else {
        return false;
    };
    let Ok(file_len) = in_file.metadata().map(|m| m.len()) else {
        return false;
    };
    if file_len < 16 {
        return false;
    }

    let mut input = BufReader::with_capacity(COPY_BUFFER_BYTES, in_file);
    let Some(hdr) = read_exact_arr::<_, 16>(&mut input) else {
        return false;
    };
    if &hdr[0..4] != b"FRM8" || &hdr[12..16] != b"DSD " {
        return false;
    }
    let raw_form_size = i64::from_be_bytes(hdr[4..12].try_into().unwrap());
    if raw_form_size < 4 {
        return false;
    }
    let declared_form_size = raw_form_size as u64;
    let Some(declared_end) = 12u64.checked_add(declared_form_size) else {
        return false;
    };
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
    let mut saw_audio = false;
    let mut pos = 16u64;
    let mut chunks = 0usize;

    while pos + 12 <= limit && chunks < 4096 {
        chunks += 1;
        let Some(ch) = read_exact_arr::<_, 12>(&mut input) else {
            return false;
        };
        pos += 12;
        let id = &ch[0..4];
        let raw_sz = i64::from_be_bytes(ch[4..12].try_into().unwrap());
        if raw_sz < 0 {
            return false;
        }
        let size = raw_sz as u64;
        if size > file_len - pos {
            return false;
        }
        let pad = size & 1;

        if id == b"ID3 " || id == b"id3 " {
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
        } else {
            if id == b"DSD " || id == b"DST " {
                saw_audio = true;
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
        pos += size + pad;
    }

    if !saw_audio || pos < limit.saturating_sub(1) {
        return false;
    }

    let Some(new_id3) = rewrite_id3_tag_block(existing_id3.as_deref(), tags) else {
        return false;
    };
    if output.write_all(b"ID3 ").is_err()
        || output.write_all(&(new_id3.len() as u64).to_be_bytes()).is_err()
        || output.write_all(&new_id3).is_err()
    {
        return false;
    }
    if (new_id3.len() & 1) != 0 && output.write_all(&[0]).is_err() {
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
    if out_len < 16 {
        return false;
    }
    out_rw.seek(SeekFrom::Start(4)).is_ok()
        && out_rw.write_all(&(out_len - 12).to_be_bytes()).is_ok()
}

