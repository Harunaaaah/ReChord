//! Real-time 512-point FFT + 120 Hz Butterworth bass visualizer spectrum tracker
//! matching `HeardSpectrum.kt`.
//!
//! Pre-plans `rustfft` and scratch buffers at construction — zero heap allocations inside
//! `observe()`, `heard_at()`, `clear()`, `read()`, `read_bass()`, or `read_mean()`.

use std::f64::consts::PI;
use std::sync::{Arc, Mutex};

use rustfft::num_complex::Complex;
use rustfft::{Fft, FftPlanner};

pub const BAND_COUNT: usize = 24;
const FFT_SIZE: usize = 512;
const FFT_NORM: f32 = 1.0 / (FFT_SIZE as f32 * 0.25);
const HOP_SECONDS: f64 = 0.02;
const HISTORY: usize = 256;
const BASS_HZ: f64 = 120.0;
const NO_POSITION: i64 = i64::MIN;
const MAX_RUN_ON_US: i64 = 200_000;
const POSITION_STALE_US: i64 = 400_000;
const READING_LASTS_US: i64 = 100_000;

struct AnalysisState {
    ring: [f32; FFT_SIZE],
    ring_pos: usize,
    frames_in_hop: usize,
    bass_peak: f32,

    configured_rate: i32,
    hop_frames: usize,
    lo_bins: [usize; BAND_COUNT],
    hi_bins: [usize; BAND_COUNT],

    b0: f64,
    a1: f64,
    a2: f64,
    z1: f64,
    z2: f64,

    hann: [f32; FFT_SIZE],
    band_lifts: [f32; BAND_COUNT],
    inv_ln_19: f32,

    fft: Arc<dyn Fft<f32>>,
    fft_buf: Vec<Complex<f32>>,
    fft_scratch: Vec<Complex<f32>>,
    /// Reusable audio-thread scratch for JNI float array copying (steady-state zero alloc).
    jni_scratch: Vec<f32>,
}

struct HistoryState {
    times: [i64; HISTORY],
    bass: [f32; HISTORY],
    bands: [f32; HISTORY * BAND_COUNT],
    next: usize,
    count: usize,
    position_us: i64,
    position_ns: i64,
}

pub struct HeardSpectrumEngine {
    analysis: Mutex<AnalysisState>,
    history: Mutex<HistoryState>,
}

impl Default for HeardSpectrumEngine {
    fn default() -> Self {
        Self::new()
    }
}

impl HeardSpectrumEngine {
    pub fn new() -> Self {
        let mut planner = FftPlanner::<f32>::new();
        let fft = planner.plan_fft_forward(FFT_SIZE);
        let scratch_len = fft.get_inplace_scratch_len();

        let mut hann = [0.0_f32; FFT_SIZE];
        for (i, slot) in hann.iter_mut().enumerate() {
            *slot = (0.5 * (1.0 - (2.0 * PI * i as f64 / (FFT_SIZE - 1) as f64).cos())) as f32;
        }
        let mut band_lifts = [0.0_f32; BAND_COUNT];
        for (band, slot) in band_lifts.iter_mut().enumerate() {
            *slot = 1.0 + (band as f32 / BAND_COUNT as f32) * 0.85;
        }

        Self {
            analysis: Mutex::new(AnalysisState {
                ring: [0.0; FFT_SIZE],
                ring_pos: 0,
                frames_in_hop: 0,
                bass_peak: 0.0,
                configured_rate: 0,
                hop_frames: 0,
                lo_bins: [1; BAND_COUNT],
                hi_bins: [1; BAND_COUNT],
                b0: 0.0,
                a1: 0.0,
                a2: 0.0,
                z1: 0.0,
                z2: 0.0,
                hann,
                band_lifts,
                inv_ln_19: 1.0 / 19.0_f32.ln(),
                fft,
                fft_buf: vec![Complex::new(0.0, 0.0); FFT_SIZE],
                fft_scratch: vec![Complex::new(0.0, 0.0); scratch_len],
                jni_scratch: Vec::new(),
            }),
            history: Mutex::new(HistoryState {
                times: [0; HISTORY],
                bass: [0.0; HISTORY],
                bands: [0.0; HISTORY * BAND_COUNT],
                next: 0,
                count: 0,
                position_us: 0,
                position_ns: NO_POSITION,
            }),
        }
    }

