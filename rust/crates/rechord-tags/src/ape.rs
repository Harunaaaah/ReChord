use std::collections::HashMap;
use std::fs::File;
use std::io::{BufReader, BufWriter, Read, Seek, SeekFrom, Write};
use std::path::Path;

use crate::util::{
    clean_id3_genre, copy_exact, decode_latin1, join_unique_tag_value, parse_number,
    parse_release_date, parse_replay_gain_db, parse_replay_gain_peak, parse_year, read_exact_arr,
    read_exact_vec, COPY_BUFFER_BYTES, MAX_METADATA_BYTES,
};
use crate::{EditableTags, FastTags};

const APE_PREAMBLE: &[u8; 8] = b"APETAGEX";
const APE_VERSION_2000: u32 = 2000;
const FLAG_HAS_HEADER: u32 = 1 << 31;
const FLAG_IS_HEADER: u32 = 1 << 29;

fn is_multi_value_key(key: &str) -> bool {
    matches!(key, "ARTIST" | "ALBUMARTIST" | "ALBUM ARTIST" | "GENRE")
}

pub fn read_ape_seekable<R: Read + Seek>(reader: &mut R) -> Option<FastTags> {
    let file_len = reader.seek(SeekFrom::End(0)).ok()?;
    if file_len < 32 {
        return None;
    }

    let mut tail_end = file_len;
    if tail_end >= 128 {
        reader.seek(SeekFrom::Start(tail_end - 128)).ok()?;
        let id3v1: [u8; 3] = read_exact_arr(reader)?;
        if &id3v1 == b"TAG" {
            tail_end -= 128;
        }
    }
    if tail_end < 32 {
        return None;
    }

    reader.seek(SeekFrom::Start(tail_end - 32)).ok()?;
    let footer: [u8; 32] = read_exact_arr(reader)?;
    if &footer[0..8] != APE_PREAMBLE {
        return None;
    }

    let version = u32::from_le_bytes(footer[8..12].try_into().unwrap());
    let tag_size = u32::from_le_bytes(footer[12..16].try_into().unwrap()) as u64;
    let item_count = u32::from_le_bytes(footer[16..20].try_into().unwrap()) as usize;
    if (version != 1000 && version != 2000)
        || tag_size < 32
        || tag_size > tail_end
        || tag_size > MAX_METADATA_BYTES as u64
    {
        return None;
    }

    let items_len = (tag_size - 32) as usize;
    let mut map: HashMap<String, String> = HashMap::new();
    if items_len > 0 {
        reader.seek(SeekFrom::Start(tail_end - tag_size)).ok()?;
        let buf = read_exact_vec(reader, items_len)?;
        let mut pos = 0usize;
        for _ in 0..item_count.min(4096) {
            if pos + 8 > buf.len() {
                break;
            }
            let val_len = u32::from_le_bytes(buf[pos..pos + 4].try_into().unwrap()) as usize;
            let flags = u32::from_le_bytes(buf[pos + 4..pos + 8].try_into().unwrap());
            pos += 8;
            let Some(key_rel) = buf[pos..].iter().position(|&b| b == 0) else {
                break;
            };
            let key = decode_latin1(&buf[pos..pos + key_rel]).to_ascii_uppercase();
            pos += key_rel + 1;
            if val_len > buf.len().saturating_sub(pos) {
                break;
            }
            let item_type = (flags >> 1) & 0x03;
            if item_type == 0 {
                let raw = String::from_utf8_lossy(&buf[pos..pos + val_len]);
                let multi = is_multi_value_key(&key);
                let text = if multi && raw.contains('\0') {
                    let mut joined: Option<String> = None;
                    for part in raw.split('\0') {
                        let clean = part.trim();
                        if !clean.is_empty() {
                            joined = Some(join_unique_tag_value(joined.as_deref(), clean));
                        }
                    }
                    joined.unwrap_or_default()
                } else {
                    raw.split('\0').next().unwrap_or("").trim().to_string()
                };
                if !text.is_empty() {
                    if let Some(prev) = map.get(&key) {
                        if multi {
                            let merged = join_unique_tag_value(Some(prev.as_str()), &text);
                            map.insert(key, merged);
                        }
                    } else {
                        map.insert(key, text);
                    }
                }
            }
            pos += val_len;
        }
    }

    let title = map.get("TITLE").cloned();
    let artist = map.get("ARTIST").cloned();
    let album = map.get("ALBUM").cloned();
    let album_artist = map
        .get("ALBUM ARTIST")
        .or_else(|| map.get("ALBUMARTIST"))
        .cloned();
    let title_sort = map.get("TITLESORT").cloned();
    let artist_sort = map.get("ARTISTSORT").cloned();
    let album_sort = map.get("ALBUMSORT").cloned();
    let album_artist_sort = map
        .get("ALBUMARTISTSORT")
        .or_else(|| map.get("ALBUM ARTIST SORT"))
        .cloned();
    let track_number = parse_number(map.get("TRACK").map(String::as_str));
    let disc_number = parse_number(map.get("DISC").map(String::as_str));
    let genre = clean_id3_genre(map.get("GENRE").map(String::as_str), true);
    let release_date = parse_release_date(
        map.get("DATE")
            .or_else(|| map.get("RELEASE DATE"))
            .or_else(|| map.get("ORIGINALDATE"))
            .or_else(|| map.get("RECORD DATE"))
            .or_else(|| map.get("YEAR"))
            .map(String::as_str),
    );
    let year = parse_year(
        release_date.as_deref().or_else(|| {
            map.get("YEAR")
                .or_else(|| map.get("DATE"))
                .or_else(|| map.get("ORIGINALDATE"))
                .or_else(|| map.get("RELEASE DATE"))
                .or_else(|| map.get("RECORD DATE"))
                .map(String::as_str)
        }),
    );
    let rg_track = parse_replay_gain_db(map.get("REPLAYGAIN_TRACK_GAIN").map(String::as_str));
    let rg_album = parse_replay_gain_db(map.get("REPLAYGAIN_ALBUM_GAIN").map(String::as_str));
    let rg_track_peak =
        parse_replay_gain_peak(map.get("REPLAYGAIN_TRACK_PEAK").map(String::as_str));
    let rg_album_peak =
        parse_replay_gain_peak(map.get("REPLAYGAIN_ALBUM_PEAK").map(String::as_str));

    let has_parsed_tag = title.is_some()
        || artist.is_some()
        || album.is_some()
        || album_artist.is_some()
        || title_sort.is_some()
        || artist_sort.is_some()
        || album_sort.is_some()
        || album_artist_sort.is_some()
        || track_number.is_some()
        || disc_number.is_some()
        || genre.is_some()
        || year.is_some()
        || rg_track.is_some()
        || rg_album.is_some()
        || rg_track_peak.is_some()
        || rg_album_peak.is_some();
    if !has_parsed_tag {
        return None;
    }

    Some(FastTags {
        title,
        artist,
        album,
        album_artist,
        title_sort,
        artist_sort,
        album_sort,
        album_artist_sort,
        track_number,
        disc_number,
        genre,
        year,
        release_date,
        replay_gain_track_db: rg_track,
        replay_gain_album_db: rg_album,
        replay_gain_track_peak: rg_track_peak,
        replay_gain_album_peak: rg_album_peak,
        has_metadata_block: true,
        ..Default::default()
    })
}

