use std::io::{Cursor, Read, Seek, SeekFrom, Write};

use crate::util::{
    clean_id3_genre, copy_to_end, decode_id3_rva2, decode_latin1, join_unique_tag_value,
    parse_number, parse_release_date, parse_replay_gain_db, parse_replay_gain_peak, parse_year,
    read_exact_arr, read_exact_vec, read_up_to, resolve_id3_release_date, skip_exact, trim_nul_ws,
    MAX_HEADER_BYTES, MAX_METADATA_BYTES,
};
use crate::{EditableTags, ExtraTagPayload, FastTags};

const MAX_ID3_TEXT_FRAME_BYTES: usize = 64 * 1024;
const MAX_ID3_FRAMES: usize = 2048;

const MPEG1_SAMPLE_RATES: [i32; 3] = [44_100, 48_000, 32_000];
const MPEG2_SAMPLE_RATES: [i32; 3] = [22_050, 24_000, 16_000];
const MPEG25_SAMPLE_RATES: [i32; 3] = [11_025, 12_000, 8_000];
const MPEG1_L1_BITRATES: [i32; 15] = [0, 32, 64, 96, 128, 160, 192, 224, 256, 288, 320, 352, 384, 416, 448];
const MPEG1_L2_BITRATES: [i32; 15] = [0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384];
const MPEG1_L3_BITRATES: [i32; 15] = [0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320];
const MPEG2_L1_BITRATES: [i32; 15] = [0, 32, 48, 56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 224, 256];
const MPEG2_L23_BITRATES: [i32; 15] = [0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160];

fn is_v22_text_frame(id: &str) -> bool {
    matches!(id, "TT2" | "TP1" | "TAL" | "TP2" | "TRK" | "TPA" | "TCO" | "TYE" | "TOR")
}

fn is_v23_text_frame(id: &str) -> bool {
    matches!(
        id,
        "TIT2"
            | "TPE1"
            | "TALB"
            | "TPE2"
            | "TSOT"
            | "TSOP"
            | "TSOA"
            | "TSO2"
            | "TRCK"
            | "TPOS"
            | "TCON"
            | "TDRC"
            | "TYER"
            | "TDAT"
            | "TDRL"
            | "TDOR"
            | "TORY"
            | "TXXX"
            | "RVA2"
    )
}

fn syncsafe32(b: &[u8]) -> usize {
    (((b[0] & 0x7F) as usize) << 21)
        | (((b[1] & 0x7F) as usize) << 14)
        | (((b[2] & 0x7F) as usize) << 7)
        | ((b[3] & 0x7F) as usize)
}

fn write_syncsafe32(out: &mut Vec<u8>, v: usize) {
    out.push(((v >> 21) & 0x7F) as u8);
    out.push(((v >> 14) & 0x7F) as u8);
    out.push(((v >> 7) & 0x7F) as u8);
    out.push((v & 0x7F) as u8);
}

#[derive(Default)]
struct Id3TagAccumulator {
    title: Option<String>,
    artist: Option<String>,
    album: Option<String>,
    album_artist: Option<String>,
    title_sort: Option<String>,
    artist_sort: Option<String>,
    album_sort: Option<String>,
    album_artist_sort: Option<String>,
    track_number: Option<i32>,
    disc_number: Option<i32>,
    genre: Option<String>,
    primary_year: Option<i32>,
    fallback_year: Option<i32>,
    primary_release_date: Option<String>,
    fallback_release_date: Option<String>,
    tdat_raw: Option<String>,
    rg_track_db: Option<f32>,
    rg_album_db: Option<f32>,
    rg_track_peak: Option<f32>,
    rg_album_peak: Option<f32>,
}

impl Id3TagAccumulator {
    fn apply_v22_frame(&mut self, id: &str, payload: &[u8]) {
        match id {
            "TT2" => {
                if let Some(v) = decode_id3_text(payload, false) {
                    self.title = Some(v);
                }
            }
            "TP1" => {
                if let Some(v) = decode_id3_text(payload, false) {
                    self.artist = Some(v);
                }
            }
            "TAL" => {
                if let Some(v) = decode_id3_text(payload, false) {
                    self.album = Some(v);
                }
            }
            "TP2" => {
                if let Some(v) = decode_id3_text(payload, false) {
                    self.album_artist = Some(v);
                }
            }
            "TRK" => {
                if let Some(n) = parse_number(decode_id3_text(payload, false).as_deref()) {
                    self.track_number = Some(n);
                }
            }
            "TPA" => {
                if let Some(n) = parse_number(decode_id3_text(payload, false).as_deref()) {
                    self.disc_number = Some(n);
                }
            }
            "TCO" => {
                if let Some(g) = clean_id3_genre(decode_id3_text(payload, false).as_deref(), true) {
                    self.genre = Some(g);
                }
            }
            "TYE" => {
                if let Some(raw) = decode_id3_text(payload, false) {
                    if let Some(y) = parse_year(Some(&raw)) {
                        self.primary_year = Some(y);
                    }
                    if self.primary_release_date.is_none() {
                        if let Some(d) = parse_release_date(Some(&raw)) {
                            self.primary_release_date = Some(d);
                        }
                    }
                }
            }
            "TOR" => {
                if let Some(raw) = decode_id3_text(payload, false) {
                    if let Some(y) = parse_year(Some(&raw)) {
                        self.fallback_year = Some(y);
                    }
                    if self.fallback_release_date.is_none() {
                        if let Some(d) = parse_release_date(Some(&raw)) {
                            self.fallback_release_date = Some(d);
                        }
                    }
                }
            }
            _ => {}
        }
    }

