use std::collections::{HashMap, HashSet};
use std::fs::{File, OpenOptions};
use std::io::{BufReader, BufWriter, Cursor, Read, Seek, SeekFrom, Write};
use std::path::Path;

use crate::util::{
    copy_exact, parse_number, parse_release_date, parse_replay_gain_db, parse_replay_gain_peak,
    parse_year, read_exact_vec, skip_exact, trim_nul_ws, COPY_BUFFER_BYTES, MAX_HEADER_BYTES,
    MAX_METADATA_BYTES, WORD_LYRICS_FIELD,
};
use crate::{CoverArtSpec, EditableTags, ExtraTagPayload, FastTags};

const ID_EBML: u64 = 0x1A45_DFA3;
const ID_SEGMENT: u64 = 0x1853_8067;
const ID_INFO: u64 = 0x1549_A966;
const ID_TRACKS: u64 = 0x1654_AE6B;
const ID_CLUSTER: u64 = 0x1F43_B675;
const ID_TAGS: u64 = 0x1254_C367;
const ID_TAG: u64 = 0x7373;
const ID_TARGETS: u64 = 0x63C0;
const ID_SIMPLETAG: u64 = 0x67C8;
const ID_TAGNAME: u64 = 0x45A3;
const ID_TAGSTRING: u64 = 0x4487;
const ID_VOID: u64 = 0xEC;
const ID_ATTACHMENTS: u64 = 0x1941_A469;
const ID_ATTACHEDFILE: u64 = 0x61A7;
const ID_FILENAME: u64 = 0x466E;
const ID_FILEDESCRIPTION: u64 = 0x467E;
const ID_FILEMIMETYPE: u64 = 0x4660;

const BYTES_TAGS: &[u8] = &[0x12, 0x54, 0xC3, 0x67];
const BYTES_TAG: &[u8] = &[0x73, 0x73];
const BYTES_TARGETS: &[u8] = &[0x63, 0xC0];
const BYTES_SIMPLETAG: &[u8] = &[0x67, 0xC8];
const BYTES_TAGNAME: &[u8] = &[0x45, 0xA3];
const BYTES_TAGSTRING: &[u8] = &[0x44, 0x87];
const BYTES_ATTACHMENTS: &[u8] = &[0x19, 0x41, 0xA4, 0x69];
const BYTES_ATTACHEDFILE: &[u8] = &[0x61, 0xA7];
const BYTES_FILENAME: &[u8] = &[0x46, 0x6E];
const BYTES_FILEDESCRIPTION: &[u8] = &[0x46, 0x7E];
const BYTES_FILEMIMETYPE: &[u8] = &[0x46, 0x60];
const BYTES_FILEDATA: &[u8] = &[0x46, 0x5C];
const BYTES_FILEUID: &[u8] = &[0x46, 0xAE];

#[derive(Clone, Copy)]
struct Vint {
    value: u64,
    width: usize,
    is_unknown: bool,
}

#[derive(Clone, Copy)]
struct ElementSpan {
    offset: u64,
    total_size: u64,
    id: u64,
}

fn read_byte<R: Read>(r: &mut R) -> Option<u8> {
    let mut b = [0u8; 1];
    match r.read(&mut b) {
        Ok(1) => Some(b[0]),
        _ => None,
    }
}

fn read_seek_elem_id<R: Read + Seek>(r: &mut R, limit: u64) -> Option<Vint> {
    let pos = r.stream_position().ok()?;
    if pos >= limit {
        return None;
    }
    let first = read_byte(r)?;
    let mut w = 1usize;
    let mut mask = 0x80u8;
    while mask != 0 && (first & mask) == 0 {
        mask >>= 1;
        w += 1;
    }
    if mask == 0 || w > 4 || pos + w as u64 > limit {
        return None;
    }
    let mut v = first as u64;
    for _ in 1..w {
        v = (v << 8) | (read_byte(r)? as u64);
    }
    Some(Vint {
        value: v,
        width: w,
        is_unknown: false,
    })
}

fn read_seek_vint_size<R: Read + Seek>(r: &mut R, limit: u64) -> Option<Vint> {
    let pos = r.stream_position().ok()?;
    if pos >= limit {
        return None;
    }
    let first = read_byte(r)?;
    let mut w = 1usize;
    let mut mask = 0x80u8;
    while mask != 0 && (first & mask) == 0 {
        mask >>= 1;
        w += 1;
    }
    if mask == 0 || w > 8 || pos + w as u64 > limit {
        return None;
    }
    let mut v = (first & (mask - 1)) as u64;
    for _ in 1..w {
        v = (v << 8) | (read_byte(r)? as u64);
    }
    let max_val = (1u64 << (7 * w)) - 1;
    Some(Vint {
        value: v,
        width: w,
        is_unknown: v == max_val,
    })
}

fn read_mem_elem_id(buf: &[u8], off: usize) -> Option<(u64, usize)> {
    if off >= buf.len() {
        return None;
    }
    let first = buf[off];
    let mut w = 1usize;
    let mut mask = 0x80u8;
    while mask != 0 && (first & mask) == 0 {
        mask >>= 1;
        w += 1;
    }
    if mask == 0 || w > 4 || off + w > buf.len() {
        return None;
    }
    let mut v = first as u64;
    for i in 1..w {
        v = (v << 8) | (buf[off + i] as u64);
    }
    Some((v, off + w))
}

fn read_mem_vint_size(buf: &[u8], off: usize) -> Option<(Option<u64>, usize)> {
    if off >= buf.len() {
        return None;
    }
    let first = buf[off];
    let mut w = 1usize;
    let mut mask = 0x80u8;
    while mask != 0 && (first & mask) == 0 {
        mask >>= 1;
        w += 1;
    }
    if mask == 0 || w > 8 || off + w > buf.len() {
        return None;
    }
    let mut v = (first & (mask - 1)) as u64;
    for i in 1..w {
        v = (v << 8) | (buf[off + i] as u64);
    }
    let max_val = (1u64 << (7 * w)) - 1;
    Some(((v != max_val).then_some(v), off + w))
}

/// Safe 32/64-bit bounds check before casting `u64` EBML payload length to `usize`.
fn bounded_elem_end(payload_start: usize, sz: u64, limit: usize) -> Option<usize> {
    if payload_start > limit || sz > (limit - payload_start) as u64 {
        return None;
    }
    Some(payload_start + sz as usize)
}

fn read_ebml_uint(buf: &[u8]) -> u64 {
    let mut v = 0u64;
    for &b in buf.iter().take(8) {
        v = (v << 8) | (b as u64);
    }
    v
}

