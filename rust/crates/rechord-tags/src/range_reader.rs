use std::fs::File;
use std::io::{Read, Seek, SeekFrom};
use std::path::Path;

use crate::TagError;

/// Random-access byte source for bounded tag / cover-art / lyrics extraction.
///
/// Remote backends (HTTP 206 Range / SMB) may refine [`size()`] dynamically after the
/// first read (for example starting at `i64::MAX as u64` and filling in `Content-Range`
/// total size once headers arrive). Callers MUST query `size()` dynamically rather than
/// caching it before the first read.
///
/// Transient I/O errors MUST return `Err(TagError::Io(_))` so callers like
/// `RemoteArtReader` distinguish unreachable/offline failures from confirmed-absent tags.
pub trait RangeReader {
    fn size(&self) -> u64;
    fn read_at(&mut self, offset: u64, length: usize) -> Result<Vec<u8>, TagError>;
}

/// Zero-copy in-memory [`RangeReader`] backed by a byte slice.
pub struct SliceReader<'a> {
    bytes: &'a [u8],
}

impl<'a> SliceReader<'a> {
    pub fn new(bytes: &'a [u8]) -> Self {
        Self { bytes }
    }
}

impl RangeReader for SliceReader<'_> {
    fn size(&self) -> u64 {
        self.bytes.len() as u64
    }

    fn read_at(&mut self, offset: u64, length: usize) -> Result<Vec<u8>, TagError> {
        if length == 0 || offset >= self.bytes.len() as u64 {
            return Ok(Vec::new());
        }
        let start = offset as usize;
        let end = start.saturating_add(length).min(self.bytes.len());
        Ok(self.bytes[start..end].to_vec())
    }
}

/// Local filesystem [`RangeReader`] backed by a seekable [`File`] (zero JNI callbacks).
pub struct FileReader {
    file: File,
    len: u64,
}

impl FileReader {
    pub fn open<P: AsRef<Path>>(path: P) -> Result<Self, TagError> {
        let file = File::open(path)?;
        let len = file.metadata()?.len();
        Ok(Self { file, len })
    }
}

impl RangeReader for FileReader {
    fn size(&self) -> u64 {
        self.len
    }

    fn read_at(&mut self, offset: u64, length: usize) -> Result<Vec<u8>, TagError> {
        if length == 0 || offset >= self.len {
            return Ok(Vec::new());
        }
        let want = (length as u64).min(self.len - offset) as usize;
        self.file.seek(SeekFrom::Start(offset))?;
        let mut buf = vec![0u8; want];
        let mut filled = 0usize;
        while filled < want {
            match self.file.read(&mut buf[filled..]) {
                Ok(0) => break,
                Ok(n) => filled += n,
                Err(e) if e.kind() == std::io::ErrorKind::Interrupted => continue,
                Err(e) => return Err(TagError::Io(e)),
            }
        }
        buf.truncate(filled);
        Ok(buf)
    }
}

/// 64 KiB read-ahead cursor over any [`RangeReader`].
pub struct RangeCursor<'a, R: RangeReader + ?Sized> {
    reader: &'a mut R,
    window_start: u64,
    window: Vec<u8>,
    pub position: u64,
}

impl<'a, R: RangeReader + ?Sized> RangeCursor<'a, R> {
    const WINDOW_BYTES: usize = 64 * 1024;

    pub fn new(reader: &'a mut R) -> Self {
        Self {
            reader,
            window_start: 0,
            window: Vec::new(),
            position: 0,
        }
    }

    pub fn size(&self) -> u64 {
        self.reader.size()
    }

    pub fn seek(&mut self, at: u64) {
        self.position = at;
    }

    pub fn skip(&mut self, length: u64) {
        self.position = self.position.saturating_add(length);
    }

    pub fn bytes(&mut self, length: usize) -> Result<Vec<u8>, TagError> {
        if length == 0 {
            return Ok(Vec::new());
        }
        let window_end = self.window_start.saturating_add(self.window.len() as u64);
        let req_end = self.position.saturating_add(length as u64);
        if self.position < self.window_start || req_end > window_end {
            let total = self.reader.size();
            let avail = total.saturating_sub(self.position);
            let fetch = (length as u64).max(Self::WINDOW_BYTES as u64).min(avail);
            let fetch_usize = usize::try_from(fetch).unwrap_or(usize::MAX);
            let fetched = if fetch_usize > 0 {
                self.reader.read_at(self.position, fetch_usize)?
            } else {
                Vec::new()
            };
            self.window_start = self.position;
            self.window = fetched;
        }
        let from = usize::try_from(self.position.saturating_sub(self.window_start))
            .unwrap_or(self.window.len())
            .min(self.window.len());
        let to = from.saturating_add(length).min(self.window.len());
        self.position = self.position.saturating_add((to - from) as u64);
        Ok(self.window[from..to].to_vec())
    }
}

/// Reads exactly `length` bytes from `reader` at `offset`, returning `Ok(None)` if
/// EOF/bounds prevent fulfilling all `length` bytes, or `Err` on I/O failure.
pub fn read_exact_range<R: RangeReader + ?Sized>(
    reader: &mut R,
    offset: u64,
    length: usize,
) -> Result<Option<Vec<u8>>, TagError> {
    if length == 0 {
        return Ok(None);
    }
    let total = reader.size();
    let Some(end) = offset.checked_add(length as u64) else {
        return Ok(None);
    };
    if end > total {
        return Ok(None);
    }
    let bytes = reader.read_at(offset, length)?;
    if bytes.len() == length {
        Ok(Some(bytes))
    } else {
        Ok(None)
    }
}
