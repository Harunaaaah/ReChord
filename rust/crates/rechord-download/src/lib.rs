//! Pure Rust download engines for ReChord (`librechord_core.so`):
//! - `mp4_boxes`: read-only bounds-checked MP4 box walker and `moof`/`trun` sample reader
//! - `cmaf_mux`: streaming CMAF-to-FLAC and CMAF-to-M4A assembler
//! - `dash`: single-period MPEG-DASH manifest parser and VOD HLS playlist builder
//! - `hls`: unencrypted HLS media playlist parser and local-path rewriter
//! - `path_template`: download folder/filename template parser, validator, and UTF-8 renderer

pub mod cmaf_mux;
pub mod dash;
pub mod hls;
pub mod mp4_boxes;
pub mod path_template;

use thiserror::Error;

#[derive(Debug, Error)]
pub enum DownloadError {
    #[error("{0}")]
    Invalid(String),
    #[error("io error: {0}")]
    Io(#[from] std::io::Error),
}