fn read_ebml_float(buf: &[u8]) -> Option<f64> {
    match buf.len() {
        4 => {
            let f = f32::from_bits(u32::from_be_bytes(buf.try_into().ok()?)) as f64;
            f.is_finite().then_some(f)
        }
        8 => {
            let f = f64::from_bits(u64::from_be_bytes(buf.try_into().ok()?));
            f.is_finite().then_some(f)
        }
        _ => None,
    }
}

#[derive(Default)]
struct MatroskaInfo {
    duration_ms: Option<i64>,
    title: Option<String>,
}

#[derive(Default)]
struct MatroskaTrackSpec {
    codec: Option<String>,
    is_lossless: Option<bool>,
    sample_rate_hz: Option<i32>,
    bits_per_sample: Option<i32>,
    channels: Option<i32>,
    has_video_track: Option<bool>,
}

fn parse_matroska_info(buf: &[u8]) -> MatroskaInfo {
    let mut timestamp_scale = 1_000_000u64;
    let mut duration_ticks: Option<f64> = None;
    let mut title: Option<String> = None;
    let mut pos = 0usize;
    while pos < buf.len() {
        let Some((id, p1)) = read_mem_elem_id(buf, pos) else {
            break;
        };
        let Some((Some(sz), p2)) = read_mem_vint_size(buf, p1) else {
            break;
        };
        let Some(end) = bounded_elem_end(p2, sz, buf.len()) else {
            break;
        };
        let slice = &buf[p2..end];
        let len = end - p2;
        match id {
            0x2A_D7B1 => {
                let ts = read_ebml_uint(slice);
                if ts > 0 {
                    timestamp_scale = ts;
                }
            }
            0x4489 => {
                if let Some(d) = read_ebml_float(slice).filter(|&v| v > 0.0) {
                    duration_ticks = Some(d);
                }
            }
            0x7BA9 if (1..=4096).contains(&len) => {
                let s = String::from_utf8_lossy(slice);
                let clean = trim_nul_ws(&s);
                if !clean.is_empty() {
                    title = Some(clean.to_string());
                }
            }
            _ => {}
        }
        pos = end;
    }
    let duration_ms = duration_ticks.and_then(|ticks| {
        let ms = ((ticks * timestamp_scale as f64) / 1_000_000.0) as i64;
        (ms > 0).then_some(ms)
    });
    MatroskaInfo { duration_ms, title }
}

fn parse_matroska_tracks(buf: &[u8]) -> MatroskaTrackSpec {
    let mut saw_video = false;
    let mut saw_audio = false;
    let mut best_codec: Option<String> = None;
    let mut best_lossless: Option<bool> = None;
    let mut best_sr: Option<i32> = None;
    let mut best_bps: Option<i32> = None;
    let mut best_ch: Option<i32> = None;

    let mut pos = 0usize;
    while pos < buf.len() {
        let Some((id, p1)) = read_mem_elem_id(buf, pos) else {
            break;
        };
        let Some((Some(sz), p2)) = read_mem_vint_size(buf, p1) else {
            break;
        };
        let Some(te) = bounded_elem_end(p2, sz, buf.len()) else {
            break;
        };
        if id == 0xAE {
            let mut track_type = 0u64;
            let mut codec_id: Option<String> = None;
            let mut codec_private: Option<&[u8]> = None;
            let mut sr: Option<i32> = None;
            let mut out_sr: Option<i32> = None;
            let mut ch: Option<i32> = None;
            let mut bps: Option<i32> = None;

            let mut tp = p2;
            while tp < te {
                let Some((tid, tp1)) = read_mem_elem_id(buf, tp) else {
                    break;
                };
                let Some((Some(tsz), tp2)) = read_mem_vint_size(buf, tp1) else {
                    break;
                };
                let Some(tend) = bounded_elem_end(tp2, tsz, te) else {
                    break;
                };
                let tslice = &buf[tp2..tend];
                let tlen = tend - tp2;
                match tid {
                    0x83 => track_type = read_ebml_uint(tslice),
                    0x86 => {
                        let s = String::from_utf8_lossy(tslice);
                        codec_id = Some(trim_nul_ws(&s).to_string());
                    }
                    0x63A2 if (1..=65_536).contains(&tlen) => codec_private = Some(tslice),
                    0xE1 => {
                        let mut ap = tp2;
                        let ae = tend;
                        while ap < ae {
                            let Some((aid, ap1)) = read_mem_elem_id(buf, ap) else {
                                break;
                            };
                            let Some((Some(asz), ap2)) = read_mem_vint_size(buf, ap1) else {
                                break;
                            };
                            let Some(aend) = bounded_elem_end(ap2, asz, ae) else {
                                break;
                            };
                            let aslice = &buf[ap2..aend];
                            match aid {
                                0xB5 => {
                                    if let Some(v) = read_ebml_float(aslice)
                                        .map(|f| f as i32)
                                        .filter(|r| (8_000..=768_000).contains(r))
                                    {
                                        sr = Some(v);
                                    }
                                }
                                0x78B5 => {
                                    if let Some(v) = read_ebml_float(aslice)
                                        .map(|f| f as i32)
                                        .filter(|r| (8_000..=768_000).contains(r))
                                    {
                                        out_sr = Some(v);
                                    }
                                }
                                0x9F => {
                                    let v = read_ebml_uint(aslice) as i32;
                                    if (1..=16).contains(&v) {
                                        ch = Some(v);
                                    }
                                }
                                0x6264 => {
                                    let v = read_ebml_uint(aslice) as i32;
                                    if (1..=64).contains(&v) {
                                        bps = Some(v);
                                    }
                                }
                                _ => {}
                            }
                            ap = aend;
                        }
                    }
                    _ => {}
                }
                tp = tend;
            }

            if track_type == 1 {
                saw_video = true;
            } else if track_type == 2 {
                saw_audio = true;
                if best_codec.is_none() {
                    let cid = codec_id.as_deref();
                    let mapped: Option<(&str, bool)> = match cid {
                        Some("A_FLAC") => Some(("FLAC", true)),
                        Some("A_ALAC") => Some(("ALAC", true)),
                        Some(s) if s.starts_with("A_PCM/") => Some(("PCM", true)),
                        Some("A_TRUEHD") => Some(("TRUEHD", true)),
                        Some("A_OPUS") => Some(("OPUS", false)),
                        Some("A_VORBIS") => Some(("VORBIS", false)),
                        Some(s) if s.starts_with("A_AAC") => Some(("AAC", false)),
                        Some("A_MPEG/L3") => Some(("MP3", false)),
                        Some("A_MPEG/L2") => Some(("MP2", false)),
                        Some("A_AC3") => Some(("AC3", false)),
                        Some("A_EAC3") => Some(("EAC3", false)),
                        Some(s) if s.starts_with("A_DTS") => Some(("DTS", false)),
                        _ => None,
                    };
                    if let Some((c, l)) = mapped {
                        best_codec = Some(c.to_string());
                        best_lossless = Some(l);
                    }
                    let mut resolved_sr = out_sr.or(sr);
                    let mut resolved_ch = ch;
                    let mut resolved_bps = bps;
                    if cid == Some("A_FLAC") {
                        if let Some(cp) =
                            codec_private.filter(|c| c.len() >= 42 && &c[0..4] == b"fLaC")
                        {
                            let si = 8;
                            let flac_sr = ((cp[si + 10] as i32) << 12)
                                | ((cp[si + 11] as i32) << 4)
                                | (((cp[si + 12] & 0xF0) as i32) >> 4);
                            let flac_ch = (((cp[si + 12] & 0x0E) as i32) >> 1) + 1;
                            let flac_bps = ((((cp[si + 12] & 0x01) as i32) << 4)
                                | (((cp[si + 13] & 0xF0) as i32) >> 4))
                                + 1;
                            if (8_000..=768_000).contains(&flac_sr) {
                                resolved_sr = Some(flac_sr);
                            }
                            if (1..=16).contains(&flac_ch) {
                                resolved_ch = Some(flac_ch);
                            }
                            if (1..=64).contains(&flac_bps) {
                                resolved_bps = Some(flac_bps);
                            }
                        }
                    } else if cid == Some("A_ALAC") {
                        if let Some(cp) = codec_private.filter(|c| c.len() >= 24) {
                            let off = if cp.len() >= 36 && &cp[4..8] == b"alac" {
                                12
                            } else {
                                0
                            };
                            if off + 24 <= cp.len() {
                                let alac_bps = cp[off + 5] as i32;
                                let alac_ch = cp[off + 9] as i32;
                                let alac_sr = u32::from_be_bytes(
                                    cp[off + 20..off + 24].try_into().unwrap(),
                                ) as i32;
                                if (8..=64).contains(&alac_bps) {
                                    resolved_bps = Some(alac_bps);
                                }
                                if (1..=16).contains(&alac_ch) {
                                    resolved_ch = Some(alac_ch);
                                }
                                if (8_000..=768_000).contains(&alac_sr) {
                                    resolved_sr = Some(alac_sr);
                                }
                            }
                        }
                    } else if cid == Some("A_OPUS") && resolved_sr.is_none() {
                        resolved_sr = Some(48_000);
                    }
                    best_sr = resolved_sr;
                    best_bps = resolved_bps;
                    best_ch = resolved_ch;
                }
            }
        }
        pos = te;
    }

    let has_video_track = if saw_video {
        Some(true)
    } else if saw_audio {
        Some(false)
    } else {
        None
    };

    MatroskaTrackSpec {
        codec: best_codec,
        is_lossless: best_lossless,
        sample_rate_hz: best_sr,
        bits_per_sample: best_bps,
        channels: best_ch,
        has_video_track,
    }
}