    /// Runs `observe` directly from a callback that fills `jni_scratch` (avoids copying twice).
    pub fn observe_with_scratch<F>(
        &self,
        total_samples: usize,
        channel_count: usize,
        frames: usize,
        sample_rate: i32,
        time_us: i64,
        fill: F,
    ) where
        F: FnOnce(&mut [f32]) -> bool,
    {
        if frames == 0 || channel_count == 0 || sample_rate <= 0 {
            return;
        }
        if frames.checked_mul(channel_count) != Some(total_samples) {
            return;
        }
        let Ok(mut st) = self.analysis.lock() else {
            return;
        };
        if st.jni_scratch.len() < total_samples {
            st.jni_scratch.resize(total_samples, 0.0);
        }
        if !fill(&mut st.jni_scratch[..total_samples]) {
            return;
        }
        self.observe_locked(&mut st, channel_count, frames, sample_rate, time_us);
    }

    pub fn observe(
        &self,
        samples: &[f32],
        channel_count: usize,
        frames: usize,
        sample_rate: i32,
        time_us: i64,
    ) {
        if frames == 0 || channel_count == 0 || sample_rate <= 0 {
            return;
        }
        let Some(total) = frames.checked_mul(channel_count) else {
            return;
        };
        if total > samples.len() {
            return;
        }
        let Ok(mut st) = self.analysis.lock() else {
            return;
        };
        self.observe_slice_locked(&mut st, &samples[..total], channel_count, frames, sample_rate, time_us);
    }

    fn observe_locked(
        &self,
        st: &mut AnalysisState,
        channel_count: usize,
        frames: usize,
        sample_rate: i32,
        time_us: i64,
    ) {
        if sample_rate != st.configured_rate {
            configure_analysis(st, sample_rate);
        }
        let inv_ch = 1.0 / channel_count as f32;
        let mut index = 0usize;
        for frame in 0..frames {
            let mut sum = 0.0_f32;
            for _ in 0..channel_count {
                sum += st.jni_scratch[index];
                index += 1;
            }
            let mono = sum * inv_ch;
            step_sample(st, &self.history, mono, frame, sample_rate, time_us);
        }
    }

    fn observe_slice_locked(
        &self,
        st: &mut AnalysisState,
        samples: &[f32],
        channel_count: usize,
        frames: usize,
        sample_rate: i32,
        time_us: i64,
    ) {
        if sample_rate != st.configured_rate {
            configure_analysis(st, sample_rate);
        }
        let inv_ch = 1.0 / channel_count as f32;
        let mut index = 0usize;
        for frame in 0..frames {
            let mut sum = 0.0_f32;
            for _ in 0..channel_count {
                sum += samples[index];
                index += 1;
            }
            let mono = sum * inv_ch;
            step_sample(st, &self.history, mono, frame, sample_rate, time_us);
        }
    }

    pub fn heard_at(&self, stream_us: i64, now_ns: i64) {
        if let Ok(mut h) = self.history.lock() {
            h.position_us = stream_us;
            h.position_ns = now_ns;
        }
    }

    pub fn clear(&self) {
        if let Ok(mut st) = self.analysis.lock() {
            st.ring.fill(0.0);
            st.frames_in_hop = 0;
            st.bass_peak = 0.0;
            st.z1 = 0.0;
            st.z2 = 0.0;
        }
        if let Ok(mut h) = self.history.lock() {
            h.next = 0;
            h.count = 0;
            h.position_ns = NO_POSITION;
        }
    }

    pub fn read(&self, out: &mut [f32], now_ns: i64) -> bool {
        let Ok(h) = self.history.lock() else {
            return false;
        };
        let Some(slot) = heard_slot(&h, now_ns) else {
            return false;
        };
        let n = out.len().min(BAND_COUNT);
        let base = slot * BAND_COUNT;
        out[..n].copy_from_slice(&h.bands[base..base + n]);
        true
    }

