use std::collections::HashSet;
use std::fs::File;
use std::io::{BufReader, BufWriter, Cursor, Read, Seek, SeekFrom, Write};
use std::path::Path;

use crate::util::{
    clean_id3_genre, copy_exact, decode_latin1, find_subslice, id3v1_genre_name,
    join_unique_tag_value, parse_release_date, parse_replay_gain_db, parse_replay_gain_peak,
    parse_year, read_exact_arr, read_exact_vec, skip_exact, trim_nul_ws, COPY_BUFFER_BYTES,
    MAX_HEADER_BYTES, MAX_METADATA_BYTES, WORD_LYRICS_FIELD,
};
use crate::{EditableTags, ExtraTagPayload, FastTags};

const FREEFORM_MEAN: &str = "com.music.bitchord";

#[derive(Clone, Debug)]
struct Mp4AudioSpec {
    sample_rate_hz: Option<i32>,
    bits_per_sample: Option<i32>,
    channels: Option<i32>,
    codec: Option<String>,
    is_lossless: Option<bool>,
}

fn be32(b: &[u8], off: usize) -> u32 {
    u32::from_be_bytes([b[off], b[off + 1], b[off + 2], b[off + 3]])
}

fn be64(b: &[u8], off: usize) -> u64 {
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

fn parse_mvhd_payload(buf: &[u8]) -> Option<i64> {
    if buf.len() < 20 {
        return None;
    }
    let version = buf[0];
    if version == 0 && buf.len() >= 20 {
        let timescale = be32(buf, 12) as u64;
        let duration = be32(buf, 16) as u64;
        if timescale > 0 && duration > 0 {
            return Some(((duration as u128 * 1000) / timescale as u128) as i64);
        }
    } else if version == 1 && buf.len() >= 32 {
        let timescale = be32(buf, 20) as u64;
        let duration = be64(buf, 24);
        if timescale > 0 && duration > 0 && duration < (i64::MAX as u64) / 1000 {
            return Some(((duration as u128 * 1000) / timescale as u128) as i64);
        }
    }
    None
}

fn parse_stsd_payload(buf: &[u8]) -> Option<Mp4AudioSpec> {
    if buf.len() < 16 {
        return None;
    }
    let entry_count = be32(buf, 4) as usize;
    if !(1..=64).contains(&entry_count) {
        return None;
    }
    let mut pos = 8usize;
    let mut parsed = 0usize;
    let mut sample_rate_hz: Option<i32> = None;
    let mut bits_per_sample: Option<i32> = None;
    let mut channels: Option<i32> = None;

    while parsed < entry_count && pos + 8 <= buf.len() {
        let entry_size = be32(buf, pos) as usize;
        if entry_size < 36 || entry_size > buf.len() - pos {
            break;
        }
        let fourcc = &buf[pos + 4..pos + 8];
        let entry_end = pos + entry_size;
        let codec_info: Option<(&str, bool)> = match fourcc {
            b"alac" => Some(("ALAC", true)),
            b"fLaC" => Some(("FLAC", true)),
            b"lpcm" | b"sowt" | b"twos" | b"raw " | b"in24" | b"in32" | b"fl32" | b"fl64" => {
                Some(("PCM", true))
            }
            b"mlpa" => Some(("TRUEHD", true)),
            b"mp4a" => Some(("AAC", false)),
            b"Opus" => Some(("OPUS", false)),
            b"ac-3" => Some(("AC3", false)),
            b"ec-3" => Some(("EAC3", false)),
            _ => None,
        };
        if let Some((codec_label, is_lossless)) = codec_info {
            let entry_version = u16::from_be_bytes([buf[pos + 16], buf[pos + 17]]);
            let ch = u16::from_be_bytes([buf[pos + 24], buf[pos + 25]]) as i32;
            let ss = u16::from_be_bytes([buf[pos + 26], buf[pos + 27]]) as i32;
            let sr16 = u16::from_be_bytes([buf[pos + 32], buf[pos + 33]]) as i32;
            if (1..=16).contains(&ch) {
                channels = Some(ch);
            }
            if (8..=64).contains(&ss) && is_lossless {
                bits_per_sample = Some(ss);
            }
            if (8_000..=768_000).contains(&sr16) {
                sample_rate_hz = Some(sr16);
            }
            if fourcc == b"Opus" {
                sample_rate_hz = Some(48_000);
            }

            let child_start = match entry_version {
                1 => pos + 52,
                2 => {
                    if pos + 72 <= entry_end {
                        let sr_double = f64::from_bits(be64(buf, pos + 40));
                        if sr_double.is_finite() && (8_000.0..=768_000.0).contains(&sr_double) {
                            sample_rate_hz = Some(sr_double as i32);
                        }
                        let v2_ch = be32(buf, pos + 48) as i32;
                        let v2_bps = be32(buf, pos + 56) as i32;
                        if (1..=16).contains(&v2_ch) {
                            channels = Some(v2_ch);
                        }
                        if (8..=64).contains(&v2_bps) && is_lossless {
                            bits_per_sample = Some(v2_bps);
                        }
                    }
                    pos + 72
                }
                _ => pos + 36,
            };

            let mut child = child_start;
            while child + 8 <= entry_end {
                let c_size = be32(buf, child) as usize;
                if c_size < 8 || c_size > entry_end - child {
                    break;
                }
                let c_type = &buf[child + 4..child + 8];
                if fourcc == b"alac" && c_type == b"alac" && c_size >= 32 {
                    let cfg_off = if c_size >= 36 { child + 12 } else { child + 8 };
                    if cfg_off + 24 <= entry_end {
                        let alac_bps = buf[cfg_off + 5] as i32;
                        let alac_ch = buf[cfg_off + 9] as i32;
                        let alac_sr = be32(buf, cfg_off + 20) as i32;
                        if (8..=64).contains(&alac_bps) {
                            bits_per_sample = Some(alac_bps);
                        }
                        if (1..=16).contains(&alac_ch) {
                            channels = Some(alac_ch);
                        }
                        if (8_000..=768_000).contains(&alac_sr) {
                            sample_rate_hz = Some(alac_sr);
                        }
                    }
                    break;
                } else if fourcc == b"fLaC" && c_type == b"dfLa" && c_size >= 50 {
                    let si = child + 16;
                    if si + 34 <= entry_end {
                        let sr = ((buf[si + 10] as i32) << 12)
                            | ((buf[si + 11] as i32) << 4)
                            | (((buf[si + 12] & 0xF0) as i32) >> 4);
                        let f_ch = (((buf[si + 12] & 0x0E) as i32) >> 1) + 1;
                        let f_bps = ((((buf[si + 12] & 0x01) as i32) << 4)
                            | (((buf[si + 13] & 0xF0) as i32) >> 4))
                            + 1;
                        if (8_000..=768_000).contains(&sr) {
                            sample_rate_hz = Some(sr);
                        }
                        if (1..=16).contains(&f_ch) {
                            channels = Some(f_ch);
                        }
                        if (1..=64).contains(&f_bps) {
                            bits_per_sample = Some(f_bps);
                        }
                    }
                    break;
                } else if fourcc == b"Opus" && c_type == b"dOps" && c_size >= 18 {
                    let o_ch = buf[child + 9] as i32;
                    if (1..=16).contains(&o_ch) {
                        channels = Some(o_ch);
                    }
                    sample_rate_hz = Some(48_000);
                    break;
                }
                child += c_size;
            }
            return Some(Mp4AudioSpec {
                sample_rate_hz,
                bits_per_sample,
                channels,
                codec: Some(codec_label.to_string()),
                is_lossless: Some(is_lossless),
            });
        }
        pos = entry_end;
        parsed += 1;
    }
    None
}

fn read_mp4_data_text(buf: &[u8]) -> Option<String> {
    let mut pos = 0usize;
    while pos + 16 <= buf.len() {
        let sz = be32(buf, pos) as usize;
        if sz < 16 || sz > buf.len() - pos {
            break;
        }
        if &buf[pos + 4..pos + 8] == b"data" {
            let s = String::from_utf8_lossy(&buf[pos + 16..pos + sz]);
            let clean = trim_nul_ws(&s);
            if !clean.is_empty() {
                return Some(clean.to_string());
            }
        }
        pos += sz;
    }
    None
}

fn read_mp4_standard_genre(buf: &[u8]) -> Option<String> {
    let mut pos = 0usize;
    while pos + 18 <= buf.len() {
        let sz = be32(buf, pos) as usize;
        if sz < 18 || sz > buf.len() - pos {
            break;
        }
        if &buf[pos + 4..pos + 8] == b"data" {
            let code_1_based = u16::from_be_bytes([buf[pos + 16], buf[pos + 17]]) as i32;
            return id3v1_genre_name(code_1_based - 1).map(ToString::to_string);
        }
        pos += sz;
    }
    None
}

fn read_mp4_pair_first(buf: &[u8]) -> Option<i32> {
    let mut pos = 0usize;
    while pos + 20 <= buf.len() {
        let sz = be32(buf, pos) as usize;
        if sz < 20 || sz > buf.len() - pos {
            break;
        }
        if &buf[pos + 4..pos + 8] == b"data" {
            let n = u16::from_be_bytes([buf[pos + 18], buf[pos + 19]]) as i32;
            return (1..=999).contains(&n).then_some(n);
        }
        pos += sz;
    }
    None
}

fn read_mp4_freeform(buf: &[u8]) -> Option<(String, String)> {
    let mut name: Option<String> = None;
    let mut value: Option<String> = None;
    let mut pos = 0usize;
    while pos + 12 <= buf.len() {
        let sz = be32(buf, pos) as usize;
        if sz < 12 || sz > buf.len() - pos {
            break;
        }
        match &buf[pos + 4..pos + 8] {
            b"name" => {
                let s = String::from_utf8_lossy(&buf[pos + 12..pos + sz]);
                let clean = trim_nul_ws(&s);
                if !clean.is_empty() {
                    name = Some(clean.to_string());
                }
            }
            b"data" if sz > 16 => {
                let s = String::from_utf8_lossy(&buf[pos + 16..pos + sz]);
                let clean = trim_nul_ws(&s);
                if !clean.is_empty() {
                    value = Some(clean.to_string());
                }
            }
            _ => {}
        }
        pos += sz;
    }
    Some((name?, value?))
}

#[derive(Default)]
struct IlstAcc {
    title: Option<String>,
    artist: Option<String>,
    album: Option<String>,
    album_artist: Option<String>,
    title_sort: Option<String>,
    artist_sort: Option<String>,
    album_sort: Option<String>,
    album_artist_sort: Option<String>,
    genre: Option<String>,
    year: Option<i32>,
    fallback_year: Option<i32>,
    primary_release_date: Option<String>,
    fallback_release_date: Option<String>,
    track_number: Option<i32>,
    disc_number: Option<i32>,
    rg_track_db: Option<f32>,
    rg_album_db: Option<f32>,
    rg_track_peak: Option<f32>,
    rg_album_peak: Option<f32>,
}

impl IlstAcc {
    fn apply_atom(&mut self, atom_type: &[u8; 4], payload: &[u8]) {
        match atom_type {
            b"\xA9nam" => {
                if let Some(v) = read_mp4_data_text(payload) {
                    self.title = Some(v);
                }
            }
            b"\xA9ART" => {
                if let Some(v) = read_mp4_data_text(payload) {
                    self.artist = Some(join_unique_tag_value(self.artist.as_deref(), &v));
                }
            }
            b"\xA9alb" => {
                if let Some(v) = read_mp4_data_text(payload) {
                    self.album = Some(v);
                }
            }
            b"aART" => {
                if let Some(v) = read_mp4_data_text(payload) {
                    self.album_artist =
                        Some(join_unique_tag_value(self.album_artist.as_deref(), &v));
                }
            }
            b"sonm" => {
                if let Some(v) = read_mp4_data_text(payload) {
                    self.title_sort = Some(v);
                }
            }
            b"soar" => {
                if let Some(v) = read_mp4_data_text(payload) {
                    self.artist_sort = Some(v);
                }
            }
            b"soal" => {
                if let Some(v) = read_mp4_data_text(payload) {
                    self.album_sort = Some(v);
                }
            }
            b"soaa" => {
                if let Some(v) = read_mp4_data_text(payload) {
                    self.album_artist_sort = Some(v);
                }
            }
            b"\xA9gen" => {
                if let Some(g) = clean_id3_genre(read_mp4_data_text(payload).as_deref(), false) {
                    self.genre = Some(g);
                }
            }
            b"gnre" => {
                if self.genre.is_none() {
                    if let Some(g) = read_mp4_standard_genre(payload) {
                        self.genre = Some(g);
                    }
                }
            }
            b"\xA9day" => {
                if let Some(raw) = read_mp4_data_text(payload) {
                    if let Some(y) = parse_year(Some(&raw)) {
                        self.year = Some(y);
                    }
                    if let Some(d) = parse_release_date(Some(&raw)) {
                        self.primary_release_date = Some(d);
                    }
                }
            }
            b"trkn" => {
                if let Some(n) = read_mp4_pair_first(payload) {
                    self.track_number = Some(n);
                }
            }
            b"disk" => {
                if let Some(n) = read_mp4_pair_first(payload) {
                    self.disc_number = Some(n);
                }
            }
            b"----" => {
                if let Some((name, value)) = read_mp4_freeform(payload) {
                    match name.to_ascii_uppercase().as_str() {
                        "REPLAYGAIN_TRACK_GAIN" => {
                            if let Some(v) = parse_replay_gain_db(Some(&value)) {
                                self.rg_track_db = Some(v);
                            }
                        }
                        "REPLAYGAIN_ALBUM_GAIN" => {
                            if let Some(v) = parse_replay_gain_db(Some(&value)) {
                                self.rg_album_db = Some(v);
                            }
                        }
                        "REPLAYGAIN_TRACK_PEAK" => {
                            if let Some(v) = parse_replay_gain_peak(Some(&value)) {
                                self.rg_track_peak = Some(v);
                            }
                        }
                        "REPLAYGAIN_ALBUM_PEAK" => {
                            if let Some(v) = parse_replay_gain_peak(Some(&value)) {
                                self.rg_album_peak = Some(v);
                            }
                        }
                        "TITLESORT" => {
                            if self.title_sort.is_none() {
                                self.title_sort = Some(value);
                            }
                        }
                        "ARTISTSORT" => {
                            if self.artist_sort.is_none() {
                                self.artist_sort = Some(value);
                            }
                        }
                        "ALBUMSORT" => {
                            if self.album_sort.is_none() {
                                self.album_sort = Some(value);
                            }
                        }
                        "ALBUMARTISTSORT" | "ALBUM ARTIST SORT" => {
                            if self.album_artist_sort.is_none() {
                                self.album_artist_sort = Some(value);
                            }
                        }
                        "YEAR" | "DATE" | "ORIGINALYEAR" | "ORIGINALDATE" | "RELEASETIME"
                        | "RELEASEDATE" => {
                            if self.fallback_year.is_none() {
                                if let Some(y) = parse_year(Some(&value)) {
                                    self.fallback_year = Some(y);
                                }
                            }
                            if let Some(parsed) = parse_release_date(Some(&value)) {
                                if self
                                    .fallback_release_date
                                    .as_ref()
                                    .is_none_or(|p| parsed.len() > p.len())
                                {
                                    self.fallback_release_date = Some(parsed);
                                }
                            }
                        }
                        _ => {}
                    }
                }
            }
            _ => {}
        }
    }

    fn into_fast_tags(self) -> Option<FastTags> {
        let resolved_year = self.year.or(self.fallback_year);
        if self.title.is_none()
            && self.artist.is_none()
            && self.album.is_none()
            && self.album_artist.is_none()
            && self.title_sort.is_none()
            && self.artist_sort.is_none()
            && self.album_sort.is_none()
            && self.album_artist_sort.is_none()
            && self.genre.is_none()
            && resolved_year.is_none()
            && self.track_number.is_none()
            && self.disc_number.is_none()
            && self.rg_track_db.is_none()
            && self.rg_album_db.is_none()
        {
            return None;
        }
        let release_date = self
            .primary_release_date
            .or(self.fallback_release_date)
            .or_else(|| resolved_year.map(|y| y.to_string()));
        Some(FastTags {
            title: self.title,
            artist: self.artist,
            album: self.album,
            album_artist: self.album_artist,
            title_sort: self.title_sort,
            artist_sort: self.artist_sort,
            album_sort: self.album_sort,
            album_artist_sort: self.album_artist_sort,
            track_number: self.track_number,
            disc_number: self.disc_number,
            genre: self.genre,
            year: resolved_year,
            release_date,
            replay_gain_track_db: self.rg_track_db,
            replay_gain_album_db: self.rg_album_db,
            replay_gain_track_peak: self.rg_track_peak,
            replay_gain_album_peak: self.rg_album_peak,
            has_metadata_block: true,
            ..Default::default()
        })
    }
}

fn read_box_header_seekable<R: Read + Seek>(
    reader: &mut R,
    offset: u64,
    limit: u64,
) -> Option<([u8; 4], u64, u64)> {
    if offset + 8 > limit {
        return None;
    }
    reader.seek(SeekFrom::Start(offset)).ok()?;
    let hdr: [u8; 8] = read_exact_arr(reader)?;
    let size32 = be32(&hdr, 0) as u64;
    let btype: [u8; 4] = hdr[4..8].try_into().unwrap();
    match size32 {
        0 => Some((btype, offset + 8, limit)),
        1 => {
            if offset + 16 > limit {
                return None;
            }
            let ext: [u8; 8] = read_exact_arr(reader)?;
            let size64 = be64(&ext, 0);
            let box_end = offset.checked_add(size64)?;
            if size64 < 16 || box_end > limit {
                return None;
            }
            Some((btype, offset + 16, box_end))
        }
        _ => {
            let box_end = offset.checked_add(size32)?;
            if size32 < 8 || box_end > limit {
                return None;
            }
            Some((btype, offset + 8, box_end))
        }
    }
}

struct Mp4ScanState {
    duration_ms: Option<i64>,
    sample_rate_hz: Option<i32>,
    bits_per_sample: Option<i32>,
    channels: Option<i32>,
    audio_codec: Option<String>,
    audio_lossless: Option<bool>,
    saw_video_track: bool,
    saw_audio_track: bool,
    ilst_tags: Option<FastTags>,
}

fn parse_ilst_seekable<R: Read + Seek>(reader: &mut R, start: u64, end: u64) -> Option<FastTags> {
    let mut acc = IlstAcc::default();
    let mut pos = start;
    let mut atoms = 0usize;
    while pos + 8 <= end && atoms < 256 {
        atoms += 1;
        let Some((atom_type, payload_start, atom_end)) = read_box_header_seekable(reader, pos, end)
        else {
            break;
        };
        let payload_len = atom_end - payload_start;
        if &atom_type != b"covr" && (1..=32_768).contains(&payload_len) {
            if reader.seek(SeekFrom::Start(payload_start)).is_err() {
                break;
            }
            let Some(buf) = read_exact_vec(reader, payload_len as usize) else {
                break;
            };
            acc.apply_atom(&atom_type, &buf);
        }
        pos = atom_end;
    }
    acc.into_fast_tags()
}

fn walk_mp4_container<R: Read + Seek>(
    reader: &mut R,
    start: u64,
    end: u64,
    depth: usize,
    state: &mut Mp4ScanState,
) {
    if depth > 8 {
        return;
    }
    let mut pos = start;
    let mut steps = 0usize;
    while pos + 8 <= end && steps < 256 {
        steps += 1;
        let Some((btype, payload_start, box_end)) = read_box_header_seekable(reader, pos, end)
        else {
            break;
        };
        match &btype {
            b"mvhd" => {
                let len = (box_end - payload_start).min(36) as usize;
                if len >= 20 && reader.seek(SeekFrom::Start(payload_start)).is_ok() {
                    if let Some(buf) = read_exact_vec(reader, len) {
                        if let Some(d) = parse_mvhd_payload(&buf) {
                            state.duration_ms = Some(d);
                        }
                    }
                }
            }
            b"hdlr" => {
                if box_end - payload_start >= 12
                    && reader.seek(SeekFrom::Start(payload_start)).is_ok()
                {
                    if let Some(buf) = read_exact_arr::<_, 12>(reader) {
                        match &buf[8..12] {
                            b"vide" => state.saw_video_track = true,
                            b"soun" => state.saw_audio_track = true,
                            _ => {}
                        }
                    }
                }
            }
            b"stsd" => {
                if state.sample_rate_hz.is_none() || state.audio_codec.is_none() {
                    let len = box_end - payload_start;
                    if (16..=65_536).contains(&len)
                        && reader.seek(SeekFrom::Start(payload_start)).is_ok()
                    {
                        if let Some(buf) = read_exact_vec(reader, len as usize) {
                            if let Some(spec) = parse_stsd_payload(&buf) {
                                if spec.sample_rate_hz.is_some() {
                                    state.sample_rate_hz = spec.sample_rate_hz;
                                }
                                if spec.bits_per_sample.is_some() {
                                    state.bits_per_sample = spec.bits_per_sample;
                                }
                                if spec.channels.is_some() {
                                    state.channels = spec.channels;
                                }
                                if spec.codec.is_some() {
                                    state.audio_codec = spec.codec;
                                }
                                if spec.is_lossless.is_some() {
                                    state.audio_lossless = spec.is_lossless;
                                }
                            }
                        }
                    }
                }
            }
            b"ilst" => {
                if state.ilst_tags.is_none() {
                    state.ilst_tags = parse_ilst_seekable(reader, payload_start, box_end);
                }
            }
            b"meta" => {
                let child_start = if payload_start + 8 <= box_end
                    && reader.seek(SeekFrom::Start(payload_start)).is_ok()
                {
                    if let Some(peek) = read_exact_arr::<_, 8>(reader) {
                        if &peek[4..8] == b"hdlr" || &peek[4..8] == b"ilst" {
                            payload_start
                        } else {
                            payload_start + 4
                        }
                    } else {
                        payload_start
                    }
                } else {
                    payload_start
                };
                walk_mp4_container(reader, child_start, box_end, depth + 1, state);
            }
            b"moov" | b"trak" | b"mdia" | b"minf" | b"stbl" | b"udta" => {
                walk_mp4_container(reader, payload_start, box_end, depth + 1, state);
            }
            _ => {}
        }
        pos = box_end;
    }
}

pub fn read_mp4_seekable<R: Read + Seek>(reader: &mut R) -> Option<FastTags> {
    let file_len = reader.seek(SeekFrom::End(0)).ok()?;
    if file_len < 16 {
        return None;
    }
    let mut state = Mp4ScanState {
        duration_ms: None,
        sample_rate_hz: None,
        bits_per_sample: None,
        channels: None,
        audio_codec: None,
        audio_lossless: None,
        saw_video_track: false,
        saw_audio_track: false,
        ilst_tags: None,
    };

    let mut top_pos = 0u64;
    let mut top_boxes = 0usize;
    let mut saw_ftyp_or_moov = false;
    while top_pos + 8 <= file_len && top_boxes < 64 {
        top_boxes += 1;
        let Some((btype, payload_start, box_end)) =
            read_box_header_seekable(reader, top_pos, file_len)
        else {
            break;
        };
        match &btype {
            b"ftyp" => saw_ftyp_or_moov = true,
            b"moov" => {
                saw_ftyp_or_moov = true;
                walk_mp4_container(reader, payload_start, box_end, 1, &mut state);
                break;
            }
            _ => {}
        }
        top_pos = box_end;
    }
    if !saw_ftyp_or_moov {
        return None;
    }

    let has_video = if state.saw_video_track {
        Some(true)
    } else if state.saw_audio_track || state.audio_codec.is_some() {
        Some(false)
    } else {
        None
    };

    if state.ilst_tags.is_none()
        && state.duration_ms.is_none()
        && state.sample_rate_hz.is_none()
        && state.audio_codec.is_none()
        && has_video.is_none()
    {
        return None;
    }
    let has_meta = state.ilst_tags.is_some();
    let mut out = state.ilst_tags.unwrap_or_default();
    out.duration_ms = state.duration_ms.or(out.duration_ms);
    out.sample_rate_hz = state.sample_rate_hz.or(out.sample_rate_hz);
    out.bits_per_sample = state.bits_per_sample.or(out.bits_per_sample);
    out.channels = state.channels.or(out.channels);
    out.codec = state.audio_codec.or(out.codec);
    out.is_lossless = state.audio_lossless.or(out.is_lossless);
    out.has_video_track = has_video;
    out.has_metadata_block = has_meta;
    Some(out)
}

/// Prefix/stream MP4 reader (works on partial byte buffers from SMB/WebDAV where `mdat` may be truncated).
pub fn read_mp4_bytes(bytes: &[u8]) -> Option<FastTags> {
    let buf = if bytes.len() > MAX_HEADER_BYTES {
        &bytes[..MAX_HEADER_BYTES]
    } else {
        bytes
    };
    if buf.len() < 16 {
        return None;
    }
    // Try structural seekable parse first (covers complete files in memory).
    if let Some(exact) = read_mp4_seekable(&mut Cursor::new(buf)) {
        return Some(exact);
    }

    // Fallback prefix scan for truncated streams (e.g. SMB/WebDAV first 512 KB).
    let duration_ms = find_subslice(&buf[4..], b"mvhd").and_then(|rel| {
        let abs = rel + 4;
        if abs < 4 {
            return None;
        }
        let box_size = be32(buf, abs - 4) as usize;
        if box_size < 28 || abs - 4 + box_size > buf.len() {
            return None;
        }
        parse_mvhd_payload(&buf[abs + 4..abs - 4 + box_size])
    });

    let mut stsd_spec: Option<Mp4AudioSpec> = None;
    let mut sf = 4usize;
    while sf + 16 <= buf.len() {
        let Some(rel) = find_subslice(&buf[sf..], b"stsd") else {
            break;
        };
        let abs = sf + rel;
        if abs >= 4 {
            let box_size = be32(buf, abs - 4) as usize;
            if (24..=65_536).contains(&box_size) && abs - 4 + box_size <= buf.len() {
                if let Some(spec) = parse_stsd_payload(&buf[abs + 4..abs - 4 + box_size]) {
                    stsd_spec = Some(spec);
                    break;
                }
            }
        }
        sf = abs + 4;
    }

    let mut has_video: Option<bool> = None;
    let mut saw_soun = false;
    let mut hf = 4usize;
    while hf + 16 <= buf.len() {
        let Some(rel) = find_subslice(&buf[hf..], b"hdlr") else {
            break;
        };
        let abs = hf + rel;
        let payload = abs + 4;
        if payload + 12 <= buf.len() {
            match &buf[payload + 8..payload + 12] {
                b"vide" => {
                    has_video = Some(true);
                    break;
                }
                b"soun" => saw_soun = true,
                _ => {}
            }
        }
        hf = abs + 4;
    }
    if has_video.is_none() && saw_soun {
        has_video = Some(false);
    }

    let ilst_tags = find_subslice(buf, b"ilst").and_then(|pos| {
        if pos < 4 {
            return None;
        }
        let sz = be32(buf, pos - 4) as usize;
        if sz <= 8 {
            return None;
        }
        let end = (pos - 4).saturating_add(sz).min(buf.len());
        let mut acc = IlstAcc::default();
        let mut p = pos + 4;
        while p + 8 <= end {
            let atom_size = be32(buf, p) as usize;
            if atom_size < 8 || atom_size > end - p {
                break;
            }
            let atom_type: [u8; 4] = buf[p + 4..p + 8].try_into().unwrap();
            acc.apply_atom(&atom_type, &buf[p + 8..p + atom_size]);
            p += atom_size;
        }
        acc.into_fast_tags()
    });

    if ilst_tags.is_none() && stsd_spec.is_none() && duration_ms.is_none() {
        return None;
    }
    let has_meta = ilst_tags.is_some();
    let mut out = ilst_tags.unwrap_or_default();
    out.duration_ms = duration_ms.or(out.duration_ms);
    if let Some(spec) = stsd_spec {
        out.sample_rate_hz = spec.sample_rate_hz.or(out.sample_rate_hz);
        out.bits_per_sample = spec.bits_per_sample.or(out.bits_per_sample);
        out.channels = spec.channels.or(out.channels);
        out.codec = spec.codec.or(out.codec);
        out.is_lossless = spec.is_lossless.or(out.is_lossless);
    }
    out.has_video_track = has_video;
    out.has_metadata_block = has_meta;
    Some(out)
}

// ── Streaming MP4 `sidx` Builder & `moov` Tag Rewriter ───────────────────────

#[derive(Clone)]
struct MemBoxRef {
    offset: usize,
    header_len: usize,
    size: usize,
    raw_size32: u32,
    btype: [u8; 4],
}

impl MemBoxRef {
    fn content(&self) -> usize {
        self.offset + self.header_len
    }
    fn end(&self) -> usize {
        self.offset + self.size
    }
}

fn parse_mem_boxes(bytes: &[u8], start: usize, end: usize) -> Vec<MemBoxRef> {
    let mut out = Vec::new();
    let mut pos = start;
    while pos + 8 <= end {
        let size32 = be32(bytes, pos);
        let btype: [u8; 4] = bytes[pos + 4..pos + 8].try_into().unwrap();
        let (header_len, size64) = if size32 == 1 {
            if pos + 16 > end {
                break;
            }
            (16usize, be64(bytes, pos + 8))
        } else if size32 == 0 {
            (8usize, (end - pos) as u64)
        } else {
            (8usize, size32 as u64)
        };
        if size64 < header_len as u64 || size64 > (end - pos) as u64 {
            break;
        }
        let size = size64 as usize;
        out.push(MemBoxRef {
            offset: pos,
            header_len,
            size,
            raw_size32: size32,
            btype,
        });
        pos += size;
    }
    out
}

fn mem_child(bytes: &[u8], parent: &MemBoxRef, btype: &[u8; 4]) -> Option<MemBoxRef> {
    parse_mem_boxes(bytes, parent.content(), parent.end())
        .into_iter()
        .find(|b| &b.btype == btype)
}

fn fragment_duration(
    bytes: &[u8],
    moof: &MemBoxRef,
    track_id: u32,
    trex_duration: u32,
    trex_size: u32,
) -> Option<u64> {
    let mut total_ticks = 0u64;
    let mut saw_sample = false;
    for traf in parse_mem_boxes(bytes, moof.content(), moof.end())
        .into_iter()
        .filter(|b| &b.btype == b"traf")
    {
        let parts = parse_mem_boxes(bytes, traf.content(), traf.end());
        let Some(tfhd) = parts.iter().find(|b| &b.btype == b"tfhd") else {
            continue;
        };
        if tfhd.content() + 8 > tfhd.end() {
            return None;
        }
        if be32(bytes, tfhd.content() + 4) != track_id {
            continue;
        }
        let tf = be32(bytes, tfhd.content()) & 0x00FF_FFFF;
        if (tf & 0x01) != 0 {
            return None;
        }
        let mut p = tfhd.content() + 8;
        if (tf & 0x02) != 0 {
            p += 4;
        }
        let default_duration = if (tf & 0x08) != 0 {
            if p + 4 > tfhd.end() {
                return None;
            }
            let d = be32(bytes, p);
            p += 4;
            d
        } else {
            trex_duration
        };
        let default_size = if (tf & 0x10) != 0 {
            if p + 4 > tfhd.end() {
                return None;
            }
            be32(bytes, p)
        } else {
            trex_size
        };

        for trun in parts.iter().filter(|b| &b.btype == b"trun") {
            if trun.content() + 8 > trun.end() {
                return None;
            }
            let f = be32(bytes, trun.content()) & 0x00FF_FFFF;
            let count = be32(bytes, trun.content() + 4);
            if count > 1_000_000 {
                return None;
            }
            let mut q = trun.content() + 8;
            if (f & 0x01) != 0 {
                q += 4;
            }
            if (f & 0x04) != 0 {
                q += 4;
            }
            for _ in 0..count {
                let duration = if (f & 0x100) != 0 {
                    if q + 4 > trun.end() {
                        return None;
                    }
                    let d = be32(bytes, q);
                    q += 4;
                    d
                } else {
                    default_duration
                };
                let size = if (f & 0x200) != 0 {
                    if q + 4 > trun.end() {
                        return None;
                    }
                    let s = be32(bytes, q);
                    q += 4;
                    s
                } else {
                    default_size
                };
                if (f & 0x400) != 0 {
                    q += 4;
                }
                if (f & 0x800) != 0 {
                    q += 4;
                }
                if q > trun.end() || size == 0 {
                    return None;
                }
                total_ticks = total_ticks.checked_add(duration as u64)?;
                saw_sample = true;
            }
        }
    }
    saw_sample.then_some(total_ticks)
}

fn decode_moof_time(bytes: &[u8], moof: &MemBoxRef) -> Option<u64> {
    let traf = mem_child(bytes, moof, b"traf")?;
    let tfdt = mem_child(bytes, &traf, b"tfdt")?;
    if tfdt.content() + 8 > tfdt.end() {
        return None;
    }
    if bytes[tfdt.content()] == 1 {
        if tfdt.content() + 12 > tfdt.end() {
            return None;
        }
        Some(be64(bytes, tfdt.content() + 4))
    } else {
        Some(be32(bytes, tfdt.content() + 4) as u64)
    }
}

struct SidxFragment {
    offset: u64,
    end: u64,
    ticks: u64,
    decode_time: Option<u64>,
}

fn encode_sidx_box(
    track_id: u32,
    timescale: u32,
    fragments: &[SidxFragment],
    moov_end: u64,
) -> Vec<u8> {
    let sidx_size = 40 + 12 * fragments.len();
    let first_offset = fragments[0].offset - moov_end;
    let mut out = vec![0u8; sidx_size];
    out[0..4].copy_from_slice(&(sidx_size as u32).to_be_bytes());
    out[4..8].copy_from_slice(b"sidx");
    out[8] = 1; // version 1: 64-bit times & offset
    out[12..16].copy_from_slice(&track_id.to_be_bytes());
    out[16..20].copy_from_slice(&timescale.to_be_bytes());
    out[20..28].copy_from_slice(&fragments[0].decode_time.unwrap_or(0).to_be_bytes());
    out[28..36].copy_from_slice(&first_offset.to_be_bytes());
    let ref_count = fragments.len() as u16;
    out[38..40].copy_from_slice(&ref_count.to_be_bytes());
    for (i, f) in fragments.iter().enumerate() {
        let at = 40 + 12 * i;
        out[at..at + 4].copy_from_slice(&((f.end - f.offset) as u32).to_be_bytes());
        out[at + 4..at + 8].copy_from_slice(&(f.ticks as u32).to_be_bytes());
        out[at + 8..at + 12].copy_from_slice(&0x9000_0000u32.to_be_bytes());
    }
    out
}

pub fn build_sidx_for_seekable<R: Read + Seek>(
    reader: &mut R,
    file_len: u64,
    moov_bytes: &[u8],
    moov_end_offset: u64,
) -> Option<Vec<u8>> {
    if moov_bytes.len() < 8 || moov_end_offset == 0 || moov_end_offset >= file_len {
        return None;
    }
    let moov = parse_mem_boxes(moov_bytes, 0, moov_bytes.len())
        .into_iter()
        .find(|b| &b.btype == b"moov")?;
    let moov_children = parse_mem_boxes(moov_bytes, moov.content(), moov.end());
    let mvex = moov_children.iter().find(|b| &b.btype == b"mvex")?;
    let traks: Vec<&MemBoxRef> = moov_children
        .iter()
        .filter(|b| &b.btype == b"trak")
        .collect();
    if traks.len() != 1 {
        return None;
    }
    let mdia = mem_child(moov_bytes, traks[0], b"mdia")?;
    let mdhd = mem_child(moov_bytes, &mdia, b"mdhd")?;
    let mdhd_off = mdhd.content() + if moov_bytes[mdhd.content()] == 1 { 20 } else { 12 };
    if mdhd_off + 4 > mdhd.end() {
        return None;
    }
    let timescale = be32(moov_bytes, mdhd_off);
    if timescale == 0 {
        return None;
    }
    let tkhd = mem_child(moov_bytes, traks[0], b"tkhd")?;
    let tkhd_off = tkhd.content() + if moov_bytes[tkhd.content()] == 1 { 20 } else { 12 };
    if tkhd_off + 4 > tkhd.end() {
        return None;
    }
    let track_id = be32(moov_bytes, tkhd_off);
    let trex = parse_mem_boxes(moov_bytes, mvex.content(), mvex.end())
        .into_iter()
        .find(|b| &b.btype == b"trex" && b.content() + 20 <= b.end() && be32(moov_bytes, b.content() + 4) == track_id);
    let trex_duration = trex.as_ref().map(|b| be32(moov_bytes, b.content() + 12)).unwrap_or(0);
    let trex_size = trex.as_ref().map(|b| be32(moov_bytes, b.content() + 16)).unwrap_or(0);

    let mut fragments: Vec<SidxFragment> = Vec::new();
    let mut pos = 0u64;
    let mut box_count = 0usize;
    while pos + 8 <= file_len && box_count < 65_536 {
        box_count += 1;
        let (btype, payload_start, box_end) = read_box_header_seekable(reader, pos, file_len)?;
        let size = box_end - pos;
        if &btype == b"sidx" {
            return None;
        }
        if &btype == b"moof" {
            if pos < moov_end_offset || size > MAX_METADATA_BYTES as u64 {
                return None;
            }
            reader.seek(SeekFrom::Start(pos)).ok()?;
            let moof_buf = read_exact_vec(reader, size as usize)?;
            let moof_box = parse_mem_boxes(&moof_buf, 0, moof_buf.len())
                .into_iter()
                .find(|b| &b.btype == b"moof")?;
            let ticks = fragment_duration(&moof_buf, &moof_box, track_id, trex_duration, trex_size)?;
            let dt = decode_moof_time(&moof_buf, &moof_box);
            fragments.push(SidxFragment {
                offset: pos,
                end: box_end,
                ticks,
                decode_time: dt,
            });
        }
        let _ = payload_start;
        pos = box_end;
    }
    if pos != file_len || fragments.is_empty() || fragments.len() > 65_535 {
        return None;
    }
    for i in 0..fragments.len() {
        let next_off = fragments.get(i + 1).map(|f| f.offset).unwrap_or(file_len);
        fragments[i].end = next_off;
    }
    if fragments
        .iter()
        .any(|f| f.ticks == 0 || f.end <= f.offset || (f.end - f.offset) > 0x7FFF_FFFF)
    {
        return None;
    }
    Some(encode_sidx_box(track_id, timescale, &fragments, moov_end_offset))
}

pub fn ensure_sidx_bytes(bytes: &[u8]) -> Option<Vec<u8>> {
    let mut cursor = Cursor::new(bytes);
    let file_len = bytes.len() as u64;
    let mut pos = 0u64;
    let mut moov_range: Option<(u64, u64)> = None;
    while pos + 8 <= file_len {
        let (btype, _, box_end) = read_box_header_seekable(&mut cursor, pos, file_len)?;
        if &btype == b"sidx" {
            return None;
        }
        if &btype == b"moov" && moov_range.is_none() {
            moov_range = Some((pos, box_end));
        }
        pos = box_end;
    }
    let (m_start, m_end) = moov_range?;
    let sidx = build_sidx_for_seekable(
        &mut cursor,
        file_len,
        &bytes[m_start as usize..m_end as usize],
        m_end,
    )?;
    let mut out = Vec::with_capacity(bytes.len() + sidx.len());
    out.extend_from_slice(&bytes[..m_end as usize]);
    out.extend_from_slice(&sidx);
    out.extend_from_slice(&bytes[m_end as usize..]);
    Some(out)
}

fn mp4_box(fourcc: &[u8; 4], payload: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(8 + payload.len());
    out.extend_from_slice(&((8 + payload.len()) as u32).to_be_bytes());
    out.extend_from_slice(fourcc);
    out.extend_from_slice(payload);
    out
}

fn data_atom(type_indicator: u32, payload: &[u8]) -> Vec<u8> {
    let mut body = vec![0u8; 8 + payload.len()];
    body[0..4].copy_from_slice(&type_indicator.to_be_bytes());
    body[8..].copy_from_slice(payload);
    mp4_box(b"data", &body)
}

fn text_item(fourcc: &[u8; 4], text: &str) -> Vec<u8> {
    mp4_box(fourcc, &data_atom(1, text.as_bytes()))
}

fn cover_item(image: &[u8], is_png: bool) -> Vec<u8> {
    mp4_box(b"covr", &data_atom(if is_png { 14 } else { 13 }, image))
}

fn freeform_item(name: &str, text: &str) -> Vec<u8> {
    let mut mean_body = vec![0u8; 4 + FREEFORM_MEAN.len()];
    mean_body[4..].copy_from_slice(FREEFORM_MEAN.as_bytes());
    let mut name_body = vec![0u8; 4 + name.len()];
    name_body[4..].copy_from_slice(name.as_bytes());
    let mean = mp4_box(b"mean", &mean_body);
    let label = mp4_box(b"name", &name_body);
    let data = data_atom(1, text.as_bytes());
    let mut payload = Vec::with_capacity(mean.len() + label.len() + data.len());
    payload.extend_from_slice(&mean);
    payload.extend_from_slice(&label);
    payload.extend_from_slice(&data);
    mp4_box(b"----", &payload)
}

fn pair_item(fourcc: &[u8; 4], number: i32, total: i32, payload_bytes: usize) -> Vec<u8> {
    let mut payload = vec![0u8; payload_bytes];
    payload[2] = ((number >> 8) & 0xFF) as u8;
    payload[3] = (number & 0xFF) as u8;
    payload[4] = ((total >> 8) & 0xFF) as u8;
    payload[5] = (total & 0xFF) as u8;
    mp4_box(fourcc, &data_atom(0, &payload))
}

fn ilst_atom(items: &[Vec<u8>]) -> Vec<u8> {
    let total: usize = items.iter().map(Vec::len).sum();
    let mut payload = Vec::with_capacity(total);
    for it in items {
        payload.extend_from_slice(it);
    }
    mp4_box(b"ilst", &payload)
}

fn meta_atom(ilst: &[u8]) -> Vec<u8> {
    let mut body = [0u8; 25];
    body[8..12].copy_from_slice(b"mdir");
    let hdlr = mp4_box(b"hdlr", &body);
    let mut payload = vec![0u8; 4 + hdlr.len() + ilst.len()];
    payload[4..4 + hdlr.len()].copy_from_slice(&hdlr);
    payload[4 + hdlr.len()..].copy_from_slice(ilst);
    mp4_box(b"meta", &payload)
}

fn meta_children_offset(bytes: &[u8], meta: &MemBoxRef) -> Option<usize> {
    if meta.content() + 8 <= meta.end() {
        let qt = &bytes[meta.content() + 4..meta.content() + 8];
        if qt == b"hdlr" || qt == b"ilst" {
            return Some(meta.content());
        }
    }
    (meta.content() + 4 <= meta.end()).then_some(meta.content() + 4)
}

fn collect_ilst_locations(
    bytes: &[u8],
    moov: &MemBoxRef,
) -> Vec<(MemBoxRef, MemBoxRef, MemBoxRef)> {
    let mut out = Vec::new();
    for u in parse_mem_boxes(bytes, moov.content(), moov.end()) {
        if &u.btype != b"udta" {
            continue;
        }
        for m in parse_mem_boxes(bytes, u.content(), u.end()) {
            if &m.btype != b"meta" {
                continue;
            }
            let Some(off) = meta_children_offset(bytes, &m) else {
                continue;
            };
            for ilst in parse_mem_boxes(bytes, off, m.end()) {
                if &ilst.btype == b"ilst" {
                    out.push((u.clone(), m.clone(), ilst));
                }
            }
        }
    }
    out
}

fn read_existing_pair_total(bytes: &[u8], moov: &MemBoxRef, atom_type: &[u8; 4]) -> i32 {
    for (_, _, ilst) in collect_ilst_locations(bytes, moov) {
        if let Some(atom) = parse_mem_boxes(bytes, ilst.content(), ilst.end())
            .into_iter()
            .find(|b| &b.btype == atom_type)
        {
            if let Some(data) = parse_mem_boxes(bytes, atom.content(), atom.end())
                .into_iter()
                .find(|b| &b.btype == b"data")
            {
                let payload_start = data.content() + 8;
                if payload_start + 6 <= data.end() {
                    let total =
                        u16::from_be_bytes([bytes[payload_start + 4], bytes[payload_start + 5]])
                            as i32;
                    if (1..=65_535).contains(&total) {
                        return total;
                    }
                }
            }
        }
    }
    0
}

fn is_named_freeform_atom(bytes: &[u8], atom: &MemBoxRef, target_name: &str) -> bool {
    for child in parse_mem_boxes(bytes, atom.content(), atom.end()) {
        if &child.btype == b"name" && child.content() + 4 <= child.end() {
            let n = String::from_utf8_lossy(&bytes[child.content() + 4..child.end()]);
            if n == target_name {
                return true;
            }
        }
    }
    false
}

fn update_box_size(buf: &mut [u8], b: &MemBoxRef, delta: i64) -> bool {
    if b.raw_size32 == 0 {
        return true;
    }
    let new_size = b.size as i64 + delta;
    if new_size < b.header_len as i64 {
        return false;
    }
    if b.header_len == 16 {
        buf[b.offset + 8..b.offset + 16].copy_from_slice(&(new_size as u64).to_be_bytes());
    } else {
        if new_size > u32::MAX as i64 {
            return false;
        }
        buf[b.offset..b.offset + 4].copy_from_slice(&(new_size as u32).to_be_bytes());
    }
    true
}

fn insert_into_box(
    bytes: &[u8],
    ancestors: &[MemBoxRef],
    insert_at: usize,
    insertion: &[u8],
) -> Option<Vec<u8>> {
    let delta = insertion.len() as i64;
    let mut next = Vec::with_capacity(bytes.len() + insertion.len());
    next.extend_from_slice(&bytes[..insert_at]);
    next.extend_from_slice(insertion);
    next.extend_from_slice(&bytes[insert_at..]);
    for b in ancestors {
        if !update_box_size(&mut next, b, delta) {
            return None;
        }
    }
    Some(next)
}

fn collect_offset_boxes(bytes: &[u8], b: &MemBoxRef, out: &mut Vec<MemBoxRef>) {
    if &b.btype == b"stco" || &b.btype == b"co64" {
        out.push(b.clone());
        return;
    }
    if matches!(&b.btype, b"moov" | b"trak" | b"mdia" | b"minf" | b"stbl") {
        for child in parse_mem_boxes(bytes, b.content(), b.end()) {
            collect_offset_boxes(bytes, &child, out);
        }
    }
}

fn patch_stco(bytes: &mut [u8], b: &MemBoxRef, original_moov_end: u64, delta: i64) -> bool {
    let base = b.content() + 4;
    if base + 4 > b.end() {
        return false;
    }
    let count = be32(bytes, base) as usize;
    if base + 4 + count.saturating_mul(4) > b.end() {
        return false;
    }
    let mut p = base + 4;
    for _ in 0..count {
        let off = be32(bytes, p) as u64;
        if off >= original_moov_end {
            let shifted = off as i64 + delta;
            if shifted < 0 || shifted > u32::MAX as i64 {
                return false;
            }
            bytes[p..p + 4].copy_from_slice(&(shifted as u32).to_be_bytes());
        }
        p += 4;
    }
    true
}

fn patch_co64(bytes: &mut [u8], b: &MemBoxRef, original_moov_end: u64, delta: i64) -> bool {
    let base = b.content() + 4;
    if base + 4 > b.end() {
        return false;
    }
    let count = be32(bytes, base) as usize;
    if base + 4 + count.saturating_mul(8) > b.end() {
        return false;
    }
    let mut p = base + 4;
    for _ in 0..count {
        let off = be64(bytes, p);
        if off >= original_moov_end {
            let shifted = (off as i128) + (delta as i128);
            if shifted < 0 || shifted > u64::MAX as i128 {
                return false;
            }
            bytes[p..p + 8].copy_from_slice(&(shifted as u64).to_be_bytes());
        }
        p += 8;
    }
    true
}

fn rewrite_moov_bytes(
    moov_bytes: &[u8],
    original_moov_file_end: u64,
    tags: Option<&EditableTags>,
    extras: &ExtraTagPayload,
    extra_post_moov_bytes: i64,
) -> Option<Vec<u8>> {
    let initial_moov = parse_mem_boxes(moov_bytes, 0, moov_bytes.len())
        .into_iter()
        .find(|b| &b.btype == b"moov")?;

    let mut remove_types: HashSet<[u8; 4]> = HashSet::new();
    let mut new_items: Vec<Vec<u8>> = Vec::with_capacity(12);

    if let Some(t) = tags {
        if !extras.preserve_blank_tags {
            for k in [
                *b"\xA9nam",
                *b"\xA9ART",
                *b"\xA9alb",
                *b"aART",
                *b"trkn",
                *b"disk",
                *b"\xA9gen",
                *b"gnre",
                *b"\xA9day",
            ] {
                remove_types.insert(k);
            }
        } else {
            if !t.title.trim().is_empty() {
                remove_types.insert(*b"\xA9nam");
            }
            if !t.artist.trim().is_empty() {
                remove_types.insert(*b"\xA9ART");
            }
            if !t.album.trim().is_empty() {
                remove_types.insert(*b"\xA9alb");
            }
            if !t.album_artist.trim().is_empty() {
                remove_types.insert(*b"aART");
            }
            if t.track_number.is_some_and(|n| (1..=65_535).contains(&n)) {
                remove_types.insert(*b"trkn");
            }
            if t.disc_number.is_some_and(|n| (1..=65_535).contains(&n)) {
                remove_types.insert(*b"disk");
            }
            if !t.genre.trim().is_empty() {
                remove_types.insert(*b"\xA9gen");
                remove_types.insert(*b"gnre");
            }
            if !t.year.trim().is_empty() {
                remove_types.insert(*b"\xA9day");
            }
        }
        let existing_track_total = read_existing_pair_total(moov_bytes, &initial_moov, b"trkn");
        let existing_disc_total = read_existing_pair_total(moov_bytes, &initial_moov, b"disk");
        if !t.title.trim().is_empty() {
            new_items.push(text_item(b"\xA9nam", t.title.trim()));
        }
        if !t.artist.trim().is_empty() {
            new_items.push(text_item(b"\xA9ART", t.artist.trim()));
        }
        if !t.album.trim().is_empty() {
            new_items.push(text_item(b"\xA9alb", t.album.trim()));
        }
        if !t.album_artist.trim().is_empty() {
            new_items.push(text_item(b"aART", t.album_artist.trim()));
        }
        if let Some(tr) = t.track_number.filter(|n| (1..=65_535).contains(n)) {
            new_items.push(pair_item(b"trkn", tr, existing_track_total, 8));
        }
        if let Some(dn) = t.disc_number.filter(|n| (1..=65_535).contains(n)) {
            new_items.push(pair_item(b"disk", dn, existing_disc_total, 6));
        }
        if !t.genre.trim().is_empty() {
            new_items.push(text_item(b"\xA9gen", t.genre.trim()));
        }
        if !t.year.trim().is_empty() {
            new_items.push(text_item(b"\xA9day", t.year.trim()));
        }
    }

    if let Some(plain) = extras.plain_lyrics.as_deref().filter(|s| !s.trim().is_empty()) {
        remove_types.insert(*b"\xA9lyr");
        new_items.push(text_item(b"\xA9lyr", plain));
    }
    let replace_word_lyrics = extras
        .word_lyrics
        .as_deref()
        .is_some_and(|s| !s.trim().is_empty());
    if replace_word_lyrics {
        new_items.push(freeform_item(
            WORD_LYRICS_FIELD,
            extras.word_lyrics.as_deref().unwrap(),
        ));
    }
    let replace_cover = extras.replace_cover
        || extras.cover_art.as_ref().is_some_and(|c| !c.bytes.is_empty());
    if replace_cover {
        remove_types.insert(*b"covr");
        if let Some(art) = extras.cover_art.as_ref().filter(|c| !c.bytes.is_empty()) {
            new_items.push(cover_item(&art.bytes, art.is_png));
        }
    }

    let udta_targets = collect_ilst_locations(moov_bytes, &initial_moov);
    let mut updated_moov = if udta_targets.is_empty() {
        if new_items.is_empty() {
            moov_bytes.to_vec()
        } else if let Some(udta_no_ilst) =
            parse_mem_boxes(moov_bytes, initial_moov.content(), initial_moov.end())
                .into_iter()
                .find(|b| &b.btype == b"udta")
        {
            if let Some(existing_meta) =
                parse_mem_boxes(moov_bytes, udta_no_ilst.content(), udta_no_ilst.end())
                    .into_iter()
                    .find(|b| &b.btype == b"meta")
            {
                let ilst = ilst_atom(&new_items);
                insert_into_box(
                    moov_bytes,
                    &[initial_moov, udta_no_ilst, existing_meta.clone()],
                    existing_meta.end(),
                    &ilst,
                )?
            } else {
                let meta = meta_atom(&ilst_atom(&new_items));
                insert_into_box(
                    moov_bytes,
                    &[initial_moov, udta_no_ilst.clone()],
                    udta_no_ilst.end(),
                    &meta,
                )?
            }
        } else {
            let udta = mp4_box(b"udta", &meta_atom(&ilst_atom(&new_items)));
            insert_into_box(moov_bytes, std::slice::from_ref(&initial_moov), initial_moov.end(), &udta)?
        }
    } else {
        let mut current = moov_bytes.to_vec();
        for target_idx in (0..udta_targets.len()).rev() {
            let moov = parse_mem_boxes(&current, 0, current.len())
                .into_iter()
                .find(|b| &b.btype == b"moov")?;
            let locs = collect_ilst_locations(&current, &moov);
            let Some((udta, meta, ilst)) = locs.get(target_idx) else {
                continue;
            };
            let children = parse_mem_boxes(&current, ilst.content(), ilst.end());
            let mut kept: Vec<Vec<u8>> = Vec::with_capacity(
                children.len() + if target_idx == 0 { new_items.len() } else { 0 },
            );
            for child in children {
                let drop_freeform = replace_word_lyrics
                    && &child.btype == b"----"
                    && is_named_freeform_atom(&current, &child, WORD_LYRICS_FIELD);
                if !remove_types.contains(&child.btype) && !drop_freeform {
                    kept.push(current[child.offset..child.end()].to_vec());
                }
            }
            if target_idx == 0 {
                kept.extend(new_items.iter().cloned());
            }
            let new_ilst = ilst_atom(&kept);
            let delta = new_ilst.len() as i64 - ilst.size as i64;
            let mut next = Vec::with_capacity((current.len() as i64 + delta) as usize);
            next.extend_from_slice(&current[..ilst.offset]);
            next.extend_from_slice(&new_ilst);
            next.extend_from_slice(&current[ilst.end()..]);
            if !update_box_size(&mut next, meta, delta)
                || !update_box_size(&mut next, udta, delta)
                || !update_box_size(&mut next, &moov, delta)
            {
                return None;
            }
            current = next;
        }
        current
    };

    let total_delta =
        (updated_moov.len() as i64 - moov_bytes.len() as i64) + extra_post_moov_bytes;
    if total_delta != 0 {
        let parsed_moov = parse_mem_boxes(&updated_moov, 0, updated_moov.len())
            .into_iter()
            .find(|b| &b.btype == b"moov")?;
        let mut offset_boxes = Vec::new();
        collect_offset_boxes(&updated_moov, &parsed_moov, &mut offset_boxes);
        for b in offset_boxes {
            let ok = match &b.btype {
                b"stco" => patch_stco(&mut updated_moov, &b, original_moov_file_end, total_delta),
                b"co64" => patch_co64(&mut updated_moov, &b, original_moov_file_end, total_delta),
                _ => true,
            };
            if !ok {
                return None;
            }
        }
    }
    Some(updated_moov)
}

fn find_top_level_moov<R: Read + Seek>(reader: &mut R, file_len: u64) -> Option<(u64, u64)> {
    let mut pos = 0u64;
    let mut found: Option<(u64, u64)> = None;
    let mut seen_ftyp_or_moov = false;
    let mut box_count = 0usize;
    while pos + 8 <= file_len && box_count < 1024 {
        box_count += 1;
        let (btype, _, box_end) = read_box_header_seekable(reader, pos, file_len)?;
        if &btype == b"ftyp" || &btype == b"moov" {
            seen_ftyp_or_moov = true;
        }
        if &btype == b"moov" && found.is_none() {
            found = Some((pos, box_end));
        }
        pos = box_end;
    }
    seen_ftyp_or_moov.then_some(found).flatten()
}

pub fn rewrite_mp4_streaming(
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
    if file_len < 16 {
        return false;
    }
    let Some((moov_offset, moov_end)) = find_top_level_moov(&mut in_file, file_len) else {
        return false;
    };
    let moov_size = moov_end - moov_offset;
    if moov_size < 8 || moov_size > MAX_METADATA_BYTES as u64 {
        return false;
    }
    if in_file.seek(SeekFrom::Start(moov_offset)).is_err() {
        return false;
    }
    let Some(original_moov) = read_exact_vec(&mut in_file, moov_size as usize) else {
        return false;
    };

    let sidx_bytes = if extras.ensure_sidx {
        build_sidx_for_seekable(&mut in_file, file_len, &original_moov, moov_end)
    } else {
        None
    };

    let Some(rewritten_moov) = rewrite_moov_bytes(
        &original_moov,
        moov_end,
        tags,
        extras,
        sidx_bytes.as_ref().map(|b| b.len() as i64).unwrap_or(0),
    ) else {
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
    if !copy_exact(&mut input, &mut output, moov_offset) {
        return false;
    }
    if !skip_exact(&mut input, moov_size) {
        return false;
    }
    if output.write_all(&rewritten_moov).is_err() {
        return false;
    }
    if let Some(sidx) = sidx_bytes {
        if output.write_all(&sidx).is_err() {
            return false;
        }
    }
    let trailing = file_len - moov_end;
    copy_exact(&mut input, &mut output, trailing) && output.flush().is_ok()
}

pub fn rewrite_mp4_bytes(
    bytes: &[u8],
    tags: Option<&EditableTags>,
    extras: &ExtraTagPayload,
) -> Option<Vec<u8>> {
    let file_len = bytes.len() as u64;
    if file_len < 16 {
        return None;
    }
    let mut cursor = Cursor::new(bytes);
    let (moov_offset, moov_end) = find_top_level_moov(&mut cursor, file_len)?;
    let moov_size = moov_end - moov_offset;
    if moov_size < 8 || moov_size > MAX_METADATA_BYTES as u64 {
        return None;
    }
    let original_moov = &bytes[moov_offset as usize..moov_end as usize];
    let sidx_bytes = if extras.ensure_sidx {
        build_sidx_for_seekable(&mut cursor, file_len, original_moov, moov_end)
    } else {
        None
    };
    let rewritten_moov = rewrite_moov_bytes(
        original_moov,
        moov_end,
        tags,
        extras,
        sidx_bytes.as_ref().map(|b| b.len() as i64).unwrap_or(0),
    )?;
    if rewritten_moov == original_moov && sidx_bytes.is_none() {
        return None;
    }
    let mut out = Vec::with_capacity(
        bytes.len() - original_moov.len()
            + rewritten_moov.len()
            + sidx_bytes.as_ref().map(Vec::len).unwrap_or(0),
    );
    out.extend_from_slice(&bytes[..moov_offset as usize]);
    out.extend_from_slice(&rewritten_moov);
    if let Some(sidx) = sidx_bytes {
        out.extend_from_slice(&sidx);
    }
    out.extend_from_slice(&bytes[moov_end as usize..]);
    let _ = decode_latin1;
    Some(out)
}