fn parse_matroska_tags_map(buf: &[u8], out: &mut HashMap<String, String>) {
    fn walk(buf: &[u8], start: usize, end: usize, depth: usize, out: &mut HashMap<String, String>) {
        if depth > 4 {
            return;
        }
        let mut p = start;
        while p < end {
            let Some((id, p1)) = read_mem_elem_id(buf, p) else {
                break;
            };
            let Some((Some(sz), p2)) = read_mem_vint_size(buf, p1) else {
                break;
            };
            let Some(child_end) = bounded_elem_end(p2, sz, end) else {
                break;
            };
            match id {
                ID_TAG => walk(buf, p2, child_end, depth + 1, out),
                ID_SIMPLETAG => {
                    let mut sp = p2;
                    let mut name: Option<String> = None;
                    let mut value: Option<String> = None;
                    while sp < child_end {
                        let Some((sid, sp1)) = read_mem_elem_id(buf, sp) else {
                            break;
                        };
                        let Some((Some(ssz), sp2)) = read_mem_vint_size(buf, sp1) else {
                            break;
                        };
                        let Some(se) = bounded_elem_end(sp2, ssz, child_end) else {
                            break;
                        };
                        match sid {
                            ID_TAGNAME => {
                                name = Some(
                                    String::from_utf8_lossy(&buf[sp2..se]).to_ascii_uppercase(),
                                );
                            }
                            ID_TAGSTRING => {
                                value =
                                    Some(String::from_utf8_lossy(&buf[sp2..se]).trim().to_string());
                            }
                            _ => {}
                        }
                        sp = se;
                    }
                    if let (Some(n), Some(v)) = (name, value) {
                        if !n.trim().is_empty() && !v.is_empty() {
                            out.insert(n, v);
                        }
                    }
                }
                _ => {}
            }
            p = child_end;
        }
    }
    walk(buf, 0, buf.len(), 0, out);
}

