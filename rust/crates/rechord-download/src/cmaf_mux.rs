//! Streaming CMAF manifest-to-file assemblers for `.flac` and `.m4a`.
//!
//! Sole source of truth replacing `ManifestFile.kt`'s `writeFlac` and `m4a` box stripping.
//! Keeps peak RAM bounded to one segment + 64 KiB by spooling extracted FLAC frames to a
//! temp file in `cache_dir` (auto-deleted on Drop) until the final fragment's sample total
//! is known and written into `STREAMINFO`.

use std::fs::File;
use std::io::{BufReader, BufWriter, Read, Seek, SeekFrom, Write};
use std::path::Path;

use tempfile::NamedTempFile;

use crate::mp4_boxes::{boxes, child, find, read_u32, samples};
use crate::DownloadError;

/// Strips per-segment `styp` and `sidx` boxes from a CMAF `.m4a` fragment, returning
/// the concatenated remaining boxes verbatim.
pub fn strip_m4a_segment(segment: &[u8]) -> Vec<u8> {
    let kept = boxes(segment, 0, segment.len());
    let mut out = Vec::with_capacity(segment.len());
    for b in kept {
        if b.btype != "styp" && b.btype != "sidx" {
            out.extend_from_slice(&segment[b.offset..b.end()]);
        }
    }
    out
}

/// Streaming CMAF-to-native-FLAC assembler.
pub struct CmafFlacAssembler {
    track_id: u64,
    timescale: u64,
    trex_duration: u64,
    trex_size: u64,
    blocks: Vec<(u8, Vec<u8>)>,
    ticks: u64,
    temp_file: Option<NamedTempFile>,
    writer: Option<BufWriter<File>>,
    reader: Option<BufReader<File>>,
    finished: bool,
}

impl CmafFlacAssembler {
    pub fn new(init: &[u8], cache_dir: &Path) -> Result<Self, DownloadError> {
        let trak = find(init, &["moov", "trak"])
            .ok_or_else(|| DownloadError::Invalid("Not an MP4 initialisation segment".into()))?;
        let tkhd = child(init, &trak, "tkhd")
            .ok_or_else(|| DownloadError::Invalid("No track header".into()))?;
        if tkhd.content() >= tkhd.end() {
            return Err(DownloadError::Invalid("No track header".into()));
        }
        let tkhd_ver = init[tkhd.content()];
        let track_id_off = tkhd.content() + if tkhd_ver == 1 { 20 } else { 12 };
        let track_id = read_u32(init, track_id_off)
            .ok_or_else(|| DownloadError::Invalid("No track header".into()))?;

        let mdhd = find(init, &["moov", "trak", "mdia", "mdhd"])
            .ok_or_else(|| DownloadError::Invalid("No media header".into()))?;
        if mdhd.content() >= mdhd.end() {
            return Err(DownloadError::Invalid("No media header".into()));
        }
        let mdhd_ver = init[mdhd.content()];
        let timescale_off = mdhd.content() + if mdhd_ver == 1 { 20 } else { 12 };
        let timescale = read_u32(init, timescale_off)
            .ok_or_else(|| DownloadError::Invalid("No media header".into()))?;

        let stsd = find(init, &["moov", "trak", "mdia", "minf", "stbl", "stsd"])
            .ok_or_else(|| DownloadError::Invalid("No sample description".into()))?;
        let entry = boxes(init, stsd.content().saturating_add(8), stsd.end())
            .into_iter()
            .next();
        let entry = match entry {
            Some(e) if e.btype == "fLaC" => e,
            other => {
                let kind = other.map(|e| e.btype).unwrap_or_else(|| "unknown".into());
                return Err(DownloadError::Invalid(format!(
                    "Stream is {kind}, not FLAC"
                )));
            }
        };

        let dfla = boxes(init, entry.content().saturating_add(28), entry.end())
            .into_iter()
            .find(|b| b.btype == "dfLa")
            .ok_or_else(|| DownloadError::Invalid("FLAC stream has no dfLa".into()))?;
        if dfla.content() + 4 > dfla.end() {
            return Err(DownloadError::Invalid("FLAC stream has no STREAMINFO".into()));
        }
        let blocks = parse_dfla_metadata_blocks(&init[dfla.content() + 4..dfla.end()])?;

        let trex = find(init, &["moov", "mvex", "trex"]);
        let trex_duration = trex
            .as_ref()
            .and_then(|t| read_u32(init, t.content() + 12))
            .unwrap_or(0);
        let trex_size = trex
            .as_ref()
            .and_then(|t| read_u32(init, t.content() + 16))
            .unwrap_or(0);

        let temp = tempfile::Builder::new()
            .prefix("manifest-")
            .suffix(".flac")
            .tempfile_in(cache_dir)?;
        let write_handle = temp.reopen()?;
        Ok(Self {
            track_id,
            timescale,
            trex_duration,
            trex_size,
            blocks,
            ticks: 0,
            temp_file: Some(temp),
            writer: Some(BufWriter::with_capacity(64 * 1024, write_handle)),
            reader: None,
            finished: false,
        })
    }

