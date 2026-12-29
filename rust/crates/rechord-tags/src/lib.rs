pub mod ape;
pub mod art;
pub mod dsd;
pub mod flac;
pub mod id3;
pub mod lyrics;
pub mod matroska;
pub mod mp4;
pub mod ogg;
pub mod playlist;
pub mod range_reader;
pub mod riff_aiff;
pub mod util;

use std::fs::File;
use std::io::{BufReader, BufWriter, Cursor, Read, Seek, SeekFrom};
use std::path::Path;

use serde::{Deserialize, Serialize};
use thiserror::Error;

use crate::util::{read_up_to, COPY_BUFFER_BYTES};

pub const TAG_SCHEMA_VERSION: i32 = 10;

#[derive(Debug, Error)]
pub enum TagError {
    #[error("io error: {0}")]
    Io(#[from] std::io::Error),
    #[error("unsupported audio format")]
    UnsupportedFormat,
    #[error("container rewrite rejected")]
    RewriteRejected,
}

#[derive(Debug, Default, Clone, Serialize, Deserialize, PartialEq)]
pub struct FastTags {
    pub title: Option<String>,
    pub artist: Option<String>,
    pub album: Option<String>,
    pub album_artist: Option<String>,
    pub title_sort: Option<String>,
    pub artist_sort: Option<String>,
    pub album_sort: Option<String>,
    pub album_artist_sort: Option<String>,
    pub duration_ms: Option<i64>,
    pub track_number: Option<i32>,
    pub disc_number: Option<i32>,
    pub sample_rate_hz: Option<i32>,
    pub bits_per_sample: Option<i32>,
    pub channels: Option<i32>,
    pub genre: Option<String>,
    pub year: Option<i32>,
    pub release_date: Option<String>,
    pub replay_gain_track_db: Option<f32>,
    pub replay_gain_album_db: Option<f32>,
    pub replay_gain_track_peak: Option<f32>,
    pub replay_gain_album_peak: Option<f32>,
    pub has_metadata_block: bool,
    pub codec: Option<String>,
    pub is_lossless: Option<bool>,
    pub has_video_track: Option<bool>,
    pub is_mqa: bool,
    pub mqa_original_sample_rate_hz: Option<i32>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct EditableTags {
    pub title: String,
    pub artist: String,
    pub album: String,
    pub album_artist: String,
    pub track_number: Option<i32>,
    pub disc_number: Option<i32>,
    pub genre: String,
    pub year: String,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CoverArtSpec {
    pub bytes: Vec<u8>,
    pub mime_type: String,
    pub is_png: bool,
    pub width: i32,
    pub height: i32,
}

#[derive(Debug, Default, Clone, PartialEq, Eq)]
pub struct ExtraTagPayload {
    pub plain_lyrics: Option<String>,
    pub word_lyrics: Option<String>,
    pub cover_art: Option<CoverArtSpec>,
    pub replace_cover: bool,
    pub ensure_sidx: bool,
    pub preserve_blank_tags: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum WriteCodec {
    Flac,
    Id3,
    Mp4,
    Ogg,
    Wav,
    Aiff,
    Dsf,
    Dff,
    ApeV2,
    Matroska,
}

pub const SUPPORTED_WRITE_EXTENSIONS: &[&str] = &[
    "flac", "mp3", "m4a", "mp4", "alac", "m4b", "aac", "ogg", "oga", "opus", "wav", "aiff", "aif",
    "aifc", "dsf", "dff", "wv", "ape", "webm", "mka",
];

pub fn supports_write_extension(ext: Option<&str>) -> bool {
    let Some(e) = ext else {
        return false;
    };
    let clean = e.trim().trim_start_matches('.').to_ascii_lowercase();
    SUPPORTED_WRITE_EXTENSIONS.contains(&clean.as_str())
}

pub fn detect_write_codec(header: &[u8], ext_hint: Option<&str>) -> Option<WriteCodec> {
    let ext = ext_hint
        .unwrap_or("")
        .trim()
        .trim_start_matches('.')
        .to_ascii_lowercase();

    if header.len() >= 4 {
        let s0 = &header[0..4];
        if s0 == b"fLaC" {
            return Some(WriteCodec::Flac);
        }
        if s0 == b"OggS" {
            return Some(WriteCodec::Ogg);
        }
        if s0 == b"RIFF" && header.len() >= 12 && &header[8..12] == b"WAVE" {
            return Some(WriteCodec::Wav);
        }
        if s0 == b"FORM"
            && header.len() >= 12
            && (&header[8..12] == b"AIFF" || &header[8..12] == b"AIFC")
        {
            return Some(WriteCodec::Aiff);
        }
        if s0 == b"DSD " {
            return Some(WriteCodec::Dsf);
        }
        if s0 == b"FRM8" && header.len() >= 16 && &header[12..16] == b"DSD " {
            return Some(WriteCodec::Dff);
        }
        if s0 == b"wvpk" || s0 == b"MAC " {
            return Some(WriteCodec::ApeV2);
        }
        if s0 == [0x1A, 0x45, 0xDF, 0xA3] {
            return Some(WriteCodec::Matroska);
        }
        if header.len() >= 8
            && matches!(&header[4..8], b"ftyp" | b"moov" | b"mdat" | b"free")
        {
            return Some(WriteCodec::Mp4);
        }
        if &header[0..3] == b"ID3" && (ext == "mp3" || ext == "aac" || ext.is_empty()) {
            return Some(WriteCodec::Id3);
        }
    }

    match ext.as_str() {
        "flac" => Some(WriteCodec::Flac),
        "mp3" | "aac" => Some(WriteCodec::Id3),
        "m4a" | "mp4" | "alac" | "m4b" => Some(WriteCodec::Mp4),
        "ogg" | "oga" | "opus" => Some(WriteCodec::Ogg),
        "wav" => Some(WriteCodec::Wav),
        "aiff" | "aif" | "aifc" => Some(WriteCodec::Aiff),
        "dsf" => Some(WriteCodec::Dsf),
        "dff" => Some(WriteCodec::Dff),
        "wv" | "ape" => Some(WriteCodec::ApeV2),
        "webm" | "mka" => Some(WriteCodec::Matroska),
        _ => None,
    }
}

/// Reads metadata and audiophile stream specifications from a filesystem path (seek-backed).
pub fn read_tags_from_path<P: AsRef<Path>>(path: P) -> Result<FastTags, TagError> {
    let path = path.as_ref();
    let ext = path
        .extension()
        .and_then(|s| s.to_str())
        .map(|s| s.to_ascii_lowercase())
        .unwrap_or_default();
    let mut file = File::open(path)?;
    read_tags_from_seekable(&mut file, &ext).ok_or(TagError::UnsupportedFormat)
}

/// Reads metadata from any seekable `Read + Seek` handle (used by path and Unix `fd`).
pub fn read_tags_from_seekable<R: Read + Seek>(reader: &mut R, ext: &str) -> Option<FastTags> {
    let ext_low = ext.trim().trim_start_matches('.').to_ascii_lowercase();
    match ext_low.as_str() {
        "flac" => flac::read_flac_seekable(reader),
        "mp3" | "mp2" => id3::read_mp3_seekable(reader),
        "m4a" | "mp4" | "alac" | "m4b" => mp4::read_mp4_seekable(reader),
        "aac" => {
            if let Some(t) = mp4::read_mp4_seekable(reader) {
                Some(t)
            } else {
                let _ = reader.seek(SeekFrom::Start(0));
                id3::read_mp3_seekable(reader)
            }
        }
        "wav" => riff_aiff::read_wav_seekable(reader),
        "aiff" | "aif" | "aifc" => riff_aiff::read_aiff_seekable(reader),
        "dsf" => dsd::read_dsf_seekable(reader),
        "dff" => dsd::read_dff_seekable(reader),
        "wv" | "ape" => ape::read_ape_seekable(reader),
        "ogg" | "oga" | "opus" => {
            let mut br = BufReader::with_capacity(32 * 1024, reader);
            ogg::read_ogg_reader(&mut br)
        }
        "webm" | "mka" => matroska::read_matroska_seekable(reader),
        _ => None,
    }
}

/// Reads metadata from an in-memory byte slice or prefix (SMB, WebDAV, streams, unit tests).
pub fn read_tags_from_bytes(bytes: &[u8], ext: &str, file_size: i64) -> Option<FastTags> {
    let ext_low = ext.trim().trim_start_matches('.').to_ascii_lowercase();
    match ext_low.as_str() {
        "flac" => flac::read_flac_stream(&mut Cursor::new(bytes)),
        "mp3" | "mp2" => id3::read_mp3_bytes(bytes),
        "m4a" | "mp4" | "alac" | "m4b" => mp4::read_mp4_bytes(bytes),
        "aac" => mp4::read_mp4_bytes(bytes).or_else(|| id3::read_mp3_bytes(bytes)),
        "wav" => riff_aiff::read_wav_seekable(&mut Cursor::new(bytes)),
        "aiff" | "aif" | "aifc" => riff_aiff::read_aiff_seekable(&mut Cursor::new(bytes)),
        "dsf" => dsd::read_dsf_bytes(bytes, file_size),
        "dff" => dsd::read_dff_seekable(&mut Cursor::new(bytes)),
        "wv" | "ape" => ape::read_ape_seekable(&mut Cursor::new(bytes)),
        "ogg" | "oga" | "opus" => ogg::read_ogg_reader(&mut Cursor::new(bytes)),
        "webm" | "mka" => matroska::read_matroska_bytes(bytes),
        _ => None,
    }
}

/// Reads metadata directly from an open Unix/Android file descriptor without closing the caller's fd.
#[cfg(unix)]
pub fn read_tags_from_fd(fd: i32, ext: &str, file_size: i64) -> Option<FastTags> {
    use std::os::fd::FromRawFd;
    extern "C" {
        fn dup(oldfd: i32) -> i32;
    }
    if fd < 0 {
        return None;
    }
    let dup_fd = unsafe { dup(fd) };
    if dup_fd < 0 {
        return None;
    }
    let mut file = unsafe { File::from_raw_fd(dup_fd) };
    // Try seekable read first (essential for MP4 trailing moov / FLAC large PICTURE / WAV trailing ID3).
    if file.seek(SeekFrom::Start(0)).is_ok() && file.seek(SeekFrom::End(0)).is_ok() {
        let _ = file.seek(SeekFrom::Start(0));
        return read_tags_from_seekable(&mut file, ext);
    }
    let buf = read_up_to(&mut file, util::MAX_HEADER_BYTES);
    read_tags_from_bytes(&buf, ext, file_size)
}

#[cfg(not(unix))]
pub fn read_tags_from_fd(_fd: i32, _ext: &str, _file_size: i64) -> Option<FastTags> {
    None
}

pub fn read_embedded_picture_from_path<P: AsRef<Path>>(
    path: P,
    max_bytes: usize,
) -> Option<Vec<u8>> {
    let path = path.as_ref();
    let ext = path
        .extension()
        .and_then(|s| s.to_str())
        .map(|s| s.to_ascii_lowercase())
        .unwrap_or_default();
    if ext != "flac" && ext != "mp3" {
        return None;
    }
    let file = File::open(path).ok()?;
    let mut br = BufReader::with_capacity(32 * 1024, file);
    match ext.as_str() {
        "flac" => flac::read_flac_picture(&mut br, max_bytes),
        "mp3" => id3::read_id3v2_picture(&mut br, max_bytes),
        _ => None,
    }
}

pub fn read_embedded_picture_from_bytes(
    bytes: &[u8],
    ext: &str,
    max_bytes: usize,
) -> Option<Vec<u8>> {
    let ext_low = ext.trim().trim_start_matches('.').to_ascii_lowercase();
    let mut cursor = Cursor::new(bytes);
    match ext_low.as_str() {
        "flac" => flac::read_flac_picture(&mut cursor, max_bytes),
        "mp3" => id3::read_id3v2_picture(&mut cursor, max_bytes),
        _ => None,
    }
}

/// Bounded-memory streaming container tag rewriter (64 KB copy buffer).
pub fn rewrite_audio_tags_streaming(
    input_path: &Path,
    output_path: &Path,
    ext_hint: Option<&str>,
    tags: Option<&EditableTags>,
    extras: &ExtraTagPayload,
) -> bool {
    let Ok(mut probe_file) = File::open(input_path) else {
        return false;
    };
    let header = read_up_to(&mut probe_file, 16);
    drop(probe_file);
    let effective_ext = ext_hint.or_else(|| input_path.extension().and_then(|s| s.to_str()));
    let Some(codec) = detect_write_codec(&header, effective_ext) else {
        return false;
    };

    match codec {
        WriteCodec::Flac => {
            let (Ok(in_f), Ok(out_f)) = (File::open(input_path), File::create(output_path)) else {
                return false;
            };
            let mut input = BufReader::with_capacity(COPY_BUFFER_BYTES, in_f);
            let mut output = BufWriter::with_capacity(COPY_BUFFER_BYTES, out_f);
            flac::rewrite_flac_stream(&mut input, &mut output, tags, extras)
        }
        WriteCodec::Id3 => {
            let (Ok(in_f), Ok(out_f)) = (File::open(input_path), File::create(output_path)) else {
                return false;
            };
            let mut input = BufReader::with_capacity(COPY_BUFFER_BYTES, in_f);
            let mut output = BufWriter::with_capacity(COPY_BUFFER_BYTES, out_f);
            id3::rewrite_id3_stream(&mut input, &mut output, tags, extras)
        }
        WriteCodec::Mp4 => mp4::rewrite_mp4_streaming(input_path, output_path, tags, extras),
        WriteCodec::Ogg => {
            let (Ok(in_f), Ok(out_f)) = (File::open(input_path), File::create(output_path)) else {
                return false;
            };
            let mut input = BufReader::with_capacity(COPY_BUFFER_BYTES, in_f);
            let mut output = BufWriter::with_capacity(COPY_BUFFER_BYTES, out_f);
            ogg::rewrite_ogg_stream(&mut input, &mut output, tags, extras)
        }
        WriteCodec::Wav => {
            let Some(t) = tags else { return false };
            riff_aiff::rewrite_wav_streaming(input_path, output_path, t)
        }
        WriteCodec::Aiff => {
            let Some(t) = tags else { return false };
            riff_aiff::rewrite_aiff_streaming(input_path, output_path, t)
        }
        WriteCodec::Dsf => {
            let Some(t) = tags else { return false };
            dsd::rewrite_dsf_streaming(input_path, output_path, t)
        }
        WriteCodec::Dff => {
            let Some(t) = tags else { return false };
            dsd::rewrite_dff_streaming(input_path, output_path, t)
        }
        WriteCodec::ApeV2 => {
            let Some(t) = tags else { return false };
            ape::rewrite_ape_streaming(input_path, output_path, t)
        }
        WriteCodec::Matroska => {
            matroska::rewrite_matroska_streaming(input_path, output_path, tags, extras)
        }
    }
}

/// In-memory byte-slice tag rewriter (used for stream-based unit tests and WebM unknown-size fallback).
pub fn rewrite_audio_tags_bytes(
    bytes: &[u8],
    ext_hint: &str,
    tags: Option<&EditableTags>,
    extras: &ExtraTagPayload,
) -> Option<Vec<u8>> {
    let header_len = bytes.len().min(16);
    let codec = detect_write_codec(&bytes[..header_len], Some(ext_hint))?;
    match codec {
        WriteCodec::Flac => {
            let mut out = Vec::with_capacity(bytes.len() + 512);
            let ok = flac::rewrite_flac_stream(&mut Cursor::new(bytes), &mut out, tags, extras);
            ok.then_some(out)
        }
        WriteCodec::Id3 => {
            let mut out = Vec::with_capacity(bytes.len() + 512);
            let ok = id3::rewrite_id3_stream(&mut Cursor::new(bytes), &mut out, tags, extras);
            ok.then_some(out)
        }
        WriteCodec::Mp4 => mp4::rewrite_mp4_bytes(bytes, tags, extras),
        WriteCodec::Ogg => {
            let mut out = Vec::with_capacity(bytes.len() + 512);
            let ok = ogg::rewrite_ogg_stream(&mut Cursor::new(bytes), &mut out, tags, extras);
            ok.then_some(out)
        }
        WriteCodec::Matroska => matroska::rewrite_matroska_bytes(bytes, tags, extras),
        _ => None,
    }
}

/// Legacy single-path rewrite helper (writes to a sibling temp file then replaces target).
pub fn write_tags_to_path<P: AsRef<Path>>(
    path: P,
    tags: &EditableTags,
    cover_bytes: Option<&[u8]>,
    cover_mime: Option<&str>,
    replace_cover: bool,
) -> Result<(), TagError> {
    let path = path.as_ref();
    let parent = path.parent().unwrap_or_else(|| Path::new("."));
    let tmp = tempfile::Builder::new()
        .prefix(".rechord-tag-")
        .tempfile_in(parent)?;
    let cover_art = cover_bytes
        .filter(|b| !b.is_empty())
        .map(|b| {
            let mime = cover_mime.unwrap_or("image/jpeg").to_string();
            let is_png = mime.eq_ignore_ascii_case("image/png");
            CoverArtSpec {
                bytes: b.to_vec(),
                mime_type: mime,
                is_png,
                width: 0,
                height: 0,
            }
        });
    let extras = ExtraTagPayload {
        cover_art,
        replace_cover,
        ..Default::default()
    };
    let ext = path.extension().and_then(|s| s.to_str());
    if !rewrite_audio_tags_streaming(path, tmp.path(), ext, Some(tags), &extras) {
        return Err(TagError::RewriteRejected);
    }
    tmp.persist(path).map_err(|e| TagError::Io(e.error))?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;
    use tempfile::NamedTempFile;

    #[test]
    fn malformed_dff_with_overflow_subchunk_terminates_safely() {
        let mut tmp = NamedTempFile::with_suffix(".dff").unwrap();
        tmp.write_all(b"FRM8").unwrap();
        tmp.write_all(&100u64.to_be_bytes()).unwrap();
        tmp.write_all(b"DSD ").unwrap();
        tmp.write_all(b"PROP").unwrap();
        tmp.write_all(&u64::MAX.to_be_bytes()).unwrap();
        tmp.flush().unwrap();

        // No PROP/DSD data parsed -> returns UnsupportedFormat (None), never panics or OOMs.
        let res = read_tags_from_path(tmp.path());
        assert!(res.is_err() || res.unwrap().bits_per_sample == Some(1));
    }

    #[test]
    fn dsf_header_extracts_dsd64_specs() {
        let mut tmp = NamedTempFile::with_suffix(".dsf").unwrap();
        let mut head = [0u8; 80];
        head[0..4].copy_from_slice(b"DSD ");
        head[28..32].copy_from_slice(b"fmt ");
        head[52..56].copy_from_slice(&2u32.to_le_bytes()); // stereo
        head[56..60].copy_from_slice(&2_822_400u32.to_le_bytes()); // DSD64
        head[60..64].copy_from_slice(&1u32.to_le_bytes()); // 1-bit
        head[64..72].copy_from_slice(&(2_822_400u64 * 10).to_le_bytes()); // 10s
        tmp.write_all(&head).unwrap();
        tmp.flush().unwrap();

        let tags = read_tags_from_path(tmp.path()).unwrap();
        assert_eq!(tags.sample_rate_hz, Some(2_822_400));
        assert_eq!(tags.channels, Some(2));
        assert_eq!(tags.bits_per_sample, Some(1));
        assert_eq!(tags.duration_ms, Some(10_000));
    }

    #[test]
    fn mp4_stsd_parser_does_not_misclassify_palace_aac_as_alac() {
        fn make_box(name: &[u8; 4], payload: &[u8]) -> Vec<u8> {
            let mut out = Vec::with_capacity(8 + payload.len());
            out.extend_from_slice(&((8 + payload.len()) as u32).to_be_bytes());
            out.extend_from_slice(name);
            out.extend_from_slice(payload);
            out
        }
        let mp4a_entry = make_box(b"mp4a", &[0u8; 28]);
        let mut stsd_payload = vec![0u8; 8];
        stsd_payload[7] = 1;
        stsd_payload.extend_from_slice(&mp4a_entry);
        let stsd = make_box(b"stsd", &stsd_payload);
        let stbl = make_box(b"stbl", &stsd);
        let minf = make_box(b"minf", &stbl);
        let mdia = make_box(b"mdia", &minf);
        let trak = make_box(b"trak", &mdia);
        let udta = make_box(b"udta", b"Palace - Balaclava");
        let mut moov_body = Vec::new();
        moov_body.extend_from_slice(&trak);
        moov_body.extend_from_slice(&udta);
        let ftyp = make_box(b"ftyp", b"M4A \0\0\0\0");
        let moov = make_box(b"moov", &moov_body);
        let mut file_bytes = ftyp;
        file_bytes.extend_from_slice(&moov);

        let tags = read_tags_from_bytes(&file_bytes, "m4a", file_bytes.len() as i64).unwrap();
        assert_eq!(tags.codec.as_deref(), Some("AAC"));
        assert_eq!(tags.is_lossless, Some(false));
        assert_eq!(tags.has_video_track, Some(false));
    }

    #[test]
    fn malformed_flac_streaminfo_length_does_not_oom() {
        let mut data = Vec::new();
        data.extend_from_slice(b"fLaC");
        // Block 0 (STREAMINFO), length = 0xFFFFFF (16 MB declared, only 34 bytes present)
        data.extend_from_slice(&[0x80, 0xFF, 0xFF, 0xFF]);
        let mut si = [0u8; 34];
        // 44100 Hz, 2ch, 16-bit, 44100 samples = 1000ms
        let sr = 44_100u32;
        si[10] = ((sr >> 12) & 0xFF) as u8;
        si[11] = ((sr >> 4) & 0xFF) as u8;
        si[12] = (((sr & 0x0F) << 4) as u8) | (1 << 1);
        si[13] = 0xF0; // 16-bit (15 = 0x0F)
        si[15] = ((sr >> 16) & 0xFF) as u8;
        si[16] = ((sr >> 8) & 0xFF) as u8;
        si[17] = (sr & 0xFF) as u8;
        data.extend_from_slice(&si);

        let tags = read_tags_from_bytes(&data, "flac", data.len() as i64).unwrap();
        assert_eq!(tags.sample_rate_hz, Some(44_100));
        assert_eq!(tags.duration_ms, Some(1_000));
    }
}