// ── Streaming APEv2 Writer ───────────────────────────────────────────────────

struct ApeItem {
    key: String,
    flags: u32,
    value: Vec<u8>,
}

fn is_replaced_key(key: &str) -> bool {
    matches!(
        key.to_ascii_uppercase().as_str(),
        "TITLE"
            | "ARTIST"
            | "ALBUM"
            | "ALBUM ARTIST"
            | "ALBUMARTIST"
            | "TRACK"
            | "DISC"
            | "GENRE"
            | "YEAR"
            | "DATE"
    )
}

fn parse_ape_items(buf: &[u8], item_count: usize, out: &mut Vec<ApeItem>) {
    let mut pos = 0usize;
    for _ in 0..item_count.min(4096) {
        if pos + 8 > buf.len() {
            break;
        }
        let val_len = u32::from_le_bytes(buf[pos..pos + 4].try_into().unwrap()) as usize;
        let flags = u32::from_le_bytes(buf[pos + 4..pos + 8].try_into().unwrap());
        pos += 8;
        let Some(key_rel) = buf[pos..].iter().position(|&b| b == 0) else {
            break;
        };
        let key = decode_latin1(&buf[pos..pos + key_rel]);
        pos += key_rel + 1;
        if val_len > buf.len().saturating_sub(pos) {
            break;
        }
        out.push(ApeItem {
            key,
            flags,
            value: buf[pos..pos + val_len].to_vec(),
        });
        pos += val_len;
    }
}

fn build_header_or_footer(tag_size: u32, item_count: u32, flags: u32) -> [u8; 32] {
    let mut b = [0u8; 32];
    b[0..8].copy_from_slice(APE_PREAMBLE);
    b[8..12].copy_from_slice(&APE_VERSION_2000.to_le_bytes());
    b[12..16].copy_from_slice(&tag_size.to_le_bytes());
    b[16..20].copy_from_slice(&item_count.to_le_bytes());
    b[20..24].copy_from_slice(&flags.to_le_bytes());
    b
}