    pub fn read_bass(&self, now_ns: i64) -> f32 {
        let Ok(h) = self.history.lock() else {
            return -1.0;
        };
        match heard_slot(&h, now_ns) {
            Some(slot) => h.bass[slot],
            None => -1.0,
        }
    }

    pub fn read_mean(&self, from: usize, to: usize, now_ns: i64) -> f32 {
        if from > to || to >= BAND_COUNT {
            return -1.0;
        }
        let Ok(h) = self.history.lock() else {
            return -1.0;
        };
        let Some(slot) = heard_slot(&h, now_ns) else {
            return -1.0;
        };
        let base = slot * BAND_COUNT;
        let mut sum = 0.0_f32;
        for band in from..=to {
            sum += h.bands[base + band];
        }
        (sum / (to - from + 1) as f32).clamp(0.0, 1.0)
    }
}

#[inline]
fn step_sample(
    st: &mut AnalysisState,
    history: &Mutex<HistoryState>,
    mono: f32,
    frame: usize,
    sample_rate: i32,
    time_us: i64,
) {
    let pos = st.ring_pos;
    st.ring[pos] = mono;
    st.ring_pos = (pos + 1) & (FFT_SIZE - 1);

    let mono_d = mono as f64;
    let low = st.b0 * mono_d + st.z1;
    st.z1 = 2.0 * st.b0 * mono_d - st.a1 * low + st.z2;
    st.z2 = st.b0 * mono_d - st.a2 * low;
    let level = low.abs() as f32;
    if level > st.bass_peak {
        st.bass_peak = level;
    }

    st.frames_in_hop += 1;
    if st.frames_in_hop >= st.hop_frames {
        let hop_offset = (frame as i64 + 1 - st.hop_frames as i64)
            .saturating_mul(1_000_000)
            / sample_rate as i64;
        file_reading(st, history, time_us.saturating_add(hop_offset));
        st.frames_in_hop = 0;
        st.bass_peak = 0.0;
    }
}

fn file_reading(st: &mut AnalysisState, history: &Mutex<HistoryState>, time_us: i64) {
    let ring_pos = st.ring_pos;
    for i in 0..FFT_SIZE {
        let sample = st.ring[(ring_pos + i) & (FFT_SIZE - 1)] * st.hann[i];
        st.fft_buf[i] = Complex::new(sample, 0.0);
    }
    st.fft
        .process_with_scratch(&mut st.fft_buf, &mut st.fft_scratch);

    let mut band_values = [0.0_f32; BAND_COUNT];
    for band in 0..BAND_COUNT {
        let mut peak = 0.0_f32;
        for &c in &st.fft_buf[st.lo_bins[band]..=st.hi_bins[band]] {
            let magnitude = (c.re * c.re + c.im * c.im).sqrt() * FFT_NORM;
            if magnitude > peak {
                peak = magnitude;
            }
        }
        band_values[band] = loudness(peak * st.band_lifts[band], st.inv_ln_19);
    }
    let bass_val = loudness(st.bass_peak, st.inv_ln_19);

    if let Ok(mut h) = history.try_lock() {
        if h.count > 0 && time_us <= h.times[(h.next + HISTORY - 1) % HISTORY] {
            h.count = 0;
        }
        let next = h.next;
        h.times[next] = time_us;
        h.bass[next] = bass_val;
        let base = next * BAND_COUNT;
        h.bands[base..base + BAND_COUNT].copy_from_slice(&band_values);
        h.next = (next + 1) % HISTORY;
        if h.count < HISTORY {
            h.count += 1;
        }
    }
}

