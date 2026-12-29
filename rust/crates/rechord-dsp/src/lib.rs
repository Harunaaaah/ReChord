//! Pure-Rust real-time audio DSP, spectrum visualizer, USB DAC polyphase resampler,
//! DSD64..DSD1024 decimator, and offline track/spectrogram analysis engine for ReChord.

pub mod analysis;
pub mod chain;
pub mod dac_converter;
pub mod dsd;
pub mod eq;
pub mod limiter;
pub mod loudness;
pub mod pcm;
pub mod spatial;
pub mod spectrum;
pub mod transition;