    pub fn push_segment(&mut self, segment: &[u8]) -> Result<(), DownloadError> {
        if self.finished {
            return Err(DownloadError::Invalid("Assembler already finalized".into()));
        }
        let writer = self
            .writer
            .as_mut()
            .ok_or_else(|| DownloadError::Invalid("Assembler closed".into()))?;
        for moof in boxes(segment, 0, segment.len())
            .into_iter()
            .filter(|b| b.btype == "moof")
        {
            let sample_list =
                samples(segment, &moof, self.track_id, self.trex_duration, self.trex_size)
                    .ok_or_else(|| DownloadError::Invalid("Unreadable FLAC fragment".into()))?;
            for s in sample_list {
                writer.write_all(&segment[s.offset..s.offset + s.size])?;
                self.ticks = self.ticks.saturating_add(s.duration);
            }
        }
        Ok(())
    }

    /// Finalizes the frame spool, computes total samples into `STREAMINFO`, opens the
    /// frames reader at offset 0, and returns the complete native `fLaC` header bytes.
    pub fn finish_header(&mut self) -> Result<Vec<u8>, DownloadError> {
        if self.finished {
            return Err(DownloadError::Invalid("Assembler already finalized".into()));
        }
        if let Some(mut writer) = self.writer.take() {
            writer.flush()?;
        }
        if self.ticks == 0 {
            self.close();
            return Err(DownloadError::Invalid("Manifest held no audio".into()));
        }

        let info = &mut self.blocks[0].1;
        let rate = ((info[10] as u64) << 12)
            | ((info[11] as u64) << 4)
            | (((info[12] as u64) >> 4) & 0x0F);
        let total_samples = if self.timescale > 0 && rate > 0 {
            ((self.ticks as u128) * (rate as u128) / (self.timescale as u128)) as u64
        } else {
            self.ticks
        };
        info[13] = (info[13] & 0xF0) | (((total_samples >> 32) as u8) & 0x0F);
        info[14] = ((total_samples >> 24) & 0xFF) as u8;
        info[15] = ((total_samples >> 16) & 0xFF) as u8;
        info[16] = ((total_samples >> 8) & 0xFF) as u8;
        info[17] = (total_samples & 0xFF) as u8;

        let mut header = Vec::new();
        header.extend_from_slice(b"fLaC");
        let last_idx = self.blocks.len() - 1;
        for (i, (block_type, body)) in self.blocks.iter().enumerate() {
            let last_flag = if i == last_idx { 0x80u8 } else { 0u8 };
            let len = body.len();
            header.push(last_flag | (*block_type & 0x7F));
            header.push(((len >> 16) & 0xFF) as u8);
            header.push(((len >> 8) & 0xFF) as u8);
            header.push((len & 0xFF) as u8);
            header.extend_from_slice(body);
        }

        let temp = self
            .temp_file
            .as_ref()
            .ok_or_else(|| DownloadError::Invalid("Temporary frames file missing".into()))?;
        let mut read_handle = temp.reopen()?;
        read_handle.seek(SeekFrom::Start(0))?;
        self.reader = Some(BufReader::with_capacity(64 * 1024, read_handle));
        self.finished = true;
        Ok(header)
    }