fn configure_analysis(st: &mut AnalysisState, sample_rate: i32) {
    st.configured_rate = sample_rate;
    st.hop_frames = ((sample_rate as f64 * HOP_SECONDS) as usize).max(1);
    st.frames_in_hop = 0;
    st.bass_peak = 0.0;
    st.z1 = 0.0;
    st.z2 = 0.0;

    let w = 2.0 * PI * BASS_HZ / sample_rate as f64;
    let alpha = w.sin() / 2.0_f64.sqrt();
    st.b0 = (1.0 - w.cos()) / 2.0 / (1.0 + alpha);
    st.a1 = -2.0 * w.cos() / (1.0 + alpha);
    st.a2 = (1.0 - alpha) / (1.0 + alpha);

    let nyquist = sample_rate as f32 * 0.5;
    let min_hz = 45.0_f32;
    let max_hz = 14_000.0_f32.min(nyquist * 0.92).max(min_hz * 2.0);
    let ratio = (max_hz / min_hz) as f64;
    let half = FFT_SIZE / 2;
    for band in 0..BAND_COUNT {
        let lo_hz = min_hz * ratio.powf(band as f64 / BAND_COUNT as f64) as f32;
        let hi_hz = min_hz * ratio.powf((band + 1) as f64 / BAND_COUNT as f64) as f32;
        let lo = (((lo_hz / nyquist) * half as f32) as usize).clamp(1, half - 1);
        let hi = (((hi_hz / nyquist) * half as f32) as usize).clamp(lo, half - 1);
        st.lo_bins[band] = lo;
        st.hi_bins[band] = hi;
    }
}

fn heard_slot(h: &HistoryState, now_ns: i64) -> Option<usize> {
    if h.position_ns == NO_POSITION {
        return None;
    }
    let since_us = (now_ns.wrapping_sub(h.position_ns)) / 1_000;
    if since_us > POSITION_STALE_US {
        return None;
    }
    let heard_us = h.position_us.saturating_add(since_us.clamp(0, MAX_RUN_ON_US));
    for back in 1..=h.count {
        let slot = (h.next + HISTORY - back) % HISTORY;
        if h.times[slot] <= heard_us {
            return if heard_us - h.times[slot] <= READING_LASTS_US {
                Some(slot)
            } else {
                None
            };
        }
    }
    None
}

#[inline]
fn loudness(peak: f32, inv_ln_19: f32) -> f32 {
    if !peak.is_finite() || peak <= 0.0 {
        return 0.0;
    }
    ((1.0 + peak * 18.0).ln() * inv_ln_19).clamp(0.0, 1.0)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sine_wave_peaks_in_expected_band() {
        let spec = HeardSpectrumEngine::new();
        let sr = 48_000;
        let frames = 2048;
        let samples: Vec<f32> = (0..frames)
            .map(|i| (2.0 * std::f32::consts::PI * 1_000.0 * i as f32 / sr as f32).sin() * 0.8)
            .collect();
        spec.observe(&samples, 1, frames, sr, 0);
        spec.heard_at(25_000, 1_000_000);
        let mut bands = [0.0_f32; BAND_COUNT];
        assert!(spec.read(&mut bands, 1_000_000));
        let (peak_band, &peak_val) = bands
            .iter()
            .enumerate()
            .max_by(|a, b| a.1.total_cmp(b.1))
            .unwrap();
        // 1 kHz sits around band 12..14 in log(45..14000)
        assert!(
            (11..=15).contains(&peak_band),
            "expected 1 kHz peak in bands 11..=15, got band {peak_band} (val={peak_val})"
        );
        assert!(peak_val > 0.5);
    }

    #[test]
    fn bass_tone_registers_on_bass_biquad() {
        let spec = HeardSpectrumEngine::new();
        let sr = 48_000;
        let frames = 4096;
        let samples: Vec<f32> = (0..frames)
            .map(|i| (2.0 * std::f32::consts::PI * 60.0 * i as f32 / sr as f32).sin() * 0.8)
            .collect();
        spec.observe(&samples, 1, frames, sr, 0);
        spec.heard_at(50_000, 1_000_000);
        let bass = spec.read_bass(1_000_000);
        assert!(bass > 0.5, "expected strong 60 Hz bass reading, got {bass}");
    }
}
