pub mod playlist;
pub mod util;

use std::collections::HashMap;
use std::fs::File;
use std::io::{Read, Seek, SeekFrom};
use std::path::Path;

use lofty::config::WriteOptions;
use lofty::file::{AudioFile, FileType, TaggedFileExt};
use lofty::picture::{MimeType, Picture, PictureType};
use lofty::prelude::{Accessor, ItemKey};
use lofty::probe::Probe;
use lofty::tag::{ItemValue, TagExt};
use serde::{Deserialize, Serialize};
use thiserror::Error;

use crate::util::{
    clean_tag_string, parse_mqa_info, parse_release_date, parse_replay_gain_db,
    parse_replay_gain_peak, parse_year,
};

pub const TAG_SCHEMA_VERSION: i32 = 9;

#[derive(Debug, Error)]
pub enum TagError {
    #[error("io error: {0}")]
    Io(#[from] std::io::Error),
    #[error("lofty error: {0}")]
    Lofty(#[from] lofty::error::LoftyError),
    #[error("unsupported audio format")]
    UnsupportedFormat,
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

/// Reads metadata and audiophile stream specifications from a filesystem path.
pub fn read_tags_from_path<P: AsRef<Path>>(path: P) -> Result<FastTags, TagError> {
    let path = path.as_ref();
    let ext = path
        .extension()
        .and_then(|s| s.to_str())
        .map(|s| s.to_ascii_lowercase())
        .unwrap_or_default();

    // Fast dedicated DSD (DSF/DFF) header reader with malformed-chunk overflow protection.
    if ext == "dsf" {
        if let Ok(dsf) = read_dsf_header(path) {
            return Ok(dsf);
        }
    } else if ext == "dff" {
        if let Ok(dff) = read_dff_header(path) {
            return Ok(dff);
        }
    }

    let probe = Probe::open(path)?;
    let tagged_file = probe.guess_file_type()?.read()?;
    let mut tags = extract_from_tagged_file(&tagged_file, &ext);

    // Inspect MP4/M4A container headers for `vide` tracks and ALAC/FLAC lossless codecs.
    if matches!(ext.as_str(), "mp4" | "m4a" | "m4b" | "alac") {
        if let Ok(info) = probe_mp4_moov_info(path) {
            tags.has_video_track = Some(info.has_video_track);
            if let Some(codec) = info.codec {
                tags.codec = Some(codec);
            }
            if let Some(lossless) = info.is_lossless {
                tags.is_lossless = Some(lossless);
            }
        }
    }

    Ok(tags)
}

fn extract_from_tagged_file(
    tagged_file: &lofty::file::TaggedFile,
    ext: &str,
) -> FastTags {
    let props = tagged_file.properties();
    let file_type = tagged_file.file_type();
    let (codec, is_lossless) = codec_and_lossless(file_type, ext);

    let mut out = FastTags {
        duration_ms: {
            let ms = props.duration().as_millis() as i64;
            (ms > 0).then_some(ms)
        },
        sample_rate_hz: props.sample_rate().map(|v| v as i32).filter(|&v| v > 0),
        bits_per_sample: props.bit_depth().map(|v| v as i32).filter(|&v| v > 0),
        channels: props.channels().map(|v| v as i32).filter(|&v| v > 0),
        codec,
        is_lossless,
        ..Default::default()
    };

    let tag = tagged_file.primary_tag().or_else(|| tagged_file.first_tag());
    let Some(tag) = tag else {
        return out;
    };

    out.has_metadata_block = !tag.is_empty();
    out.title = clean_tag_string(tag.title().as_deref());
    out.artist = clean_tag_string(tag.artist().as_deref());
    out.album = clean_tag_string(tag.album().as_deref());
    out.genre = clean_tag_string(tag.genre().as_deref());
    out.track_number = tag.track().map(|v| v as i32).filter(|&v| v > 0);
    out.disc_number = tag.disk().map(|v| v as i32).filter(|&v| v > 0);

    out.album_artist = clean_tag_string(tag.get_string(&ItemKey::AlbumArtist));
    out.title_sort = clean_tag_string(tag.get_string(&ItemKey::TrackTitleSortOrder));
    out.artist_sort = clean_tag_string(tag.get_string(&ItemKey::TrackArtistSortOrder));
    out.album_sort = clean_tag_string(tag.get_string(&ItemKey::AlbumTitleSortOrder));
    out.album_artist_sort = clean_tag_string(tag.get_string(&ItemKey::AlbumArtistSortOrder));

    let raw_date = tag
        .get_string(&ItemKey::RecordingDate)
        .or_else(|| tag.get_string(&ItemKey::ReleaseDate))
        .or_else(|| tag.get_string(&ItemKey::Year));
    out.release_date = parse_release_date(raw_date);
    out.year = tag
        .year()
        .map(|y| y as i32)
        .filter(|y| (1000..=2999).contains(y))
        .or_else(|| parse_year(raw_date));

    out.replay_gain_track_db = parse_replay_gain_db(tag.get_string(&ItemKey::ReplayGainTrackGain));
    out.replay_gain_album_db = parse_replay_gain_db(tag.get_string(&ItemKey::ReplayGainAlbumGain));
    out.replay_gain_track_peak =
        parse_replay_gain_peak(tag.get_string(&ItemKey::ReplayGainTrackPeak));
    out.replay_gain_album_peak =
        parse_replay_gain_peak(tag.get_string(&ItemKey::ReplayGainAlbumPeak));

    // Collect custom Vorbis/TXXX comment pairs for MQA detection.
    let mut upper_comments: HashMap<String, String> = HashMap::new();
    for item in tag.items() {
        if let ItemValue::Text(val) = item.value() {
            match item.key() {
                ItemKey::EncoderSettings | ItemKey::EncoderSoftware => {
                    upper_comments.insert("ENCODER".to_string(), val.clone());
                }
                ItemKey::Unknown(k) => {
                    upper_comments.insert(k.to_ascii_uppercase(), val.clone());
                }
                _ => {}
            }
        }
    }
    let (is_mqa, mqa_rate) = parse_mqa_info(&upper_comments);
    out.is_mqa = is_mqa;
    out.mqa_original_sample_rate_hz = mqa_rate;

    out
}

fn codec_and_lossless(ft: FileType, ext: &str) -> (Option<String>, Option<bool>) {
    match ft {
        FileType::Flac => (Some("FLAC".to_string()), Some(true)),
        FileType::Mpeg => (Some("MP3".to_string()), Some(false)),
        FileType::Opus => (Some("OPUS".to_string()), Some(false)),
        FileType::Vorbis => (Some("VORBIS".to_string()), Some(false)),
        FileType::Wav => (Some("PCM".to_string()), Some(true)),
        FileType::Aiff => (Some("PCM".to_string()), Some(true)),
        FileType::WavPack => (Some("WAVPACK".to_string()), Some(true)),
        FileType::Ape => (Some("APE".to_string()), Some(true)),
        FileType::Aac => (Some("AAC".to_string()), Some(false)),
        FileType::Mp4 => {
            if ext == "alac" {
                (Some("ALAC".to_string()), Some(true))
            } else {
                (None, None)
            }
        }
        _ => (None, None),
    }
}

/// Safe DSF header parser (`DSD ` + `fmt ` chunks).
fn read_dsf_header(path: &Path) -> Result<FastTags, TagError> {
    let mut f = File::open(path)?;
    let mut head = [0u8; 80];
    f.read_exact(&mut head)?;
    if &head[0..4] != b"DSD " || &head[28..32] != b"fmt " {
        return Err(TagError::UnsupportedFormat);
    }
    let channels = u32::from_le_bytes([head[52], head[53], head[54], head[55]]) as i32;
    let sample_rate = u32::from_le_bytes([head[56], head[57], head[58], head[59]]) as i32;
    let sample_count = u64::from_le_bytes([
        head[64], head[65], head[66], head[67], head[68], head[69], head[70], head[71],
    ]);
    let metadata_offset = u64::from_le_bytes([
        head[20], head[21], head[22], head[23], head[24], head[25], head[26], head[27],
    ]);
    let duration_ms = if sample_rate > 0 && sample_count > 0 {
        Some(((sample_count as u128 * 1000) / sample_rate as u128) as i64)
    } else {
        None
    };

    // DSF audio is always 1-bit DSD even when header bits_per_sample stores 8 (bit-order flag).
    let mut out = FastTags {
        duration_ms,
        sample_rate_hz: (sample_rate > 0).then_some(sample_rate),
        bits_per_sample: Some(1),
        channels: (channels > 0).then_some(channels),
        codec: Some("DSD".to_string()),
        is_lossless: Some(true),
        ..Default::default()
    };

    // Read trailing ID3v2 tag when present at metadata_offset.
    let file_len = f.metadata()?.len();
    if metadata_offset >= 80 && metadata_offset + 10 <= file_len {
        let id3_len = (file_len - metadata_offset).min(4 * 1024 * 1024) as usize;
        if f.seek(SeekFrom::Start(metadata_offset)).is_ok() {
            let mut buf = vec![0u8; id3_len];
            if f.read_exact(&mut buf).is_ok() && &buf[0..3] == b"ID3" {
                if let Ok(tagged) = Probe::new(std::io::Cursor::new(buf))
                    .set_file_type(FileType::Mpeg)
                    .read()
                {
                    let meta = extract_from_tagged_file(&tagged, "mp3");
                    out.title = meta.title;
                    out.artist = meta.artist;
                    out.album = meta.album;
                    out.album_artist = meta.album_artist;
                    out.title_sort = meta.title_sort;
                    out.artist_sort = meta.artist_sort;
                    out.album_sort = meta.album_sort;
                    out.album_artist_sort = meta.album_artist_sort;
                    out.track_number = meta.track_number;
                    out.disc_number = meta.disc_number;
                    out.genre = meta.genre;
                    out.year = meta.year;
                    out.release_date = meta.release_date;
                    out.replay_gain_track_db = meta.replay_gain_track_db;
                    out.replay_gain_album_db = meta.replay_gain_album_db;
                    out.replay_gain_track_peak = meta.replay_gain_track_peak;
                    out.replay_gain_album_peak = meta.replay_gain_album_peak;
                    out.has_metadata_block = meta.has_metadata_block;
                }
            }
        }
    }

    Ok(out)
}

/// Safe DSDIFF (`FRM8`...`DSD `) header parser with checked arithmetic against overflowed chunk sizes.
fn read_dff_header(path: &Path) -> Result<FastTags, TagError> {
    let mut f = File::open(path)?;
    let file_len = f.metadata()?.len();
    let mut hdr = [0u8; 16];
    f.read_exact(&mut hdr)?;
    if &hdr[0..4] != b"FRM8" || &hdr[12..16] != b"DSD " {
        return Err(TagError::UnsupportedFormat);
    }

    let mut sample_rate: Option<i32> = None;
    let mut channels: Option<i32> = None;
    let mut pos: u64 = 16;
    let mut steps = 0usize;

    while pos + 12 <= file_len && steps < 64 {
        steps += 1;
        f.seek(SeekFrom::Start(pos))?;
        let mut ch = [0u8; 12];
        if f.read_exact(&mut ch).is_err() {
            break;
        }
        let id = &ch[0..4];
        let size = u64::from_be_bytes([ch[4], ch[5], ch[6], ch[7], ch[8], ch[9], ch[10], ch[11]]);
        let Some(data_end) = pos.checked_add(12).and_then(|v| v.checked_add(size)) else {
            break; // Overflow protection against malformed subchunks.
        };
        if data_end > file_len {
            break;
        }
        if id == b"PROP" && size >= 4 {
            let mut prop_type = [0u8; 4];
            if f.read_exact(&mut prop_type).is_ok() && &prop_type == b"SND " {
                let mut sub = pos + 16;
                let mut sub_steps = 0usize;
                while sub + 12 <= data_end && sub_steps < 32 {
                    sub_steps += 1;
                    f.seek(SeekFrom::Start(sub))?;
                    let mut sc = [0u8; 12];
                    if f.read_exact(&mut sc).is_err() {
                        break;
                    }
                    let sid = &sc[0..4];
                    let ssize = u64::from_be_bytes([
                        sc[4], sc[5], sc[6], sc[7], sc[8], sc[9], sc[10], sc[11],
                    ]);
                    let Some(next_sub) = sub
                        .checked_add(12)
                        .and_then(|v| v.checked_add(ssize))
                        .and_then(|v| v.checked_add(ssize & 1))
                    else {
                        break;
                    };
                    if next_sub > data_end {
                        break;
                    }
                    if sid == b"FS  " && ssize >= 4 {
                        let mut b = [0u8; 4];
                        if f.read_exact(&mut b).is_ok() {
                            let sr = u32::from_be_bytes(b) as i32;
                            if sr > 0 {
                                sample_rate = Some(sr);
                            }
                        }
                    } else if sid == b"CHNL" && ssize >= 2 {
                        let mut b = [0u8; 2];
                        if f.read_exact(&mut b).is_ok() {
                            let ch_cnt = u16::from_be_bytes(b) as i32;
                            if ch_cnt > 0 {
                                channels = Some(ch_cnt);
                            }
                        }
                    }
                    sub = next_sub;
                }
            }
            break;
        }
        let Some(next_pos) = data_end.checked_add(size & 1) else {
            break;
        };
        pos = next_pos;
    }

    Ok(FastTags {
        sample_rate_hz: sample_rate,
        bits_per_sample: Some(1),
        channels,
        codec: Some("DSD".to_string()),
        is_lossless: Some(true),
        ..Default::default()
    })
}

struct Mp4MoovInfo {
    has_video_track: bool,
    codec: Option<String>,
    is_lossless: Option<bool>,
}

/// Scans MP4 `moov` strictly via `trak/mdia/hdlr` and `trak/mdia/minf/stbl/stsd`
/// so tag text inside `udta/meta/ilst` (e.g. "Palace" containing "alac") never triggers false matches.
fn mp4_boxes(mut b: &[u8]) -> impl Iterator<Item = (&[u8], &[u8])> {
    std::iter::from_fn(move || {
        if b.len() < 8 {
            return None;
        }
        let mut size = u32::from_be_bytes([b[0], b[1], b[2], b[3]]) as usize;
        let mut hdr = 8usize;
        if size == 1 {
            if b.len() < 16 {
                return None;
            }
            size = u64::from_be_bytes([
                b[8], b[9], b[10], b[11], b[12], b[13], b[14], b[15],
            ]) as usize;
            hdr = 16;
        } else if size == 0 {
            size = b.len();
        }
        if size < hdr || size > b.len() {
            return None;
        }
        let (cur, rest) = b.split_at(size);
        b = rest;
        Some((&cur[4..8], &cur[hdr..]))
    })
}

fn mp4_child<'a>(b: &'a [u8], name: &[u8]) -> Option<&'a [u8]> {
    mp4_boxes(b).find(|(n, _)| *n == name).map(|(_, p)| p)
}

fn parse_mp4_moov_bytes(buf: &[u8]) -> Mp4MoovInfo {
    let mut has_video_track = false;
    let mut has_alac = false;
    let mut has_flac = false;
    let mut has_aac = false;

    for (name, trak) in mp4_boxes(buf) {
        if name != b"trak" {
            continue;
        }
        let Some(mdia) = mp4_child(trak, b"mdia") else {
            continue;
        };
        if let Some(hdlr) = mp4_child(mdia, b"hdlr") {
            // hdlr payload: 4B version/flags + 4B pre_defined + 4B handler_type
            if hdlr.get(8..12) == Some(b"vide") {
                has_video_track = true;
            }
        }
        if let Some(stsd) = mp4_child(mdia, b"minf")
            .and_then(|minf| mp4_child(minf, b"stbl"))
            .and_then(|stbl| mp4_child(stbl, b"stsd"))
        {
            if let Some(entries) = stsd.get(8..) {
                for (entry_name, _) in mp4_boxes(entries) {
                    match entry_name {
                        b"alac" => has_alac = true,
                        b"fLaC" => has_flac = true,
                        b"mp4a" => has_aac = true,
                        _ => {}
                    }
                }
            }
        }
    }

    let (codec, is_lossless) = if has_alac {
        (Some("ALAC".to_string()), Some(true))
    } else if has_flac {
        (Some("FLAC".to_string()), Some(true))
    } else if has_aac {
        (Some("AAC".to_string()), Some(false))
    } else {
        (None, None)
    };
    Mp4MoovInfo {
        has_video_track,
        codec,
        is_lossless,
    }
}

fn probe_mp4_moov_info(path: &Path) -> Result<Mp4MoovInfo, TagError> {
    let mut f = File::open(path)?;
    let len = f.metadata()?.len();
    let mut pos = 0u64;
    let mut steps = 0usize;

    while pos + 8 <= len && steps < 128 {
        steps += 1;
        f.seek(SeekFrom::Start(pos))?;
        let mut hdr = [0u8; 8];
        if f.read_exact(&mut hdr).is_err() {
            break;
        }
        let mut box_size = u32::from_be_bytes([hdr[0], hdr[1], hdr[2], hdr[3]]) as u64;
        let box_type = &hdr[4..8];
        let mut header_len = 8u64;
        if box_size == 1 && pos + 16 <= len {
            let mut ext = [0u8; 8];
            f.read_exact(&mut ext)?;
            box_size = u64::from_be_bytes(ext);
            header_len = 16;
        } else if box_size == 0 {
            box_size = len - pos;
        }
        if box_size < header_len || pos.checked_add(box_size).is_none_or(|e| e > len) {
            break;
        }
        if box_type == b"moov" {
            let payload_len = (box_size - header_len).min(4 * 1024 * 1024) as usize;
            let mut buf = vec![0u8; payload_len];
            f.read_exact(&mut buf)?;
            return Ok(parse_mp4_moov_bytes(&buf));
        }
        pos += box_size;
    }
    Ok(Mp4MoovInfo {
        has_video_track: false,
        codec: None,
        is_lossless: None,
    })
}

/// Rewrites metadata tags (and optional front cover art) cleanly using `lofty`.
pub fn write_tags_to_path<P: AsRef<Path>>(
    path: P,
    tags: &EditableTags,
    cover_bytes: Option<&[u8]>,
    cover_mime: Option<&str>,
    replace_cover: bool,
) -> Result<(), TagError> {
    let path = path.as_ref();
    let mut tagged_file = Probe::open(path)?.guess_file_type()?.read()?;
    let tag_type = tagged_file.primary_tag_type();
    if tagged_file.tag(tag_type).is_none() {
        tagged_file.insert_tag(lofty::tag::Tag::new(tag_type));
    }
    let Some(tag) = tagged_file.tag_mut(tag_type) else {
        return Err(TagError::UnsupportedFormat);
    };

    if !tags.title.trim().is_empty() {
        tag.set_title(tags.title.trim().to_string());
    }
    if !tags.artist.trim().is_empty() {
        tag.set_artist(tags.artist.trim().to_string());
    }
    if !tags.album.trim().is_empty() {
        tag.set_album(tags.album.trim().to_string());
    } else {
        tag.remove_album();
    }
    if !tags.album_artist.trim().is_empty() {
        tag.insert_text(ItemKey::AlbumArtist, tags.album_artist.trim().to_string());
    } else {
        tag.remove_key(&ItemKey::AlbumArtist);
    }
    if let Some(track) = tags.track_number.filter(|&v| v > 0) {
        tag.set_track(track as u32);
    } else {
        tag.remove_track();
    }
    if let Some(disc) = tags.disc_number.filter(|&v| v > 0) {
        tag.set_disk(disc as u32);
    } else {
        tag.remove_disk();
    }
    if !tags.genre.trim().is_empty() {
        tag.set_genre(tags.genre.trim().to_string());
    } else {
        tag.remove_genre();
    }
    if let Some(y) = parse_year(Some(&tags.year)) {
        tag.set_year(y as u32);
    } else {
        tag.remove_year();
    }

    if replace_cover || cover_bytes.is_some_and(|b| !b.is_empty()) {
        tag.remove_picture_type(PictureType::CoverFront);
    }
    if let Some(bytes) = cover_bytes {
        if !bytes.is_empty() {
            let mime = match cover_mime.unwrap_or("image/jpeg").to_ascii_lowercase().as_str() {
                "image/png" => MimeType::Png,
                "image/webp" => MimeType::Unknown("image/webp".to_string()),
                _ => MimeType::Jpeg,
            };
            let pic = Picture::new_unchecked(PictureType::CoverFront, Some(mime), None, bytes.to_vec());
            tag.push_picture(pic);
        }
    }

    tagged_file.save_to_path(path, WriteOptions::default())?;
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
        // FRM8 + size(100) + DSD  + PROP + overflow size u64::MAX
        tmp.write_all(b"FRM8").unwrap();
        tmp.write_all(&100u64.to_be_bytes()).unwrap();
        tmp.write_all(b"DSD ").unwrap();
        tmp.write_all(b"PROP").unwrap();
        tmp.write_all(&u64::MAX.to_be_bytes()).unwrap();
        tmp.flush().unwrap();

        let tags = read_tags_from_path(tmp.path()).unwrap();
        assert_eq!(tags.codec.as_deref(), Some("DSD"));
        assert_eq!(tags.is_lossless, Some(true));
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
        let mp4a_entry = make_box(b"mp4a", &[0u8; 16]);
        let mut stsd_payload = vec![0u8; 8];
        stsd_payload[7] = 1;
        stsd_payload.extend_from_slice(&mp4a_entry);
        let stsd = make_box(b"stsd", &stsd_payload);
        let stbl = make_box(b"stbl", &stsd);
        let minf = make_box(b"minf", &stbl);
        let mdia = make_box(b"mdia", &minf);
        let trak = make_box(b"trak", &mdia);
        let udta = make_box(b"udta", b"Palace - Balaclava");
        let mut moov = Vec::new();
        moov.extend_from_slice(&trak);
        moov.extend_from_slice(&udta);

        let info = parse_mp4_moov_bytes(&moov);
        assert_eq!(info.codec.as_deref(), Some("AAC"));
        assert_eq!(info.is_lossless, Some(false));
        assert!(!info.has_video_track);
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
        assert_eq!(tags.duration_ms, Some(10_000));
        assert_eq!(tags.codec.as_deref(), Some("DSD"));
    }
}
