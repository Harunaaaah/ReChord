//! Read-only, bounds-checked MP4 box walker and `moof`/`trun` sample table reader.
//!
//! Sole source of truth replacing `Mp4Boxes.kt`. Malformed boxes end iteration cleanly
//! rather than panicking so callers decide how to handle short lists.

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Mp4Box {
    pub offset: usize,
    pub header_len: usize,
    pub size: usize,
    pub btype: String,
}

impl Mp4Box {
    #[inline]
    pub fn content(&self) -> usize {
        self.offset + self.header_len
    }

    #[inline]
    pub fn end(&self) -> usize {
        self.offset + self.size
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Mp4Sample {
    pub offset: usize,
    pub size: usize,
    pub duration: u64,
}

#[inline]
pub fn read_u32(b: &[u8], off: usize) -> Option<u64> {
    if off.checked_add(4).is_none_or(|e| e > b.len()) {
        return None;
    }
    Some(u32::from_be_bytes([b[off], b[off + 1], b[off + 2], b[off + 3]]) as u64)
}

#[inline]
pub fn read_u64(b: &[u8], off: usize) -> Option<u64> {
    if off.checked_add(8).is_none_or(|e| e > b.len()) {
        return None;
    }
    Some(u64::from_be_bytes([
        b[off],
        b[off + 1],
        b[off + 2],
        b[off + 3],
        b[off + 4],
        b[off + 5],
        b[off + 6],
        b[off + 7],
    ]))
}

pub fn boxes(bytes: &[u8], start: usize, end: usize) -> Vec<Mp4Box> {
    let limit = end.min(bytes.len());
    let mut out = Vec::new();
    let mut pos = start.min(limit);
    while pos + 8 <= limit {
        let Some(mut size) = read_u32(bytes, pos) else {
            break;
        };
        let mut header = 8usize;
        if size == 1 {
            if pos + 16 > limit {
                break;
            }
            let Some(ext) = read_u64(bytes, pos + 8) else {
                break;
            };
            size = ext;
            header = 16;
        } else if size == 0 {
            size = (limit - pos) as u64;
        }
        if size < header as u64 || size > (limit - pos) as u64 {
            break;
        }
        let size_usize = size as usize;
        let btype: String = bytes[pos + 4..pos + 8]
            .iter()
            .map(|&b| b as char)
            .collect();
        out.push(Mp4Box {
            offset: pos,
            header_len: header,
            size: size_usize,
            btype,
        });
        pos += size_usize;
    }
    out
}

pub fn child(bytes: &[u8], parent: &Mp4Box, btype: &str) -> Option<Mp4Box> {
    boxes(bytes, parent.content(), parent.end())
        .into_iter()
        .find(|b| b.btype == btype)
}

pub fn find(bytes: &[u8], path: &[&str]) -> Option<Mp4Box> {
    let first = *path.first()?;
    let mut current = boxes(bytes, 0, bytes.len())
        .into_iter()
        .find(|b| b.btype == first)?;
    for &step in &path[1..] {
        current = child(bytes, &current, step)?;
    }
    Some(current)
}

pub fn flags(bytes: &[u8], b: &Mp4Box) -> Option<u32> {
    read_u32(bytes, b.content()).map(|v| (v as u32) & 0x00FF_FFFF)
}

/// Extracts one track's samples from a `moof` box. Rejects `base_data_offset` (`tf & 0x1 != 0`).
pub fn samples(
    bytes: &[u8],
    moof: &Mp4Box,
    track_id: u64,
    trex_duration: u64,
    trex_size: u64,
) -> Option<Vec<Mp4Sample>> {
    let mut out = Vec::new();
    for traf in boxes(bytes, moof.content(), moof.end())
        .into_iter()
        .filter(|b| b.btype == "traf")
    {
        let parts = boxes(bytes, traf.content(), traf.end());
        let Some(tfhd) = parts.iter().find(|b| b.btype == "tfhd") else {
            continue;
        };
        if tfhd.content() + 8 > tfhd.end() {
            return None;
        }
        if read_u32(bytes, tfhd.content() + 4)? != track_id {
            continue;
        }
        let tf = flags(bytes, tfhd)?;
        if (tf & 0x1) != 0 {
            return None;
        }
        let mut p = tfhd.content() + 8;
        if (tf & 0x2) != 0 {
            p += 4;
        }
        let default_duration = if (tf & 0x8) != 0 {
            if p + 4 > tfhd.end() {
                return None;
            }
            let d = read_u32(bytes, p)?;
            p += 4;
            d
        } else {
            trex_duration
        };
        let default_size = if (tf & 0x10) != 0 {
            if p + 4 > tfhd.end() {
                return None;
            }
            read_u32(bytes, p)?
        } else {
            trex_size
        };

        let mut cursor = boxes(bytes, moof.end(), bytes.len())
            .into_iter()
            .find(|b| b.btype == "mdat")?
            .content();

        for trun in parts.iter().filter(|b| b.btype == "trun") {
            if trun.content() + 8 > trun.end() {
                return None;
            }
            let f = flags(bytes, trun)?;
            let count_u64 = read_u32(bytes, trun.content() + 4)?;
            if count_u64 > 1_000_000 {
                return None;
            }
            let count = count_u64 as usize;
            let mut q = trun.content() + 8;
            if (f & 0x1) != 0 {
                if q + 4 > trun.end() {
                    return None;
                }
                let raw_off = read_u32(bytes, q)? as u32 as i32;
                cursor = moof.offset.checked_add_signed(raw_off as isize)?;
                q += 4;
            }
            if (f & 0x4) != 0 {
                q += 4;
            }
            for _ in 0..count {
                let duration = if (f & 0x100) != 0 {
                    if q + 4 > trun.end() {
                        return None;
                    }
                    let d = read_u32(bytes, q)?;
                    q += 4;
                    d
                } else {
                    default_duration
                };
                let size = if (f & 0x200) != 0 {
                    if q + 4 > trun.end() {
                        return None;
                    }
                    let s = read_u32(bytes, q)?;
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
                let size_usize = usize::try_from(size).ok()?;
                if cursor.checked_add(size_usize).is_none_or(|e| e > bytes.len()) {
                    return None;
                }
                out.push(Mp4Sample {
                    offset: cursor,
                    size: size_usize,
                    duration,
                });
                cursor += size_usize;
            }
        }
    }
    Some(out)
}

/// Sums a single `moof`'s sample durations for `track_id` without reading `mdat` bytes.
pub fn fragment_duration(
    bytes: &[u8],
    moof: &Mp4Box,
    track_id: u64,
    trex_duration: u64,
    trex_size: u64,
) -> Option<u64> {
    let mut total_ticks = 0u64;
    let mut saw_sample = false;
    for traf in boxes(bytes, moof.content(), moof.end())
        .into_iter()
        .filter(|b| b.btype == "traf")
    {
        let parts = boxes(bytes, traf.content(), traf.end());
        let Some(tfhd) = parts.iter().find(|b| b.btype == "tfhd") else {
            continue;
        };
        if tfhd.content() + 8 > tfhd.end() {
            return None;
        }
        if read_u32(bytes, tfhd.content() + 4)? != track_id {
            continue;
        }
        let tf = flags(bytes, tfhd)?;
        if (tf & 0x1) != 0 {
            return None;
        }
        let mut p = tfhd.content() + 8;
        if (tf & 0x2) != 0 {
            p += 4;
        }
        let default_duration = if (tf & 0x8) != 0 {
            if p + 4 > tfhd.end() {
                return None;
            }
            let d = read_u32(bytes, p)?;
            p += 4;
            d
        } else {
            trex_duration
        };
        let default_size = if (tf & 0x10) != 0 {
            if p + 4 > tfhd.end() {
                return None;
            }
            read_u32(bytes, p)?
        } else {
            trex_size
        };

        for trun in parts.iter().filter(|b| b.btype == "trun") {
            if trun.content() + 8 > trun.end() {
                return None;
            }
            let f = flags(bytes, trun)?;
            let count_u64 = read_u32(bytes, trun.content() + 4)?;
            if count_u64 > 1_000_000 {
                return None;
            }
            let count = count_u64 as usize;
            let mut q = trun.content() + 8;
            if (f & 0x1) != 0 {
                q += 4;
            }
            if (f & 0x4) != 0 {
                q += 4;
            }
            for _ in 0..count {
                let duration = if (f & 0x100) != 0 {
                    if q + 4 > trun.end() {
                        return None;
                    }
                    let d = read_u32(bytes, q)?;
                    q += 4;
                    d
                } else {
                    default_duration
                };
                let size = if (f & 0x200) != 0 {
                    if q + 4 > trun.end() {
                        return None;
                    }
                    let s = read_u32(bytes, q)?;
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
                total_ticks = total_ticks.checked_add(duration)?;
                saw_sample = true;
            }
        }
    }
    saw_sample.then_some(total_ticks)
}