fn build_matroska_fast_tags(
    map: &HashMap<String, String>,
    has_tags_elem: bool,
    info: MatroskaInfo,
    track_spec: MatroskaTrackSpec,
) -> Option<FastTags> {
    if !has_tags_elem
        && info.duration_ms.is_none()
        && track_spec.sample_rate_hz.is_none()
        && track_spec.codec.is_none()
        && track_spec.has_video_track.is_none()
    {
        return None;
    }
    let m_title = map.get("TITLE").cloned().or(info.title);
    let m_artist = map.get("ARTIST").cloned();
    let m_album = map.get("ALBUM").cloned();
    let m_album_artist = map
        .get("ALBUM_ARTIST")
        .or_else(|| map.get("ALBUMARTIST"))
        .cloned();
    let m_title_sort = map
        .get("TITLESORT")
        .or_else(|| map.get("TITLE_SORT"))
        .or_else(|| map.get("SORT_WITH"))
        .cloned();
    let m_artist_sort = map
        .get("ARTISTSORT")
        .or_else(|| map.get("ARTIST_SORT"))
        .cloned();
    let m_album_sort = map
        .get("ALBUMSORT")
        .or_else(|| map.get("ALBUM_SORT"))
        .cloned();
    let m_album_artist_sort = map
        .get("ALBUMARTISTSORT")
        .or_else(|| map.get("ALBUM_ARTIST_SORT"))
        .or_else(|| map.get("ALBUM ARTIST SORT"))
        .cloned();
    let m_track = parse_number(
        map.get("PART_NUMBER")
            .or_else(|| map.get("TRACK"))
            .map(String::as_str),
    );
    let m_disc = parse_number(
        map.get("DISCNUMBER")
            .or_else(|| map.get("DISC"))
            .map(String::as_str),
    );
    let m_genre = map.get("GENRE").cloned();
    let date_raw = map
        .get("DATE_RELEASED")
        .or_else(|| map.get("DATE_RECORDED"))
        .or_else(|| map.get("ORIGINAL_DATE"))
        .or_else(|| map.get("RELEASE_DATE"))
        .or_else(|| map.get("DATE"))
        .or_else(|| map.get("YEAR"))
        .map(String::as_str);
    let m_release_date = parse_release_date(date_raw);
    let m_year = parse_year(m_release_date.as_deref().or(date_raw));
    let m_rg_track = parse_replay_gain_db(map.get("REPLAYGAIN_TRACK_GAIN").map(String::as_str));
    let m_rg_album = parse_replay_gain_db(map.get("REPLAYGAIN_ALBUM_GAIN").map(String::as_str));
    let m_rg_track_peak =
        parse_replay_gain_peak(map.get("REPLAYGAIN_TRACK_PEAK").map(String::as_str));
    let m_rg_album_peak =
        parse_replay_gain_peak(map.get("REPLAYGAIN_ALBUM_PEAK").map(String::as_str));

    let has_parsed_tag = has_tags_elem
        && (map.contains_key("TITLE")
            || m_artist.is_some()
            || m_album.is_some()
            || m_album_artist.is_some()
            || m_title_sort.is_some()
            || m_artist_sort.is_some()
            || m_album_sort.is_some()
            || m_album_artist_sort.is_some()
            || m_track.is_some()
            || m_disc.is_some()
            || m_genre.is_some()
            || m_year.is_some()
            || m_rg_track.is_some()
            || m_rg_album.is_some()
            || m_rg_track_peak.is_some()
            || m_rg_album_peak.is_some());

    Some(FastTags {
        title: m_title,
        artist: m_artist,
        album: m_album,
        album_artist: m_album_artist,
        title_sort: m_title_sort,
        artist_sort: m_artist_sort,
        album_sort: m_album_sort,
        album_artist_sort: m_album_artist_sort,
        duration_ms: info.duration_ms,
        track_number: m_track,
        disc_number: m_disc,
        sample_rate_hz: track_spec.sample_rate_hz,
        bits_per_sample: track_spec.bits_per_sample,
        channels: track_spec.channels,
        genre: m_genre,
        year: m_year,
        release_date: m_release_date,
        replay_gain_track_db: m_rg_track,
        replay_gain_album_db: m_rg_album,
        replay_gain_track_peak: m_rg_track_peak,
        replay_gain_album_peak: m_rg_album_peak,
        has_metadata_block: has_parsed_tag,
        codec: track_spec.codec,
        is_lossless: track_spec.is_lossless,
        has_video_track: track_spec.has_video_track,
        ..Default::default()
    })
}

pub fn read_matroska_seekable<R: Read + Seek>(reader: &mut R) -> Option<FastTags> {
    let file_len = reader.seek(SeekFrom::End(0)).ok()?;
    if file_len < 16 {
        return None;
    }
    reader.seek(SeekFrom::Start(0)).ok()?;
    if read_seek_elem_id(reader, file_len)?.value != ID_EBML {
        return None;
    }
    let ebml_sz = read_seek_vint_size(reader, file_len)?;
    if ebml_sz.is_unknown {
        return None;
    }
    let seg_pos = reader.stream_position().ok()?.checked_add(ebml_sz.value)?;
    if seg_pos + 5 > file_len {
        return None;
    }
    reader.seek(SeekFrom::Start(seg_pos)).ok()?;
    if read_seek_elem_id(reader, file_len)?.value != ID_SEGMENT {
        return None;
    }
    let seg_sz = read_seek_vint_size(reader, file_len)?;
    let seg_content_start = reader.stream_position().ok()?;
    let seg_end = if seg_sz.is_unknown {
        file_len
    } else {
        file_len.min(seg_content_start.saturating_add(seg_sz.value))
    };

    let mut map: HashMap<String, String> = HashMap::new();
    let mut has_tags_elem = false;
    let mut info = MatroskaInfo::default();
    let mut track_spec = MatroskaTrackSpec::default();
    let mut pos = seg_content_start;
    let mut elems = 0usize;

    while pos < seg_end && elems < 65_536 {
        elems += 1;
        reader.seek(SeekFrom::Start(pos)).ok()?;
        let Some(id) = read_seek_elem_id(reader, seg_end) else {
            break;
        };
        let Some(sz) = read_seek_vint_size(reader, seg_end) else {
            break;
        };
        if sz.is_unknown {
            break;
        }
        let content_start = reader.stream_position().ok()?;
        let Some(next) = content_start.checked_add(sz.value) else {
            break;
        };
        if next > seg_end {
            break;
        }
        match id.value {
            ID_INFO if (1..=262_144).contains(&sz.value) => {
                if let Some(buf) = read_exact_vec(reader, sz.value as usize) {
                    info = parse_matroska_info(&buf);
                }
            }
            ID_TRACKS if (1..=524_288).contains(&sz.value) => {
                if let Some(buf) = read_exact_vec(reader, sz.value as usize) {
                    track_spec = parse_matroska_tracks(&buf);
                }
            }
            ID_TAGS if sz.value <= MAX_METADATA_BYTES as u64 => {
                if let Some(buf) = read_exact_vec(reader, sz.value as usize) {
                    parse_matroska_tags_map(&buf, &mut map);
                    if !map.is_empty() {
                        has_tags_elem = true;
                    }
                }
            }
            _ => {}
        }
        pos = next;
    }

    build_matroska_fast_tags(&map, has_tags_elem, info, track_spec)
}