    fn apply_v23_frame(&mut self, id: &str, payload: &[u8]) {
        match id {
            "TIT2" => {
                if let Some(v) = decode_id3_text(payload, false) {
                    self.title = Some(v);
                }
            }
            "TPE1" => {
                if let Some(v) = decode_id3_text(payload, true) {
                    self.artist = Some(join_unique_tag_value(self.artist.as_deref(), &v));
                }
            }
            "TALB" => {
                if let Some(v) = decode_id3_text(payload, false) {
                    self.album = Some(v);
                }
            }
            "TPE2" => {
                if let Some(v) = decode_id3_text(payload, true) {
                    self.album_artist =
                        Some(join_unique_tag_value(self.album_artist.as_deref(), &v));
                }
            }
            "TSOT" => {
                if let Some(v) = decode_id3_text(payload, false) {
                    self.title_sort = Some(v);
                }
            }
            "TSOP" => {
                if let Some(v) = decode_id3_text(payload, false) {
                    self.artist_sort = Some(v);
                }
            }
            "TSOA" => {
                if let Some(v) = decode_id3_text(payload, false) {
                    self.album_sort = Some(v);
                }
            }
            "TSO2" => {
                if let Some(v) = decode_id3_text(payload, false) {
                    self.album_artist_sort = Some(v);
                }
            }
            "TRCK" => {
                if let Some(n) = parse_number(decode_id3_text(payload, false).as_deref()) {
                    self.track_number = Some(n);
                }
            }
            "TPOS" => {
                if let Some(n) = parse_number(decode_id3_text(payload, false).as_deref()) {
                    self.disc_number = Some(n);
                }
            }
            "TCON" => {
                if let Some(g) = clean_id3_genre(decode_id3_text(payload, true).as_deref(), true) {
                    self.genre = Some(g);
                }
            }
            "TDRC" | "TYER" => {
                if let Some(raw) = decode_id3_text(payload, false) {
                    if let Some(y) = parse_year(Some(&raw)) {
                        self.primary_year = Some(y);
                    }
                    if let Some(parsed) = parse_release_date(Some(&raw)) {
                        if self
                            .primary_release_date
                            .as_ref()
                            .is_none_or(|p| parsed.len() > p.len())
                        {
                            self.primary_release_date = Some(parsed);
                        }
                    }
                }
            }
            "TDAT" => {
                if let Some(v) = decode_id3_text(payload, false) {
                    self.tdat_raw = Some(v);
                }
            }
            "TDRL" | "TDOR" | "TORY" => {
                if let Some(raw) = decode_id3_text(payload, false) {
                    if let Some(y) = parse_year(Some(&raw)) {
                        self.fallback_year = Some(y);
                    }
                    if let Some(parsed) = parse_release_date(Some(&raw)) {
                        if self
                            .fallback_release_date
                            .as_ref()
                            .is_none_or(|p| parsed.len() > p.len())
                        {
                            self.fallback_release_date = Some(parsed);
                        }
                    }
                }
            }
            "TXXX" => {
                if let Some((desc, value)) = decode_id3_txxx(payload) {
                    match desc.to_ascii_uppercase().as_str() {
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
                        "YEAR" | "DATE" | "ORIGINALYEAR" | "ORIGINALDATE" | "RELEASEDATE"
                        | "RELEASE_DATE" => {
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
            "RVA2" => {
                if let Some((ident, gain_db, peak)) = decode_id3_rva2(payload) {
                    if ident.eq_ignore_ascii_case("album") {
                        if self.rg_album_db.is_none() {
                            self.rg_album_db = Some(gain_db);
                        }
                        if self.rg_album_peak.is_none() {
                            self.rg_album_peak = peak;
                        }
                    } else if ident.eq_ignore_ascii_case("track") {
                        if self.rg_track_db.is_none() {
                            self.rg_track_db = Some(gain_db);
                        }
                        if self.rg_track_peak.is_none() {
                            self.rg_track_peak = peak;
                        }
                    }
                }
            }
            _ => {}
        }
    }

    fn into_fast_tags(self) -> Option<FastTags> {
        let year = self.primary_year.or(self.fallback_year);
        let release_date = resolve_id3_release_date(
            year,
            self.primary_release_date.as_deref(),
            self.fallback_release_date.as_deref(),
            self.tdat_raw.as_deref(),
        );
        if self.title.is_none()
            && self.artist.is_none()
            && self.album.is_none()
            && self.album_artist.is_none()
            && self.title_sort.is_none()
            && self.artist_sort.is_none()
            && self.album_sort.is_none()
            && self.album_artist_sort.is_none()
            && self.track_number.is_none()
            && self.disc_number.is_none()
            && self.genre.is_none()
            && year.is_none()
            && self.rg_track_db.is_none()
            && self.rg_album_db.is_none()
            && self.rg_track_peak.is_none()
            && self.rg_album_peak.is_none()
        {
            return None;
        }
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
            year,
            release_date,
            replay_gain_track_db: self.rg_track_db,
            replay_gain_album_db: self.rg_album_db,
            replay_gain_track_peak: self.rg_track_peak,
            replay_gain_album_peak: self.rg_album_peak,
            ..Default::default()
        })
    }
}

fn deunsynchronise(data: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(data.len());
    let mut i = 0;
    while i < data.len() {
        let b = data[i];
        out.push(b);
        if b == 0xFF && i + 1 < data.len() && data[i + 1] == 0x00 {
            i += 2;
        } else {
            i += 1;
        }
    }
    out
}

fn normalize_id3_frame_payload<'a>(
    data: &'a [u8],
    major_version: u8,
    tag_flags: u8,
    frame_flags2: u8,
) -> Option<std::borrow::Cow<'a, [u8]>> {
    if data.is_empty() {
        return None;
    }
    let unsync: bool;
    let mut skip_prefix = 0usize;
    if major_version == 4 {
        if (frame_flags2 & 0x0C) != 0 {
            return None; // compressed (0x08) or encrypted (0x04)
        }
        unsync = (tag_flags & 0x80) != 0 || (frame_flags2 & 0x02) != 0;
        if (frame_flags2 & 0x40) != 0 {
            skip_prefix += 1; // grouping identity
        }
        if (frame_flags2 & 0x01) != 0 {
            skip_prefix += 4; // data length indicator
        }
    } else {
        if (frame_flags2 & 0xC0) != 0 {
            return None; // compressed (0x80) or encrypted (0x40)
        }
        unsync = false;
        if (frame_flags2 & 0x20) != 0 {
            skip_prefix += 1; // grouping identity
        }
    }
    if skip_prefix >= data.len() {
        return None;
    }
    let rem = &data[skip_prefix..];
    if unsync && rem.windows(2).any(|w| w == [0xFF, 0x00]) {
        Some(std::borrow::Cow::Owned(deunsynchronise(rem)))
    } else {
        Some(std::borrow::Cow::Borrowed(rem))
    }
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum Utf16Order {
    Le,
    Be,
}

fn resolve_utf16_slice(
    data: &[u8],
    encoding: u8,
    fallback: Option<Utf16Order>,
) -> (&[u8], Utf16Order) {
    if data.len() >= 2 {
        if data[0] == 0xFF && data[1] == 0xFE {
            let even = (data.len() - 2) & !1;
            return (&data[2..2 + even], Utf16Order::Le);
        }
        if data[0] == 0xFE && data[1] == 0xFF {
            let even = (data.len() - 2) & !1;
            return (&data[2..2 + even], Utf16Order::Be);
        }
    }
    let even_len = data.len() & !1;
    let slice = &data[..even_len];
    let mut le_ascii_pairs = 0usize;
    let mut le_latin_pairs = 0usize;
    let mut be_ascii_pairs = 0usize;
    let mut be_latin_pairs = 0usize;
    let mut non_null_pairs = 0usize;
    let mut single_le_digit = false;

    for pair in slice.chunks_exact(2) {
        let (b0, b1) = (pair[0], pair[1]);
        if b0 != 0 || b1 != 0 {
            non_null_pairs += 1;
            if b1 == 0 {
                if (0x20..=0x7E).contains(&b0) {
                    le_ascii_pairs += 1;
                    le_latin_pairs += 1;
                    if non_null_pairs == 1 && b0.is_ascii_digit() {
                        single_le_digit = true;
                    }
                } else if b0 >= 0xA0 {
                    le_latin_pairs += 1;
                }
            } else if b0 == 0 {
                if (0x20..=0x7E).contains(&b1) {
                    be_ascii_pairs += 1;
                    be_latin_pairs += 1;
                } else if b1 >= 0xA0 {
                    be_latin_pairs += 1;
                }
            }
        }
    }
    let order = if (non_null_pairs == 1 && single_le_digit)
        || (le_ascii_pairs >= 2 && le_latin_pairs == non_null_pairs)
    {
        Utf16Order::Le
    } else if be_ascii_pairs >= 2 && be_latin_pairs == non_null_pairs {
        Utf16Order::Be
    } else if let Some(fb) = fallback {
        fb
    } else if encoding == 2 {
        Utf16Order::Be
    } else {
        // Java's Charsets.UTF_16 defaults to big-endian when no BOM is present.
        Utf16Order::Be
    };
    (slice, order)
}

fn decode_utf16_bytes(bytes: &[u8], order: Utf16Order) -> String {
    let units: Vec<u16> = bytes
        .chunks_exact(2)
        .map(|c| match order {
            Utf16Order::Le => u16::from_le_bytes([c[0], c[1]]),
            Utf16Order::Be => u16::from_be_bytes([c[0], c[1]]),
        })
        .collect();
    String::from_utf16_lossy(&units)
}

fn decode_id3_text(data: &[u8], join_multi_value: bool) -> Option<String> {
    if data.len() <= 1 {
        return None;
    }
    let encoding = data[0];
    let body = &data[1..];
    let raw = match encoding {
        0 => decode_latin1(body),
        1 | 2 => {
            let (slice, order) = resolve_utf16_slice(body, encoding, None);
            if slice.is_empty() {
                return None;
            }
            decode_utf16_bytes(slice, order)
        }
        _ => String::from_utf8_lossy(body).into_owned(),
    };
    if join_multi_value && raw.contains('\0') {
        let mut joined: Option<String> = None;
        for part in raw.split('\0') {
            let clean = trim_nul_ws(part);
            if !clean.is_empty() && clean != "<unknown>" {
                joined = Some(join_unique_tag_value(joined.as_deref(), clean));
            }
        }
        joined
    } else {
        let head = raw.split('\0').next().unwrap_or("");
        let clean = trim_nul_ws(head);
        if clean.is_empty() || clean == "<unknown>" {
            None
        } else {
            Some(clean.to_string())
        }
    }
}

fn decode_id3_txxx(data: &[u8]) -> Option<(String, String)> {
    if data.len() <= 2 {
        return None;
    }
    let encoding = data[0];
    let body = &data[1..];
    let is_utf16 = encoding == 1 || encoding == 2;
    let split = if is_utf16 {
        let mut found = None;
        let mut i = 0;
        while i + 1 < body.len() {
            if body[i] == 0 && body[i + 1] == 0 {
                found = Some(i);
                break;
            }
            i += 2;
        }
        found?
    } else {
        body.iter().position(|&b| b == 0)?
    };
    if split == 0 {
        return None;
    }
    let val_start = split + if is_utf16 { 2 } else { 1 };
    if val_start >= body.len() {
        return None;
    }
    let desc_bytes = &body[..split];
    let val_bytes = &body[val_start..];
    let (desc_raw, val_raw) = if is_utf16 {
        let (ds, d_ord) = resolve_utf16_slice(desc_bytes, encoding, None);
        if ds.is_empty() {
            return None;
        }
        let (vs, v_ord) = resolve_utf16_slice(val_bytes, encoding, Some(d_ord));
        if vs.is_empty() {
            return None;
        }
        (decode_utf16_bytes(ds, d_ord), decode_utf16_bytes(vs, v_ord))
    } else if encoding == 0 {
        (decode_latin1(desc_bytes), decode_latin1(val_bytes))
    } else {
        (
            String::from_utf8_lossy(desc_bytes).into_owned(),
            String::from_utf8_lossy(val_bytes).into_owned(),
        )
    };
    let desc = trim_nul_ws(&desc_raw);
    let value = trim_nul_ws(&val_raw);
    if desc.is_empty() || value.is_empty() {
        None
    } else {
        Some((desc.to_string(), value.to_string()))
    }
}

pub fn parse_id3v2_body(body: &[u8], major_version: u8, flags: u8) -> Option<FastTags> {
    let owned;
    let effective_body: &[u8] = if major_version == 3 && (flags & 0x80) != 0 {
        owned = deunsynchronise(body);
        &owned
    } else {
        body
    };
    let effective_flags = if major_version == 3 {
        flags & !0x80
    } else {
        flags
    };
    let mut offset = 0usize;
    let limit = effective_body.len();
    if (effective_flags & 0x40) != 0 && offset + 4 <= limit {
        let ext_size = if major_version == 4 {
            syncsafe32(&effective_body[offset..offset + 4])
        } else {
            u32::from_be_bytes([
                effective_body[offset],
                effective_body[offset + 1],
                effective_body[offset + 2],
                effective_body[offset + 3],
            ]) as usize
        };
        let ext_skip = if major_version == 4 {
            ext_size
        } else {
            ext_size.checked_add(4)?
        };
        if ext_skip == 0 || ext_skip > limit - offset {
            return None;
        }
        offset += ext_skip;
    }

    let mut acc = Id3TagAccumulator::default();
    if major_version == 2 {
        while offset + 6 <= limit {
            if effective_body[offset] == 0 {
                break;
            }
            let frame_id = decode_latin1(&effective_body[offset..offset + 3]);
            let frame_size = ((effective_body[offset + 3] as usize) << 16)
                | ((effective_body[offset + 4] as usize) << 8)
                | (effective_body[offset + 5] as usize);
            offset += 6;
            if frame_size == 0 || frame_size > limit - offset {
                break;
            }
            acc.apply_v22_frame(&frame_id, &effective_body[offset..offset + frame_size]);
            offset += frame_size;
        }
    } else {
        while offset + 10 <= limit {
            if effective_body[offset] == 0 {
                break;
            }
            let frame_id = decode_latin1(&effective_body[offset..offset + 4]);
            let frame_size = if major_version == 4 {
                syncsafe32(&effective_body[offset + 4..offset + 8])
            } else {
                u32::from_be_bytes([
                    effective_body[offset + 4],
                    effective_body[offset + 5],
                    effective_body[offset + 6],
                    effective_body[offset + 7],
                ]) as usize
            };
            let frame_flags2 = effective_body[offset + 9];
            offset += 10;
            if frame_size == 0 || frame_size > limit - offset {
                break;
            }
            if let Some(norm) = normalize_id3_frame_payload(
                &effective_body[offset..offset + frame_size],
                major_version,
                effective_flags,
                frame_flags2,
            ) {
                acc.apply_v23_frame(&frame_id, &norm);
            }
            offset += frame_size;
        }
    }
    acc.into_fast_tags()
}

/// Seek-backed ID3v2 parser for WAV/AIFF/DSF/DFF/MP3 chunks.
/// Reads only text/ReplayGain frame payloads (<= 64 KB) and seeks directly past `APIC`/binary frames.
pub fn read_id3v2_from_seekable<R: Read + Seek>(
    reader: &mut R,
    start_pos: u64,
    chunk_size: u64,
) -> Option<FastTags> {
    if chunk_size < 10 {
        return None;
    }
    reader.seek(SeekFrom::Start(start_pos)).ok()?;
    let header: [u8; 10] = read_exact_arr(reader)?;
    if &header[0..3] != b"ID3" {
        return None;
    }
    let major_version = header[3];
    if !(2..=4).contains(&major_version) {
        return None;
    }
    let flags = header[5];
    let tag_size = syncsafe32(&header[6..10]) as u64;
    if tag_size == 0 {
        return None;
    }
    let body_start = start_pos.checked_add(10)?;
    let available = chunk_size.saturating_sub(10);
    let body_end = body_start.checked_add(tag_size.min(available))?;
    if body_end <= body_start {
        return None;
    }
    if major_version == 3 && (flags & 0x80) != 0 {
        let body_len = (body_end - body_start).min(MAX_HEADER_BYTES as u64) as usize;
        if body_len == 0 {
            return None;
        }
        reader.seek(SeekFrom::Start(body_start)).ok()?;
        let body = read_exact_vec(reader, body_len)?;
        return parse_id3v2_body(&body, major_version, flags);
    }

    let mut pos = body_start;
    if (flags & 0x40) != 0 && pos + 4 <= body_end {
        reader.seek(SeekFrom::Start(pos)).ok()?;
        let ext_buf: [u8; 4] = read_exact_arr(reader)?;
        let ext_size = if major_version == 4 {
            syncsafe32(&ext_buf) as u64
        } else {
            u32::from_be_bytes(ext_buf) as u64
        };
        let ext_skip = if major_version == 4 {
            ext_size
        } else {
            ext_size.checked_add(4)?
        };
        if ext_skip == 0 || ext_skip > body_end - pos {
            return None;
        }
        pos += ext_skip;
    }

    let mut acc = Id3TagAccumulator::default();
    let mut frames = 0usize;
    if major_version == 2 {
        while pos + 6 <= body_end && frames < MAX_ID3_FRAMES {
            frames += 1;
            reader.seek(SeekFrom::Start(pos)).ok()?;
            let fh: [u8; 6] = read_exact_arr(reader)?;
            if fh[0] == 0 {
                break;
            }
            let frame_id = decode_latin1(&fh[0..3]);
            let frame_size =
                ((fh[3] as usize) << 16) | ((fh[4] as usize) << 8) | (fh[5] as usize);
            pos += 6;
            if frame_size == 0 || (frame_size as u64) > body_end - pos {
                break;
            }
            if frame_size <= MAX_ID3_TEXT_FRAME_BYTES && is_v22_text_frame(&frame_id) {
                let data = read_exact_vec(reader, frame_size)?;
                acc.apply_v22_frame(&frame_id, &data);
            }
            pos += frame_size as u64;
        }
    } else {
        while pos + 10 <= body_end && frames < MAX_ID3_FRAMES {
            frames += 1;
            reader.seek(SeekFrom::Start(pos)).ok()?;
            let fh: [u8; 10] = read_exact_arr(reader)?;
            if fh[0] == 0 {
                break;
            }
            let frame_id = decode_latin1(&fh[0..4]);
            let frame_size = if major_version == 4 {
                syncsafe32(&fh[4..8])
            } else {
                u32::from_be_bytes([fh[4], fh[5], fh[6], fh[7]]) as usize
            };
            let frame_flags2 = fh[9];
            pos += 10;
            if frame_size == 0 || (frame_size as u64) > body_end - pos {
                break;
            }
            if frame_size <= MAX_ID3_TEXT_FRAME_BYTES && is_v23_text_frame(&frame_id) {
                let data = read_exact_vec(reader, frame_size)?;
                if let Some(norm) =
                    normalize_id3_frame_payload(&data, major_version, flags, frame_flags2)
                {
                    acc.apply_v23_frame(&frame_id, &norm);
                }
            }
            pos += frame_size as u64;
        }
    }
    acc.into_fast_tags()
}

fn mpeg_bitrate_kbps(version_bits: u8, layer_bits: u8, idx: usize) -> i32 {
    if !(1..=14).contains(&idx) {
        return 0;
    }
    match (version_bits, layer_bits) {
        (3, 3) => MPEG1_L1_BITRATES[idx],
        (3, 2) => MPEG1_L2_BITRATES[idx],
        (3, 1) => MPEG1_L3_BITRATES[idx],
        (_, 3) => MPEG2_L1_BITRATES[idx],
        _ => MPEG2_L23_BITRATES[idx],
    }
}

pub fn parse_mpeg_frame_header(buf: &[u8]) -> Option<(i32, i32)> {
    let mut first_candidate: Option<(i32, i32)> = None;
    let mut i = 0usize;
    while i + 4 <= buf.len() {
        if buf[i] == 0xFF && (buf[i + 1] & 0xE0) == 0xE0 {
            let b1 = buf[i + 1];
            let b2 = buf[i + 2];
            let b3 = buf[i + 3];
            let version_bits = (b1 >> 3) & 0x03;
            let layer_bits = (b1 >> 1) & 0x03;
            let bitrate_idx = ((b2 >> 4) & 0x0F) as usize;
            let sr_idx = ((b2 >> 2) & 0x03) as usize;
            let padding = ((b2 >> 1) & 0x01) as i32;
            if version_bits != 1 && layer_bits != 0 && (1..=14).contains(&bitrate_idx) && sr_idx <= 2
            {
                let sample_rate = match version_bits {
                    3 => MPEG1_SAMPLE_RATES[sr_idx],
                    2 => MPEG2_SAMPLE_RATES[sr_idx],
                    _ => MPEG25_SAMPLE_RATES[sr_idx],
                };
                let channels = if ((b3 >> 6) & 0x03) == 3 { 1 } else { 2 };
                let bitrate_kbps = mpeg_bitrate_kbps(version_bits, layer_bits, bitrate_idx);
                if bitrate_kbps > 0 {
                    let frame_len = match layer_bits {
                        3 => ((12 * bitrate_kbps * 1000) / sample_rate + padding) * 4,
                        2 => (144 * bitrate_kbps * 1000) / sample_rate + padding,
                        _ => {
                            let mult = if version_bits == 3 { 144 } else { 72 };
                            (mult * bitrate_kbps * 1000) / sample_rate + padding
                        }
                    };
                    if frame_len >= 24 {
                        if first_candidate.is_none() {
                            first_candidate = Some((sample_rate, channels));
                        }
                        let next = i + frame_len as usize;
                        if next + 4 <= buf.len()
                            && buf[next] == 0xFF
                            && (buf[next + 1] & 0xE0) == 0xE0
                        {
                            let nb1 = buf[next + 1];
                            let nb2 = buf[next + 2];
                            let n_ver = (nb1 >> 3) & 0x03;
                            let n_layer = (nb1 >> 1) & 0x03;
                            let n_br = (nb2 >> 4) & 0x0F;
                            let n_sr = ((nb2 >> 2) & 0x03) as usize;
                            if n_ver == version_bits
                                && n_layer == layer_bits
                                && n_sr == sr_idx
                                && (1..=14).contains(&n_br)
                            {
                                return Some((sample_rate, channels));
                            }
                        }
                    }
                }
            }
        }
        i += 1;
    }
    first_candidate
}

pub fn read_id3v2_stream<R: Read>(reader: &mut R, max_bytes: usize) -> Option<FastTags> {
    let header: [u8; 10] = read_exact_arr(reader)?;
    if &header[0..3] != b"ID3" {
        return None;
    }
    let major_version = header[3];
    if !(2..=4).contains(&major_version) {
        return None;
    }
    let flags = header[5];
    let tag_size = syncsafe32(&header[6..10]);
    if tag_size == 0 {
        return None;
    }
    let read_limit = tag_size.min(max_bytes);
    let body = read_exact_vec(reader, read_limit)?;
    parse_id3v2_body(&body, major_version, flags)
}

pub fn read_mp3_seekable<R: Read + Seek>(reader: &mut R) -> Option<FastTags> {
    let file_len = reader.seek(SeekFrom::End(0)).ok()?;
    if file_len < 4 {
        return None;
    }
    reader.seek(SeekFrom::Start(0)).ok()?;
    let head = read_up_to(reader, 10);
    let mut id3_tags: Option<FastTags> = None;
    let mut audio_start = 0u64;

    if head.len() >= 10 && &head[0..3] == b"ID3" {
        let major_version = head[3];
        let flags = head[5];
        let tag_size = syncsafe32(&head[6..10]) as u64;
        if (2..=4).contains(&major_version) && tag_size > 0 {
            id3_tags = read_id3v2_from_seekable(reader, 0, file_len);
            let footer_bytes = if major_version == 4 && (flags & 0x10) != 0 {
                10u64
            } else {
                0u64
            };
            audio_start = (10u64)
                .saturating_add(tag_size)
                .saturating_add(footer_bytes)
                .min(file_len);
        }
    }

    let mpeg = if audio_start + 4 <= file_len {
        reader.seek(SeekFrom::Start(audio_start)).ok()?;
        let scan_len = (file_len - audio_start).min(16 * 1024) as usize;
        let scan_buf = read_up_to(reader, scan_len);
        parse_mpeg_frame_header(&scan_buf)
    } else {
        None
    };

    if id3_tags.is_none() && mpeg.is_none() {
        return None;
    }
    let has_meta = id3_tags.is_some();
    let mut out = id3_tags.unwrap_or_default();
    if let Some((sr, ch)) = mpeg {
        out.sample_rate_hz = out.sample_rate_hz.or(Some(sr));
        out.channels = out.channels.or(Some(ch));
    }
    out.has_metadata_block = has_meta;
    Some(out)
}

pub fn read_mp3_bytes(bytes: &[u8]) -> Option<FastTags> {
    if bytes.len() < 4 {
        return None;
    }
    let mut id3_tags: Option<FastTags> = None;
    let mut audio_start = 0usize;

    if bytes.len() >= 10 && &bytes[0..3] == b"ID3" {
        let major_version = bytes[3];
        let flags = bytes[5];
        let tag_size = syncsafe32(&bytes[6..10]);
        if (2..=4).contains(&major_version) && tag_size > 0 {
            let body_end = (10 + tag_size).min(bytes.len()).min(10 + MAX_HEADER_BYTES);
            if body_end > 10 {
                id3_tags = parse_id3v2_body(&bytes[10..body_end], major_version, flags);
            }
            let footer_bytes = if major_version == 4 && (flags & 0x10) != 0 {
                10
            } else {
                0
            };
            audio_start = (10 + tag_size + footer_bytes).min(bytes.len());
        }
    }

    let mpeg = if audio_start + 4 <= bytes.len() {
        let scan_end = (audio_start + 16 * 1024).min(bytes.len());
        parse_mpeg_frame_header(&bytes[audio_start..scan_end])
    } else {
        None
    };

    if id3_tags.is_none() && mpeg.is_none() {
        return None;
    }
    let has_meta = id3_tags.is_some();
    let mut out = id3_tags.unwrap_or_default();
    if let Some((sr, ch)) = mpeg {
        out.sample_rate_hz = out.sample_rate_hz.or(Some(sr));
        out.channels = out.channels.or(Some(ch));
    }
    out.has_metadata_block = has_meta;
    Some(out)
}

pub fn read_id3v2_picture<R: Read>(reader: &mut R, max_bytes: usize) -> Option<Vec<u8>> {
    let header: [u8; 10] = read_exact_arr(reader)?;
    if &header[0..3] != b"ID3" {
        return None;
    }
    let major_version = header[3];
    if major_version != 3 && major_version != 4 {
        return None;
    }
    let flags = header[5];
    let tag_size = syncsafe32(&header[6..10]);
    if tag_size == 0 || tag_size > max_bytes.saturating_add(512 * 1024) {
        return None;
    }

    let mut remaining = tag_size;
    if (flags & 0x40) != 0 && remaining >= 4 {
        let ext: [u8; 4] = read_exact_arr(reader)?;
        let ext_size = if major_version == 4 {
            syncsafe32(&ext)
        } else {
            u32::from_be_bytes(ext) as usize
        };
        let skip_bytes = if major_version == 4 {
            ext_size.saturating_sub(4)
        } else {
            ext_size
        };
        if skip_bytes > 0 && !skip_exact(reader, skip_bytes as u64) {
            return None;
        }
        remaining = remaining.saturating_sub(4 + skip_bytes);
    }

    while remaining >= 10 {
        let fh: [u8; 10] = read_exact_arr(reader)?;
        remaining -= 10;
        if fh[0] == 0 {
            return None;
        }
        let frame_size = if major_version == 4 {
            syncsafe32(&fh[4..8])
        } else {
            u32::from_be_bytes([fh[4], fh[5], fh[6], fh[7]]) as usize
        };
        if frame_size == 0 || frame_size > remaining {
            return None;
        }
        if &fh[0..4] == b"APIC" && frame_size >= 16 && frame_size <= max_bytes {
            let payload = read_exact_vec(reader, frame_size)?;
            let encoding = payload[0];
            let mut pos = 1usize;
            while pos < payload.len() && payload[pos] != 0 {
                pos += 1;
            }
            if pos + 2 >= payload.len() {
                return None;
            }
            pos += 2; // NUL + picture type byte
            if encoding == 1 || encoding == 2 {
                while pos + 1 < payload.len() {
                    if payload[pos] == 0 && payload[pos + 1] == 0 {
                        pos += 2;
                        break;
                    }
                    pos += 2;
                }
            } else {
                while pos < payload.len() {
                    if payload[pos] == 0 {
                        pos += 1;
                        break;
                    }
                    pos += 1;
                }
            }
            if pos < payload.len() {
                return Some(payload[pos..].to_vec());
            }
            return None;
        } else {
            if !skip_exact(reader, frame_size as u64) {
                return None;
            }
            remaining -= frame_size;
        }
    }
    None
}

// ── Streaming ID3v2 Writer ───────────────────────────────────────────────────

struct PreservedFrame {
    id: [u8; 4],
    flags: [u8; 2],
    payload: Vec<u8>,
}

fn is_replaced_frame(id: &str, tags: &EditableTags, preserve_blank: bool) -> bool {
    if !preserve_blank {
        return matches!(
            id,
            "TIT2" | "TPE1" | "TALB" | "TPE2" | "TRCK" | "TPOS" | "TCON" | "TYER" | "TDRC"
        );
    }
    match id {
        "TIT2" => !tags.title.trim().is_empty(),
        "TPE1" => !tags.artist.trim().is_empty(),
        "TALB" => !tags.album.trim().is_empty(),
        "TPE2" => !tags.album_artist.trim().is_empty(),
        "TRCK" => tags.track_number.is_some(),
        "TPOS" => tags.disc_number.is_some(),
        "TCON" => !tags.genre.trim().is_empty(),
        "TYER" | "TDRC" => !tags.year.trim().is_empty(),
        _ => false,
    }
}

fn upgrade_v22_id(id: &str) -> Option<[u8; 4]> {
    let upgraded: &[u8; 4] = match id {
        "ULT" => b"USLT",
        "COM" => b"COMM",
        "TXX" => b"TXXX",
        "TPB" => b"TPUB",
        "TCM" => b"TCOM",
        "TCR" => b"TCOP",
        "TEN" => b"TENC",
        "TSS" => b"TSSE",
        "WXX" => b"WXXX",
        _ => return None,
    };
    Some(*upgraded)
}

fn upgrade_v22_pic_to_apic(pic: &[u8]) -> Option<Vec<u8>> {
    if pic.len() < 6 {
        return None;
    }
    let encoding = pic[0];
    let fmt = decode_latin1(&pic[1..4]).to_ascii_uppercase();
    let mime: &[u8] = match fmt.as_str() {
        "PNG" => b"image/png",
        _ => b"image/jpeg",
    };
    let mut out = Vec::with_capacity(pic.len() + mime.len() + 2);
    out.push(encoding);
    out.extend_from_slice(mime);
    out.push(0);
    out.extend_from_slice(&pic[4..]);
    Some(out)
}

fn parse_existing_tag_body<R: Read>(
    prefix: &[u8; 10],
    input: &mut R,
    tags: Option<&EditableTags>,
    extras: &ExtraTagPayload,
    out_preserved: &mut Vec<PreservedFrame>,
) -> Option<u8> {
    let major = prefix[3];
    let flags = prefix[5];
    if (flags & 0x80) != 0 || !(2..=4).contains(&major) {
        return None;
    }
    let tag_size = syncsafe32(&prefix[6..10]);
    if tag_size > MAX_METADATA_BYTES {
        return None;
    }
    let tag_body = read_exact_vec(input, tag_size)?;

    let replace_apic = extras.replace_cover
        || extras.cover_art.as_ref().is_some_and(|c| !c.bytes.is_empty());
    let replace_uslt = extras
        .plain_lyrics
        .as_deref()
        .is_some_and(|s| !s.trim().is_empty());
    let clear_year =
        tags.is_some_and(|t| !extras.preserve_blank_tags && t.year.trim().is_empty());

    if major == 2 {
        let mut pos = 0usize;
        while pos + 6 <= tag_body.len() {
            if tag_body[pos] == 0 {
                break;
            }
            let id = decode_latin1(&tag_body[pos..pos + 3]);
            let frame_size = ((tag_body[pos + 3] as usize) << 16)
                | ((tag_body[pos + 4] as usize) << 8)
                | (tag_body[pos + 5] as usize);
            pos += 6;
            if frame_size == 0 || pos + frame_size > tag_body.len() {
                break;
            }
            let payload = &tag_body[pos..pos + frame_size];
            pos += frame_size;
            if id == "PIC" {
                if !replace_apic {
                    if let Some(apic) = upgrade_v22_pic_to_apic(payload) {
                        out_preserved.push(PreservedFrame {
                            id: *b"APIC",
                            flags: [0, 0],
                            payload: apic,
                        });
                    }
                }
            } else if let Some(upgraded) = upgrade_v22_id(&id) {
                if replace_uslt && &upgraded == b"USLT" {
                    continue;
                }
                out_preserved.push(PreservedFrame {
                    id: upgraded,
                    flags: [0, 0],
                    payload: payload.to_vec(),
                });
            }
        }
        return Some(3);
    }

    let mut pos = 0usize;
    if (flags & 0x40) != 0 && tag_body.len() >= 4 {
        pos = if major == 4 {
            syncsafe32(&tag_body[0..4])
        } else {
            4usize.checked_add(u32::from_be_bytes([
                tag_body[0],
                tag_body[1],
                tag_body[2],
                tag_body[3],
            ]) as usize)?
        };
        if pos > tag_body.len() {
            return None;
        }
    }

    while pos + 10 <= tag_body.len() {
        if tag_body[pos] == 0 {
            break;
        }
        let id_bytes = [
            tag_body[pos],
            tag_body[pos + 1],
            tag_body[pos + 2],
            tag_body[pos + 3],
        ];
        let id_str = decode_latin1(&id_bytes);
        let frame_size = if major == 4 {
            syncsafe32(&tag_body[pos + 4..pos + 8])
        } else {
            u32::from_be_bytes([
                tag_body[pos + 4],
                tag_body[pos + 5],
                tag_body[pos + 6],
                tag_body[pos + 7],
            ]) as usize
        };
        let frame_flags = [tag_body[pos + 8], tag_body[pos + 9]];
        pos += 10;
        if pos + frame_size > tag_body.len() {
            break;
        }
        if frame_size == 0 {
            continue;
        }
        let drop_basic = tags.is_some_and(|t| {
            is_replaced_frame(&id_str, t, extras.preserve_blank_tags)
                || (clear_year && matches!(id_str.as_str(), "TDOR" | "TORY"))
        });
        let drop_apic = replace_apic && &id_bytes == b"APIC";
        let drop_uslt = replace_uslt && &id_bytes == b"USLT";
        if !drop_basic && !drop_apic && !drop_uslt {
            out_preserved.push(PreservedFrame {
                id: id_bytes,
                flags: frame_flags,
                payload: tag_body[pos..pos + frame_size].to_vec(),
            });
        }
        pos += frame_size;
    }

    // Skip trailing 10-byte ID3v2.4 `3DI` footer so it never leaks into MPEG/ADTS audio.
    if major == 4 && (flags & 0x10) != 0 {
        let _: [u8; 10] = read_exact_arr(input)?;
    }

    Some(major)
}

fn encode_utf16_be_with_bom(s: &str) -> Vec<u8> {
    let mut out = Vec::with_capacity(2 + s.len() * 2);
    out.push(0xFE);
    out.push(0xFF);
    for u in s.encode_utf16() {
        out.extend_from_slice(&u.to_be_bytes());
    }
    out
}

fn build_id3_tag_bytes(
    target_major: u8,
    tags: Option<&EditableTags>,
    extras: &ExtraTagPayload,
    preserved: &[PreservedFrame],
) -> Vec<u8> {
    let mut frames_out: Vec<u8> = Vec::new();
    let write_frame = |out: &mut Vec<u8>, id: &[u8; 4], flags: [u8; 2], payload: &[u8]| {
        out.extend_from_slice(id);
        let sz = payload.len();
        if target_major == 4 {
            write_syncsafe32(out, sz);
        } else {
            out.extend_from_slice(&(sz as u32).to_be_bytes());
        }
        out.extend_from_slice(&flags);
        out.extend_from_slice(payload);
    };

    let write_text = |out: &mut Vec<u8>, id: &[u8; 4], val: &str| {
        let v = val.trim();
        if v.is_empty() {
            return;
        }
        let mut payload = Vec::new();
        if target_major == 4 {
            payload.push(3); // UTF-8
            payload.extend_from_slice(v.as_bytes());
        } else {
            payload.push(1); // UTF-16 w/ BOM
            payload.extend_from_slice(&encode_utf16_be_with_bom(v));
        }
        write_frame(out, id, [0, 0], &payload);
    };

    if let Some(t) = tags {
        write_text(&mut frames_out, b"TIT2", &t.title);
        write_text(&mut frames_out, b"TPE1", &t.artist);
        write_text(&mut frames_out, b"TALB", &t.album);
        write_text(&mut frames_out, b"TPE2", &t.album_artist);
        if let Some(tr) = t.track_number {
            write_text(&mut frames_out, b"TRCK", &tr.to_string());
        }
        if let Some(dn) = t.disc_number {
            write_text(&mut frames_out, b"TPOS", &dn.to_string());
        }
        write_text(&mut frames_out, b"TCON", &t.genre);
        let year_id = if target_major == 4 { b"TDRC" } else { b"TYER" };
        write_text(&mut frames_out, year_id, &t.year);
    }

    for frame in preserved {
        write_frame(&mut frames_out, &frame.id, frame.flags, &frame.payload);
    }

    if let Some(lyrics) = extras.plain_lyrics.as_deref() {
        if !lyrics.trim().is_empty() {
            let mut uslt = Vec::new();
            if target_major == 4 {
                uslt.push(3);
                uslt.extend_from_slice(b"eng");
                uslt.push(0);
                uslt.extend_from_slice(lyrics.as_bytes());
            } else {
                uslt.push(1);
                uslt.extend_from_slice(b"eng");
                uslt.extend_from_slice(&[0, 0]);
                uslt.extend_from_slice(&encode_utf16_be_with_bom(lyrics));
            }
            write_frame(&mut frames_out, b"USLT", [0, 0], &uslt);
        }
    }

    if let Some(cover) = extras.cover_art.as_ref().filter(|c| !c.bytes.is_empty()) {
        let mime = if cover.mime_type.is_empty() {
            "image/jpeg"
        } else {
            cover.mime_type.as_str()
        };
        let mut apic = Vec::with_capacity(mime.len() + 4 + cover.bytes.len());
        apic.push(0); // ISO-8859-1
        apic.extend_from_slice(mime.as_bytes());
        apic.push(0); // NUL
        apic.push(3); // Cover (front)
        apic.push(0); // empty description NUL
        apic.extend_from_slice(&cover.bytes);
        write_frame(&mut frames_out, b"APIC", [0, 0], &apic);
    }

    let mut out = Vec::with_capacity(10 + frames_out.len());
    out.extend_from_slice(b"ID3");
    out.push(target_major);
    out.push(0);
    out.push(0);
    write_syncsafe32(&mut out, frames_out.len());
    out.extend_from_slice(&frames_out);
    out
}

pub fn rewrite_id3_stream<R: Read, W: Write>(
    input: &mut R,
    output: &mut W,
    tags: Option<&EditableTags>,
    extras: &ExtraTagPayload,
) -> bool {
    let prefix = read_up_to(input, 10);
    let mut pending_prefix: Option<Vec<u8>> = None;
    let mut preserved: Vec<PreservedFrame> = Vec::new();
    let mut target_major = 3u8;

    let has_tag_input = tags.is_some()
        || extras
            .plain_lyrics
            .as_deref()
            .is_some_and(|s| !s.trim().is_empty())
        || extras.cover_art.as_ref().is_some_and(|c| !c.bytes.is_empty());

    if prefix.len() == 10 && &prefix[0..3] == b"ID3" {
        let arr: [u8; 10] = prefix.as_slice().try_into().unwrap();
        let Some(major) = parse_existing_tag_body(&arr, input, tags, extras, &mut preserved) else {
            return false;
        };
        target_major = major;
    } else if !prefix.is_empty() {
        if !has_tag_input && extras.replace_cover {
            // Artwork removal on a tagless MP3: pass through verbatim.
            if output.write_all(&prefix).is_err() {
                return false;
            }
            return copy_to_end(input, output) && output.flush().is_ok();
        }
        pending_prefix = Some(prefix);
    }

    let tag_block = build_id3_tag_bytes(target_major, tags, extras, &preserved);
    if output.write_all(&tag_block).is_err() {
        return false;
    }
    if let Some(p) = pending_prefix {
        if output.write_all(&p).is_err() {
            return false;
        }
    }
    copy_to_end(input, output) && output.flush().is_ok()
}

pub fn rewrite_id3_tag_block(existing_tag: Option<&[u8]>, tags: &EditableTags) -> Option<Vec<u8>> {
    let mut preserved: Vec<PreservedFrame> = Vec::new();
    let mut target_major = 3u8;
    let extras = ExtraTagPayload::default();
    if let Some(existing) = existing_tag {
        if existing.len() >= 10 && &existing[0..3] == b"ID3" {
            let mut cursor = Cursor::new(existing);
            let prefix: [u8; 10] = read_exact_arr(&mut cursor)?;
            target_major =
                parse_existing_tag_body(&prefix, &mut cursor, Some(tags), &extras, &mut preserved)?;
        }
    }
    Some(build_id3_tag_bytes(target_major, Some(tags), &extras, &preserved))
}