    /// Reads the next chunk of assembled FLAC frame bytes (up to `max_bytes`).
    /// Returns an empty Vec at EOF.
    pub fn read_frames_chunk(&mut self, max_bytes: usize) -> Result<Vec<u8>, DownloadError> {
        let Some(reader) = self.reader.as_mut() else {
            return Ok(Vec::new());
        };
        let cap = max_bytes.clamp(1024, 1024 * 1024);
        let mut buf = vec![0u8; cap];
        let n = reader.read(&mut buf)?;
        buf.truncate(n);
        Ok(buf)
    }

    /// Explicitly closes file handles and deletes the temporary spool file immediately.
    pub fn close(&mut self) {
        self.writer = None;
        self.reader = None;
        self.temp_file = None;
    }
}

fn parse_dfla_metadata_blocks(payload: &[u8]) -> Result<Vec<(u8, Vec<u8>)>, DownloadError> {
    let mut out = Vec::new();
    let mut p = 0usize;
    while p + 4 <= payload.len() {
        let block_type = payload[p] & 0x7F;
        let last = (payload[p] & 0x80) != 0;
        let length = ((payload[p + 1] as usize) << 16)
            | ((payload[p + 2] as usize) << 8)
            | (payload[p + 3] as usize);
        if p + 4 + length > payload.len() {
            break;
        }
        out.push((block_type, payload[p + 4..p + 4 + length].to_vec()));
        p += 4 + length;
        if last {
            break;
        }
    }
    if !out
        .first()
        .is_some_and(|(t, body)| *t == 0 && body.len() == 34)
    {
        return Err(DownloadError::Invalid(
            "FLAC stream has no STREAMINFO".into(),
        ));
    }
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn mk_box(btype: &[u8; 4], parts: &[&[u8]]) -> Vec<u8> {
        let body_len: usize = parts.iter().map(|p| p.len()).sum();
        let mut out = Vec::with_capacity(8 + body_len);
        out.extend_from_slice(&((8 + body_len) as u32).to_be_bytes());
        out.extend_from_slice(btype);
        for p in parts {
            out.extend_from_slice(p);
        }
        out
    }

    fn make_init(entry: &[u8; 4]) -> Vec<u8> {
        let mut si = [0u8; 34];
        si[10] = 0x0A;
        si[11] = 0xC4;
        si[12] = 0x40 | (1 << 1);
        si[13] = 15 << 4;
        let dfla = mk_box(b"dfLa", &[&0u32.to_be_bytes(), &[0x80, 0, 0, 34], &si]);
        let sample_entry = mk_box(entry, &[&[0u8; 28], &dfla]);
        let stsd = mk_box(b"stsd", &[&0u32.to_be_bytes(), &1u32.to_be_bytes(), &sample_entry]);
        let mdhd = mk_box(
            b"mdhd",
            &[
                &0u32.to_be_bytes(),
                &0u32.to_be_bytes(),
                &0u32.to_be_bytes(),
                &44_100u32.to_be_bytes(),
                &0u32.to_be_bytes(),
                &0u32.to_be_bytes(),
            ],
        );
        let tkhd = mk_box(
            b"tkhd",
            &[
                &0u32.to_be_bytes(),
                &0u32.to_be_bytes(),
                &0u32.to_be_bytes(),
                &1u32.to_be_bytes(),
                &0u32.to_be_bytes(),
                &0u32.to_be_bytes(),
            ],
        );
        let trak = mk_box(
            b"trak",
            &[&tkhd, &mk_box(b"mdia", &[&mdhd, &mk_box(b"minf", &[&mk_box(b"stbl", &[&stsd])])])],
        );
        let trex = mk_box(
            b"trex",
            &[
                &0u32.to_be_bytes(),
                &1u32.to_be_bytes(),
                &1u32.to_be_bytes(),
                &0u32.to_be_bytes(),
                &0u32.to_be_bytes(),
                &0u32.to_be_bytes(),
            ],
        );
        let mut out = mk_box(b"ftyp", &[b"iso8"]);
        out.extend_from_slice(&mk_box(b"moov", &[&trak, &mk_box(b"mvex", &[&trex])]));
        out
    }

    fn make_segment(frames: &[Vec<u8>], frame_ticks: u32, decode_time: u32) -> Vec<u8> {
        let tfhd = mk_box(b"tfhd", &[&0x20000u32.to_be_bytes(), &1u32.to_be_bytes()]);
        let tfdt = mk_box(b"tfdt", &[&0u32.to_be_bytes(), &decode_time.to_be_bytes()]);
        let mut entries = Vec::new();
        for f in frames {
            entries.extend_from_slice(&frame_ticks.to_be_bytes());
            entries.extend_from_slice(&(f.len() as u32).to_be_bytes());
        }
        let mk_moof = |off: u32| {
            let trun = mk_box(
                b"trun",
                &[
                    &0x301u32.to_be_bytes(),
                    &(frames.len() as u32).to_be_bytes(),
                    &off.to_be_bytes(),
                    &entries,
                ],
            );
            mk_box(b"moof", &[&mk_box(b"traf", &[&tfhd, &tfdt, &trun])])
        };
        let moof_size = mk_moof(0).len() as u32;
        let moof = mk_moof(moof_size + 8);
        let frame_slices: Vec<&[u8]> = frames.iter().map(Vec::as_slice).collect();
        let mdat = mk_box(b"mdat", &frame_slices);
        let mut seg = mk_box(b"styp", &[b"msdh"]);
        seg.extend_from_slice(&mk_box(b"sidx", &[&[0u8; 32]]));
        seg.extend_from_slice(&moof);
        seg.extend_from_slice(&mdat);
        seg
    }

    #[test]
    fn assembles_native_flac_and_cleans_up_temp_file() {
        let dir = tempfile::tempdir().unwrap();
        let frames: Vec<Vec<u8>> = (0..6)
            .map(|n| (0..100 + n).map(|i| ((n * 7 + i) & 0xFF) as u8).collect())
            .collect();
        let seg1 = make_segment(&frames[0..3], 4096, 0);
        let seg2 = make_segment(&frames[3..6], 4096, 3 * 4096);

        let mut asm = CmafFlacAssembler::new(&make_init(b"fLaC"), dir.path()).unwrap();
        asm.push_segment(&seg1).unwrap();
        asm.push_segment(&seg2).unwrap();
        let mut full = asm.finish_header().unwrap();
        loop {
            let chunk = asm.read_frames_chunk(64 * 1024).unwrap();
            if chunk.is_empty() {
                break;
            }
            full.extend_from_slice(&chunk);
        }
        asm.close();

        assert_eq!(&full[0..4], b"fLaC");
        assert_eq!(full[4], 0x80);
        let info = &full[8..42];
        let total = (((info[13] & 0x0F) as u64) << 32)
            | ((info[14] as u64) << 24)
            | ((info[15] as u64) << 16)
            | ((info[16] as u64) << 8)
            | (info[17] as u64);
        assert_eq!(total, 6 * 4096);
        let expected_frames: Vec<u8> = frames.into_iter().flatten().collect();
        assert_eq!(&full[42..], expected_frames.as_slice());
        assert_eq!(std::fs::read_dir(dir.path()).unwrap().count(), 0);
    }

    #[test]
    fn rejects_non_flac_and_strips_m4a_styp_sidx() {
        let dir = tempfile::tempdir().unwrap();
        assert!(CmafFlacAssembler::new(&make_init(b"mp4a"), dir.path()).is_err());

        let seg = make_segment(&[vec![1, 2, 3, 4]], 1024, 0);
        let stripped = strip_m4a_segment(&seg);
        let types: Vec<String> = boxes(&stripped, 0, stripped.len())
            .into_iter()
            .map(|b| b.btype)
            .collect();
        assert_eq!(types, vec!["moof", "mdat"]);
    }
}