pub fn read_matroska_bytes(bytes: &[u8]) -> Option<FastTags> {
    let data = if bytes.len() > MAX_HEADER_BYTES {
        &bytes[..MAX_HEADER_BYTES]
    } else {
        bytes
    };
    if data.len() < 16 {
        return None;
    }
    let (ebml_id, p1) = read_mem_elem_id(data, 0)?;
    if ebml_id != ID_EBML {
        return None;
    }
    let (Some(ebml_sz), p2) = read_mem_vint_size(data, p1)? else {
        return None;
    };
    let seg_start = bounded_elem_end(p2, ebml_sz, data.len())?;
    if seg_start + 5 > data.len() {
        return None;
    }
    let (seg_id, sp1) = read_mem_elem_id(data, seg_start)?;
    if seg_id != ID_SEGMENT {
        return None;
    }
    let (seg_sz, sp2) = read_mem_vint_size(data, sp1)?;
    let seg_end = match seg_sz {
        None => data.len(),
        Some(s) => {
            if s > (data.len() - sp2) as u64 {
                data.len()
            } else {
                sp2 + s as usize
            }
        }
    };

    let mut map: HashMap<String, String> = HashMap::new();
    let mut has_tags_elem = false;
    let mut info = MatroskaInfo::default();
    let mut track_spec = MatroskaTrackSpec::default();
    let mut pos = sp2;
    let mut elems = 0usize;

    while pos < seg_end && elems < 4096 {
        elems += 1;
        let Some((id, ep1)) = read_mem_elem_id(data, pos) else {
            break;
        };
        let Some((Some(sz), ep2)) = read_mem_vint_size(data, ep1) else {
            break;
        };
        if ep2 >= seg_end {
            break;
        }
        let complete = sz <= (seg_end - ep2) as u64;
        let payload_end = if complete { ep2 + sz as usize } else { seg_end };
        match id {
            ID_INFO if complete && (1..=262_144).contains(&sz) => {
                info = parse_matroska_info(&data[ep2..payload_end]);
            }
            ID_TRACKS if complete && (1..=524_288).contains(&sz) => {
                track_spec = parse_matroska_tracks(&data[ep2..payload_end]);
            }
            ID_TAGS if complete && sz <= MAX_METADATA_BYTES as u64 => {
                parse_matroska_tags_map(&data[ep2..payload_end], &mut map);
                if !map.is_empty() {
                    has_tags_elem = true;
                }
            }
            ID_CLUSTER => break,
            _ => {}
        }
        if !complete {
            break;
        }
        pos = payload_end;
    }

    build_matroska_fast_tags(&map, has_tags_elem, info, track_spec)
}

// ── Streaming Matroska / WebM Writer ─────────────────────────────────────────

fn write_vint(buf: &mut [u8], value: u64, width: usize) {
    let mut v = value;
    for i in (0..width).rev() {
        buf[i] = (v & 0xFF) as u8;
        v >>= 8;
    }
    buf[0] |= 0x80 >> (width - 1);
}

fn encode_vint(value: u64) -> Vec<u8> {
    let mut w = 1usize;
    while w < 8 && value > (1u64 << (7 * w)) - 2 {
        w += 1;
    }
    let mut out = vec![0u8; w];
    write_vint(&mut out, value, w);
    out
}

fn ebml_elem(id: &[u8], payload: &[u8]) -> Vec<u8> {
    let vint = encode_vint(payload.len() as u64);
    let mut out = Vec::with_capacity(id.len() + vint.len() + payload.len());
    out.extend_from_slice(id);
    out.extend_from_slice(&vint);
    out.extend_from_slice(payload);
    out
}

fn simple_tag_elem(name: &str, value: &str) -> Vec<u8> {
    let n = ebml_elem(BYTES_TAGNAME, name.as_bytes());
    let v = ebml_elem(BYTES_TAGSTRING, value.as_bytes());
    let mut payload = Vec::with_capacity(n.len() + v.len());
    payload.extend_from_slice(&n);
    payload.extend_from_slice(&v);
    ebml_elem(BYTES_SIMPLETAG, &payload)
}

fn is_cover_attached_file(buf: &[u8]) -> bool {
    let mut pos = 0usize;
    let mut is_image_mime = false;
    let mut name_lower = String::new();
    let mut desc_lower = String::new();
    while pos < buf.len() {
        let Some((id, p1)) = read_mem_elem_id(buf, pos) else {
            break;
        };
        let Some((Some(sz), p2)) = read_mem_vint_size(buf, p1) else {
            break;
        };
        let Some(end) = bounded_elem_end(p2, sz, buf.len()) else {
            break;
        };
        match id {
            ID_FILENAME => name_lower = String::from_utf8_lossy(&buf[p2..end]).to_ascii_lowercase(),
            ID_FILEDESCRIPTION => {
                desc_lower = String::from_utf8_lossy(&buf[p2..end]).to_ascii_lowercase();
            }
            ID_FILEMIMETYPE => {
                let mime = String::from_utf8_lossy(&buf[p2..end]).to_ascii_lowercase();
                if mime.starts_with("image/") {
                    is_image_mime = true;
                }
            }
            _ => {}
        }
        pos = end;
    }
    name_lower.contains("cover")
        || name_lower.contains("folder")
        || desc_lower.contains("cover")
        || (is_image_mime && name_lower.starts_with("cover"))
}

/// Parses an `Attachments` payload and keeps all non-cover `AttachedFile` raw elements verbatim.
fn parse_non_cover_attachments(buf: &[u8], out: &mut Vec<Vec<u8>>) {
    let mut pos = 0usize;
    while pos < buf.len() {
        let elem_start = pos;
        let Some((id, p1)) = read_mem_elem_id(buf, pos) else {
            break;
        };
        let Some((Some(sz), p2)) = read_mem_vint_size(buf, p1) else {
            break;
        };
        let Some(end) = bounded_elem_end(p2, sz, buf.len()) else {
            break;
        };
        if id == ID_ATTACHEDFILE && !is_cover_attached_file(&buf[p2..end]) {
            out.push(buf[elem_start..end].to_vec());
        }
        pos = end;
    }
}

fn build_cover_attached_file(cover: &CoverArtSpec) -> Vec<u8> {
    let fname = if cover.is_png { "cover.png" } else { "cover.jpg" };
    let mime = if cover.mime_type.is_empty() {
        "image/jpeg"
    } else {
        cover.mime_type.as_str()
    };
    let name_elem = ebml_elem(BYTES_FILENAME, fname.as_bytes());
    let desc_elem = ebml_elem(BYTES_FILEDESCRIPTION, b"Cover (front)");
    let mime_elem = ebml_elem(BYTES_FILEMIMETYPE, mime.as_bytes());
    let uid_elem = ebml_elem(BYTES_FILEUID, &[0, 0, 0, 0, 0, 0, 0, 1]);
    let data_elem = ebml_elem(BYTES_FILEDATA, &cover.bytes);
    let mut attached_payload = Vec::with_capacity(
        name_elem.len() + desc_elem.len() + mime_elem.len() + uid_elem.len() + data_elem.len(),
    );
    attached_payload.extend_from_slice(&name_elem);
    attached_payload.extend_from_slice(&desc_elem);
    attached_payload.extend_from_slice(&mime_elem);
    attached_payload.extend_from_slice(&uid_elem);
    attached_payload.extend_from_slice(&data_elem);
    ebml_elem(BYTES_ATTACHEDFILE, &attached_payload)
}