fn encode_ape_v2(items: &[ApeItem]) -> Vec<u8> {
    let mut body = Vec::new();
    for item in items {
        body.extend_from_slice(&(item.value.len() as u32).to_le_bytes());
        body.extend_from_slice(&item.flags.to_le_bytes());
        body.extend_from_slice(item.key.as_bytes());
        body.push(0);
        body.extend_from_slice(&item.value);
    }
    let tag_size = (body.len() + 32) as u32;
    let count = items.len() as u32;
    let mut out = Vec::with_capacity(64 + body.len());
    out.extend_from_slice(&build_header_or_footer(
        tag_size,
        count,
        FLAG_HAS_HEADER | FLAG_IS_HEADER,
    ));
    out.extend_from_slice(&body);
    out.extend_from_slice(&build_header_or_footer(tag_size, count, FLAG_HAS_HEADER));
    out
}

pub fn rewrite_ape_streaming(input_path: &Path, output_path: &Path, tags: &EditableTags) -> bool {
    let Ok(mut in_file) = File::open(input_path) else {
        return false;
    };
    let Ok(file_len) = in_file.metadata().map(|m| m.len()) else {
        return false;
    };
    if file_len < 16 {
        return false;
    }

    let Some(magic) = read_exact_arr::<_, 4>(&mut in_file) else {
        return false;
    };
    if &magic != b"wvpk" && &magic != b"MAC " {
        return false;
    }

    let mut tail_end = file_len;
    if tail_end >= 128 {
        if in_file.seek(SeekFrom::Start(tail_end - 128)).is_err() {
            return false;
        }
        let Some(id3v1) = read_exact_arr::<_, 3>(&mut in_file) else {
            return false;
        };
        if &id3v1 == b"TAG" {
            tail_end -= 128;
        }
    }

    let mut existing_items: Vec<ApeItem> = Vec::new();
    let audio_end = if tail_end >= 32 {
        if in_file.seek(SeekFrom::Start(tail_end - 32)).is_err() {
            return false;
        }
        let Some(footer) = read_exact_arr::<_, 32>(&mut in_file) else {
            return false;
        };
        if &footer[0..8] == APE_PREAMBLE {
            let version = u32::from_le_bytes(footer[8..12].try_into().unwrap());
            let tag_size = u32::from_le_bytes(footer[12..16].try_into().unwrap()) as u64;
            let item_count = u32::from_le_bytes(footer[16..20].try_into().unwrap()) as usize;
            let flags = u32::from_le_bytes(footer[20..24].try_into().unwrap());
            let has_header = (flags & FLAG_HAS_HEADER) != 0;
            let total_bytes = tag_size + if has_header { 32 } else { 0 };
            if (version != 1000 && version != 2000)
                || tag_size < 32
                || total_bytes > tail_end
                || tag_size > MAX_METADATA_BYTES as u64
            {
                return false;
            }
            let items_len = (tag_size - 32) as usize;
            if items_len > 0 {
                if in_file.seek(SeekFrom::Start(tail_end - tag_size)).is_err() {
                    return false;
                }
                let Some(items_buf) = read_exact_vec(&mut in_file, items_len) else {
                    return false;
                };
                parse_ape_items(&items_buf, item_count, &mut existing_items);
            }
            tail_end - total_bytes
        } else {
            tail_end
        }
    } else {
        tail_end
    };

    let mut merged: Vec<ApeItem> = existing_items
        .into_iter()
        .filter(|item| !is_replaced_key(&item.key))
        .collect();
    let mut add_text = |key: &str, val: Option<&str>| {
        if let Some(trimmed) = val.map(str::trim).filter(|s| !s.is_empty()) {
            merged.push(ApeItem {
                key: key.to_string(),
                flags: 0,
                value: trimmed.as_bytes().to_vec(),
            });
        }
    };
    add_text("Title", Some(&tags.title));
    add_text("Artist", Some(&tags.artist));
    add_text("Album", Some(&tags.album));
    add_text("Album Artist", Some(&tags.album_artist));
    let tr = tags.track_number.map(|n| n.to_string());
    let dn = tags.disc_number.map(|n| n.to_string());
    add_text("Track", tr.as_deref());
    add_text("Disc", dn.as_deref());
    add_text("Genre", Some(&tags.genre));
    add_text("Year", Some(&tags.year));

    let encoded = encode_ape_v2(&merged);
    if in_file.seek(SeekFrom::Start(0)).is_err() {
        return false;
    }
    let mut input = BufReader::with_capacity(COPY_BUFFER_BYTES, in_file);
    let Ok(out_file) = File::create(output_path) else {
        return false;
    };
    let mut output = BufWriter::with_capacity(COPY_BUFFER_BYTES, out_file);
    copy_exact(&mut input, &mut output, audio_end)
        && output.write_all(&encoded).is_ok()
        && output.flush().is_ok()
}