fn build_attachments_element(
    preserved_non_cover: &[Vec<u8>],
    cover: Option<&CoverArtSpec>,
) -> Option<Vec<u8>> {
    let mut payload = Vec::new();
    for raw in preserved_non_cover {
        payload.extend_from_slice(raw);
    }
    if let Some(c) = cover.filter(|c| !c.bytes.is_empty()) {
        payload.extend_from_slice(&build_cover_attached_file(c));
    }
    (!payload.is_empty()).then(|| ebml_elem(BYTES_ATTACHMENTS, &payload))
}

#[derive(Default)]
struct ParsedExistingTags {
    /// Non-default `Tag` elements (e.g., album-level TargetTypeValue=50) preserved verbatim.
    preserved_raw_tags: Vec<Vec<u8>>,
    /// Raw `SimpleTag` elements inside default-target `Tag` elements, paired with their uppercase `TagName`.
    default_simple_tags: Vec<(String, Vec<u8>)>,
}

/// Parses a `Tags` element payload while preserving non-default `Targets` (like album-level 50)
/// and preserving `SimpleTag` language/binary/nested attributes verbatim for untouched keys.
fn parse_tags_preserving(buf: &[u8], out: &mut ParsedExistingTags) {
    let mut pos = 0usize;
    while pos < buf.len() {
        let tag_elem_start = pos;
        let Some((id, p1)) = read_mem_elem_id(buf, pos) else {
            break;
        };
        let Some((Some(sz), p2)) = read_mem_vint_size(buf, p1) else {
            break;
        };
        let Some(end) = bounded_elem_end(p2, sz, buf.len()) else {
            break;
        };
        if id == ID_TAG {
            let mut is_non_default_target = false;
            let mut simple_entries: Vec<(String, Vec<u8>)> = Vec::new();
            let mut tp = p2;
            while tp < end {
                let child_start = tp;
                let Some((tid, tp1)) = read_mem_elem_id(buf, tp) else {
                    break;
                };
                let Some((Some(tsz), tp2)) = read_mem_vint_size(buf, tp1) else {
                    break;
                };
                let Some(tend) = bounded_elem_end(tp2, tsz, end) else {
                    break;
                };
                match tid {
                    ID_TARGETS => {
                        if tend > tp2 {
                            is_non_default_target = true;
                        }
                    }
                    ID_SIMPLETAG => {
                        let mut sp = tp2;
                        let mut name: Option<String> = None;
                        while sp < tend {
                            let Some((sid, sp1)) = read_mem_elem_id(buf, sp) else {
                                break;
                            };
                            let Some((Some(ssz), sp2)) = read_mem_vint_size(buf, sp1) else {
                                break;
                            };
                            let Some(se) = bounded_elem_end(sp2, ssz, tend) else {
                                break;
                            };
                            if sid == ID_TAGNAME {
                                name = Some(
                                    String::from_utf8_lossy(&buf[sp2..se]).to_ascii_uppercase(),
                                );
                            }
                            sp = se;
                        }
                        if let Some(n) = name.filter(|s| !s.trim().is_empty()) {
                            simple_entries.push((n, buf[child_start..tend].to_vec()));
                        }
                    }
                    _ => {}
                }
                tp = tend;
            }
            if is_non_default_target {
                out.preserved_raw_tags
                    .push(buf[tag_elem_start..end].to_vec());
            } else {
                out.default_simple_tags.extend(simple_entries);
            }
        }
        pos = end;
    }
}

fn build_tags_element(
    existing: &ParsedExistingTags,
    tags: Option<&EditableTags>,
    extras: &ExtraTagPayload,
) -> Option<Vec<u8>> {
    let mut dropped: HashSet<String> = HashSet::new();
    if let Some(t) = tags {
        if !extras.preserve_blank_tags {
            for k in [
                "TITLE",
                "ARTIST",
                "ALBUM",
                "ALBUM_ARTIST",
                "ALBUMARTIST",
                "PART_NUMBER",
                "TRACK",
                "DISCNUMBER",
                "DISC",
                "GENRE",
                "DATE_RELEASED",
                "DATE",
                "YEAR",
            ] {
                dropped.insert(k.to_string());
            }
        } else {
            if !t.title.trim().is_empty() {
                dropped.insert("TITLE".to_string());
            }
            if !t.artist.trim().is_empty() {
                dropped.insert("ARTIST".to_string());
            }
            if !t.album.trim().is_empty() {
                dropped.insert("ALBUM".to_string());
            }
            if !t.album_artist.trim().is_empty() {
                dropped.insert("ALBUM_ARTIST".to_string());
                dropped.insert("ALBUMARTIST".to_string());
            }
            if t.track_number.is_some() {
                dropped.insert("PART_NUMBER".to_string());
                dropped.insert("TRACK".to_string());
            }
            if t.disc_number.is_some() {
                dropped.insert("DISCNUMBER".to_string());
                dropped.insert("DISC".to_string());
            }
            if !t.genre.trim().is_empty() {
                dropped.insert("GENRE".to_string());
            }
            if !t.year.trim().is_empty() {
                dropped.insert("DATE_RELEASED".to_string());
                dropped.insert("DATE".to_string());
                dropped.insert("YEAR".to_string());
            }
        }
    }
    if extras
        .plain_lyrics
        .as_deref()
        .is_some_and(|s| !s.trim().is_empty())
    {
        dropped.insert("LYRICS".to_string());
    }
    if extras
        .word_lyrics
        .as_deref()
        .is_some_and(|s| !s.trim().is_empty())
    {
        dropped.insert(WORD_LYRICS_FIELD.to_ascii_uppercase());
    }

    let mut simple_elems: Vec<Vec<u8>> = Vec::new();
    for (upper_name, raw_simple) in &existing.default_simple_tags {
        if !dropped.contains(upper_name) {
            simple_elems.push(raw_simple.clone());
        }
    }
    let mut add = |name: &str, val: Option<&str>| {
        if let Some(v) = val.map(str::trim).filter(|s| !s.is_empty()) {
            simple_elems.push(simple_tag_elem(name, v));
        }
    };
    if let Some(t) = tags {
        add("TITLE", Some(&t.title));
        add("ARTIST", Some(&t.artist));
        add("ALBUM", Some(&t.album));
        add("ALBUM_ARTIST", Some(&t.album_artist));
        let tr = t.track_number.map(|n| n.to_string());
        let dn = t.disc_number.map(|n| n.to_string());
        add("PART_NUMBER", tr.as_deref());
        add("DISCNUMBER", dn.as_deref());
        add("GENRE", Some(&t.genre));
        add("DATE_RELEASED", Some(&t.year));
    }
    if let Some(plain) = extras.plain_lyrics.as_deref().filter(|s| !s.trim().is_empty()) {
        simple_elems.push(simple_tag_elem("LYRICS", plain));
    }
    if let Some(word) = extras.word_lyrics.as_deref().filter(|s| !s.trim().is_empty()) {
        simple_elems.push(simple_tag_elem(WORD_LYRICS_FIELD, word));
    }

    if simple_elems.is_empty() && existing.preserved_raw_tags.is_empty() {
        return None;
    }

    let mut tags_payload = Vec::new();
    for raw_tag in &existing.preserved_raw_tags {
        tags_payload.extend_from_slice(raw_tag);
    }
    if !simple_elems.is_empty() {
        let mut default_tag_payload = ebml_elem(BYTES_TARGETS, &[]);
        for s in simple_elems {
            default_tag_payload.extend_from_slice(&s);
        }
        tags_payload.extend_from_slice(&ebml_elem(BYTES_TAG, &default_tag_payload));
    }
    Some(ebml_elem(BYTES_TAGS, &tags_payload))
}

fn build_exact_void_element(total_bytes: u64) -> Option<Vec<u8>> {
    if total_bytes < 2 || total_bytes > MAX_METADATA_BYTES as u64 {
        return None;
    }
    for w in 1..=8usize {
        let header_len = 1 + w as u64;
        if total_bytes < header_len {
            return None;
        }
        let payload_len = total_bytes - header_len;
        let max_for_w = (1u64 << (7 * w)) - 2;
        if payload_len <= max_for_w {
            let mut out = vec![0u8; total_bytes as usize];
            out[0] = 0xEC;
            write_vint(&mut out[1..1 + w], payload_len, w);
            return Some(out);
        }
    }
    None
}

struct StrictRewritePlan {
    segment_size_offset: u64,
    segment_size: Vint,
    copy_end: u64,
    inline_voids: Vec<ElementSpan>,
    new_tags_elem: Option<Vec<u8>>,
    new_attach_elem: Option<Vec<u8>>,
    new_segment_size: u64,
}

fn plan_strict_matroska_rewrite<R: Read + Seek>(
    reader: &mut R,
    file_len: u64,
    tags: Option<&EditableTags>,
    extras: &ExtraTagPayload,
) -> Option<StrictRewritePlan> {
    if file_len < 16 {
        return None;
    }
    reader.seek(SeekFrom::Start(0)).ok()?;
    let ebml_id = read_seek_elem_id(reader, file_len)?;
    if ebml_id.value != ID_EBML {
        return None;
    }
    let ebml_sz = read_seek_vint_size(reader, file_len)?;
    if ebml_sz.is_unknown {
        return None;
    }
    let seg_start = reader.stream_position().ok()?.checked_add(ebml_sz.value)?;
    if seg_start + 5 > file_len {
        return None;
    }
    reader.seek(SeekFrom::Start(seg_start)).ok()?;
    let seg_id = read_seek_elem_id(reader, file_len)?;
    if seg_id.value != ID_SEGMENT {
        return None;
    }
    let segment_size_offset = reader.stream_position().ok()?;
    let segment_size = read_seek_vint_size(reader, file_len)?;
    let segment_content_start = reader.stream_position().ok()?;

    let seg_end = if segment_size.is_unknown {
        file_len
    } else {
        let end = segment_content_start.checked_add(segment_size.value)?;
        if end != file_len {
            return None;
        }
        end
    };

    let replace_attachments = extras.replace_cover
        || extras.cover_art.as_ref().is_some_and(|c| !c.bytes.is_empty());

    let mut existing_tags = ParsedExistingTags::default();
    let mut preserved_non_cover_attachments: Vec<Vec<u8>> = Vec::new();
    let mut spans: Vec<ElementSpan> = Vec::new();
    let mut pos = segment_content_start;
    let mut count = 0usize;

    while pos < seg_end && count < 65_536 {
        count += 1;
        reader.seek(SeekFrom::Start(pos)).ok()?;
        let id = read_seek_elem_id(reader, seg_end)?;
        let sz = read_seek_vint_size(reader, seg_end)?;
        if sz.is_unknown {
            // Unknown-size Cluster runs to EOF; fail closed for reader/writer symmetry.
            return None;
        }
        let content_pos = reader.stream_position().ok()?;
        let elem_end = content_pos.checked_add(sz.value)?;
        if elem_end > seg_end {
            return None;
        }
        spans.push(ElementSpan {
            offset: pos,
            total_size: elem_end - pos,
            id: id.value,
        });
        if id.value == ID_TAGS && sz.value <= MAX_METADATA_BYTES as u64 {
            let buf = read_exact_vec(reader, sz.value as usize)?;
            parse_tags_preserving(&buf, &mut existing_tags);
        } else if replace_attachments
            && id.value == ID_ATTACHMENTS
            && sz.value <= MAX_METADATA_BYTES as u64
        {
            let buf = read_exact_vec(reader, sz.value as usize)?;
            parse_non_cover_attachments(&buf, &mut preserved_non_cover_attachments);
        }
        pos = elem_end;
    }
    if pos != seg_end {
        return None;
    }

    let is_strip = |id: u64| {
        id == ID_TAGS || id == ID_VOID || (replace_attachments && id == ID_ATTACHMENTS)
    };
    let is_void = |id: u64| id == ID_TAGS || (replace_attachments && id == ID_ATTACHMENTS);

    let mut strip_count = 0usize;
    for span in spans.iter().rev() {
        if is_strip(span.id) {
            strip_count += 1;
        } else {
            break;
        }
    }
    let kept_spans = &spans[..spans.len() - strip_count];
    let copy_end = kept_spans
        .last()
        .map(|s| s.offset + s.total_size)
        .unwrap_or(segment_content_start);
    let inline_voids: Vec<ElementSpan> = kept_spans
        .iter()
        .copied()
        .filter(|s| is_void(s.id))
        .collect();

    let new_tags_elem = build_tags_element(&existing_tags, tags, extras);
    let new_attach_elem = if replace_attachments {
        build_attachments_element(&preserved_non_cover_attachments, extras.cover_art.as_ref())
    } else {
        None
    };
    let appended_bytes = new_tags_elem.as_ref().map(|b| b.len() as u64).unwrap_or(0)
        + new_attach_elem.as_ref().map(|b| b.len() as u64).unwrap_or(0);
    let new_segment_size = (copy_end - segment_content_start) + appended_bytes;
    if !segment_size.is_unknown {
        let max_for_width = (1u64 << (7 * segment_size.width)) - 2;
        if new_segment_size > max_for_width {
            return None;
        }
    }

    Some(StrictRewritePlan {
        segment_size_offset,
        segment_size,
        copy_end,
        inline_voids,
        new_tags_elem,
        new_attach_elem,
        new_segment_size,
    })
}

pub fn rewrite_matroska_streaming(
    input_path: &Path,
    output_path: &Path,
    tags: Option<&EditableTags>,
    extras: &ExtraTagPayload,
) -> bool {
    let Ok(mut in_file) = File::open(input_path) else {
        return false;
    };
    let Ok(file_len) = in_file.metadata().map(|m| m.len()) else {
        return false;
    };
    let Some(plan) = plan_strict_matroska_rewrite(&mut in_file, file_len, tags, extras) else {
        return false;
    };

    if in_file.seek(SeekFrom::Start(0)).is_err() {
        return false;
    }
    let mut input = BufReader::with_capacity(COPY_BUFFER_BYTES, in_file);
    let Ok(out_file) = File::create(output_path) else {
        return false;
    };
    let mut output = BufWriter::with_capacity(COPY_BUFFER_BYTES, out_file);

    let mut cursor = 0u64;
    for span in plan.inline_voids {
        let gap = span.offset - cursor;
        if gap > 0 && !copy_exact(&mut input, &mut output, gap) {
            return false;
        }
        if !skip_exact(&mut input, span.total_size) {
            return false;
        }
        let Some(void_bytes) = build_exact_void_element(span.total_size) else {
            return false;
        };
        if output.write_all(&void_bytes).is_err() {
            return false;
        }
        cursor = span.offset + span.total_size;
    }
    let remain = plan.copy_end - cursor;
    if remain > 0 && !copy_exact(&mut input, &mut output, remain) {
        return false;
    }
    if let Some(t) = plan.new_tags_elem {
        if output.write_all(&t).is_err() {
            return false;
        }
    }
    if let Some(a) = plan.new_attach_elem {
        if output.write_all(&a).is_err() {
            return false;
        }
    }
    if output.flush().is_err() {
        return false;
    }
    drop(output);

    if !plan.segment_size.is_unknown {
        let Ok(mut out_rw) = OpenOptions::new().read(true).write(true).open(output_path) else {
            return false;
        };
        let mut vint_bytes = vec![0u8; plan.segment_size.width];
        write_vint(&mut vint_bytes, plan.new_segment_size, plan.segment_size.width);
        if out_rw.seek(SeekFrom::Start(plan.segment_size_offset)).is_err()
            || out_rw.write_all(&vint_bytes).is_err()
        {
            return false;
        }
    }
    true
}

/// Byte-slice Matroska/WebM rewriter: runs strict inline-voiding/stripping rewrite first,
/// falling back to validated EOF append only for live-remux unknown-size Cluster streams.
pub fn rewrite_matroska_bytes(
    bytes: &[u8],
    tags: Option<&EditableTags>,
    extras: &ExtraTagPayload,
) -> Option<Vec<u8>> {
    let file_len = bytes.len() as u64;
    if file_len < 16 {
        return None;
    }

    // 1. Prefer strict rewrite (strips trailing Tags/Attachments, voids inline occurrences, validates Segment).
    let mut strict_cursor = Cursor::new(bytes);
    if let Some(plan) = plan_strict_matroska_rewrite(&mut strict_cursor, file_len, tags, extras) {
        let mut out = Vec::with_capacity(bytes.len() + 512);
        let mut cur = 0usize;
        for span in plan.inline_voids {
            let off = span.offset as usize;
            let sz = span.total_size as usize;
            out.extend_from_slice(&bytes[cur..off]);
            let void_bytes = build_exact_void_element(span.total_size)?;
            out.extend_from_slice(&void_bytes);
            cur = off + sz;
        }
        out.extend_from_slice(&bytes[cur..plan.copy_end as usize]);
        if let Some(t) = plan.new_tags_elem {
            out.extend_from_slice(&t);
        }
        if let Some(a) = plan.new_attach_elem {
            out.extend_from_slice(&a);
        }
        if !plan.segment_size.is_unknown {
            let off = plan.segment_size_offset as usize;
            write_vint(
                &mut out[off..off + plan.segment_size.width],
                plan.new_segment_size,
                plan.segment_size.width,
            );
        }
        return (out != bytes).then_some(out);
    }

    // 2. Fallback for live-remux WebM streams with unknown-size Cluster (or synthetic minimal bodies):
    // still enforce exact definite-Segment length so trailing data is never absorbed.
    let mut cursor = Cursor::new(bytes);
    if read_seek_elem_id(&mut cursor, file_len)?.value != ID_EBML {
        return None;
    }
    let ebml_sz = read_seek_vint_size(&mut cursor, file_len)?;
    if ebml_sz.is_unknown {
        return None;
    }
    let seg_start = cursor.stream_position().ok()?.checked_add(ebml_sz.value)?;
    if seg_start + 5 > file_len {
        return None;
    }
    cursor.seek(SeekFrom::Start(seg_start)).ok()?;
    if read_seek_elem_id(&mut cursor, file_len)?.value != ID_SEGMENT {
        return None;
    }
    let seg_size_off = cursor.stream_position().ok()? as usize;
    let seg_size = read_seek_vint_size(&mut cursor, file_len)?;
    let seg_content_start = cursor.stream_position().ok()?;
    if !seg_size.is_unknown {
        let end = seg_content_start.checked_add(seg_size.value)?;
        if end != file_len {
            return None;
        }
    }

    let empty = ParsedExistingTags::default();
    let new_tags = build_tags_element(&empty, tags, extras);
    let new_attach = extras
        .cover_art
        .as_ref()
        .filter(|c| !c.bytes.is_empty())
        .map(|c| build_attachments_element(&[], Some(c)).unwrap());
    if new_tags.is_none() && new_attach.is_none() {
        return None;
    }
    let appended = new_tags.as_ref().map(Vec::len).unwrap_or(0)
        + new_attach.as_ref().map(Vec::len).unwrap_or(0);

    let mut out = Vec::with_capacity(bytes.len() + appended);
    out.extend_from_slice(bytes);
    if let Some(t) = new_tags {
        out.extend_from_slice(&t);
    }
    if let Some(a) = new_attach {
        out.extend_from_slice(&a);
    }

    if !seg_size.is_unknown {
        let new_seg_size = (out.len() as u64) - seg_content_start;
        let max_for_width = (1u64 << (7 * seg_size.width)) - 2;
        if new_seg_size > max_for_width {
            return None;
        }
        write_vint(
            &mut out[seg_size_off..seg_size_off + seg_size.width],
            new_seg_size,
            seg_size.width,
        );
    }
    Some(out)
}
