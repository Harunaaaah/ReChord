//! 20-slot parametric/graphic trapezoidal state-variable filter equalizer with
//! clickless sub-block gliding, safe topology switching, preamp, and balance trim.
//!
//! Zero heap allocations on the audio thread (`process_float`, `process_pcm16`).
//! Bit-exact idle bypass when target is flat and settled.

use std::f64::consts::PI;

use crate::limiter::PeakLimiter;
use crate::pcm::clamp_16_from_float;

pub const MAX_SLOTS: usize = 20;
const FIXED_SLOTS: usize = 15;
const GLIDE_FRAMES: usize = 64;
const GLIDE_RATE: f32 = 0.08;
const SETTLED_DB: f32 = 0.01;
const SETTLED_BALANCE: f32 = 0.0005;
const MIN_Q: f32 = 0.05;
const MIN_HZ: f32 = 10.0;
const MAX_FREQUENCY_FRACTION: f32 = 0.45;
const DENORMAL_FLOOR: f32 = 1e-12;
const MANUAL_SHELF_Q: f32 = 0.707;
const INV_16: f32 = 1.0 / 32_768.0;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(i32)]
pub enum FilterKind {
    Bell = 0,
    LowShelf = 1,
    HighShelf = 2,
}

impl FilterKind {
    pub fn from_i32(v: i32) -> Self {
        match v {
            1 => Self::LowShelf,
            2 => Self::HighShelf,
            _ => Self::Bell,
        }
    }
}

const DEFAULT_KINDS: [FilterKind; MAX_SLOTS] = [
    FilterKind::LowShelf,  // 31 Hz
    FilterKind::Bell,      // 55 Hz
    FilterKind::Bell,      // 100 Hz
    FilterKind::Bell,      // 175 Hz
    FilterKind::Bell,      // 315 Hz
    FilterKind::Bell,      // 560 Hz
    FilterKind::Bell,      // 1000 Hz
    FilterKind::Bell,      // 1800 Hz
    FilterKind::Bell,      // 3200 Hz
    FilterKind::Bell,      // 5600 Hz
    FilterKind::Bell,      // 10000 Hz
    FilterKind::HighShelf, // 16000 Hz
    FilterKind::LowShelf,  // 250 Hz (tone low)
    FilterKind::Bell,      // 1000 Hz (tone mid)
    FilterKind::HighShelf, // 4000 Hz (tone high)
    FilterKind::Bell,
    FilterKind::Bell,
    FilterKind::Bell,
    FilterKind::Bell,
    FilterKind::Bell,
];

const DEFAULT_FREQS: [f32; MAX_SLOTS] = [
    31.0, 55.0, 100.0, 175.0, 315.0, 560.0, 1_000.0, 1_800.0, 3_200.0, 5_600.0, 10_000.0,
    16_000.0, 250.0, 1_000.0, 4_000.0, 1_000.0, 1_000.0, 1_000.0, 1_000.0, 1_000.0,
];

#[derive(Debug, Clone)]
pub struct EqTuning {
    pub gains_db: [f32; MAX_SLOTS],
    pub qs: [f32; MAX_SLOTS],
    pub kinds: [FilterKind; MAX_SLOTS],
    pub freqs_hz: [f32; MAX_SLOTS],
    pub preamp_db: f32,
    pub balance: f32,
}

impl Default for EqTuning {
    fn default() -> Self {
        Self::flat()
    }
}

impl EqTuning {
    pub fn flat() -> Self {
        Self {
            gains_db: [0.0; MAX_SLOTS],
            qs: [MANUAL_SHELF_Q; MAX_SLOTS],
            kinds: DEFAULT_KINDS,
            freqs_hz: DEFAULT_FREQS,
            preamp_db: 0.0,
            balance: 0.0,
        }
    }

    pub fn normalized(
        enabled: bool,
        gains_db: &[f32],
        qs: &[f32],
        kinds: Option<&[i32]>,
        freqs_hz: Option<&[f32]>,
        preamp_db: f32,
        balance: f32,
    ) -> Self {
        if !enabled {
            return Self::flat();
        }
        let mut out = Self::flat();
        for slot in 0..MAX_SLOTS {
            let g = gains_db.get(slot).copied().unwrap_or(0.0);
            out.gains_db[slot] = if g.is_finite() { g } else { 0.0 };

            let q = qs.get(slot).copied().unwrap_or(MANUAL_SHELF_Q);
            out.qs[slot] = if q.is_finite() && q > 0.0 {
                q
            } else {
                MANUAL_SHELF_Q
            };

            out.kinds[slot] = kinds
                .and_then(|k| k.get(slot).copied())
                .map(FilterKind::from_i32)
                .unwrap_or(if slot < FIXED_SLOTS {
                    DEFAULT_KINDS[slot]
                } else {
                    FilterKind::Bell
                });

            let raw_f = freqs_hz
                .and_then(|f| f.get(slot).copied())
                .unwrap_or(if slot < FIXED_SLOTS {
                    DEFAULT_FREQS[slot]
                } else {
                    1_000.0
                });
            out.freqs_hz[slot] = if raw_f.is_finite() && raw_f >= MIN_HZ {
                raw_f
            } else {
                1_000.0
            };
        }
        out.preamp_db = if preamp_db.is_finite() {
            preamp_db
        } else {
            0.0
        };
        out.balance = if balance.is_finite() {
            balance.clamp(-1.0, 1.0)
        } else {
            0.0
        };
        out
    }
}

pub struct EqualizerEngine {
    target: EqTuning,
    channel_count: usize,
    sample_rate: i32,

    current_gain_db: [f32; MAX_SLOTS],
    current_q: [f32; MAX_SLOTS],
    current_kind: [FilterKind; MAX_SLOTS],
    current_freq_hz: [f32; MAX_SLOTS],
    current_preamp_db: f32,
    current_balance: f32,

    coeff_a1: [f32; MAX_SLOTS],
    coeff_a2: [f32; MAX_SLOTS],
    coeff_a3: [f32; MAX_SLOTS],
    mix_input: [f32; MAX_SLOTS],
    mix_band: [f32; MAX_SLOTS],
    mix_low: [f32; MAX_SLOTS],

    active_slots: [usize; MAX_SLOTS],
    running: [bool; MAX_SLOTS],

    /// Two integrator states per section, per channel: `(channel * MAX_SLOTS + slot) * 2`.
    state: Vec<f32>,
    channel_gain: Vec<f32>,
    frame: Vec<f32>,
    limiter: PeakLimiter,
    pub is_shaping: bool,
    pub scratch: Vec<f32>,
}

impl Default for EqualizerEngine {
    fn default() -> Self {
        Self::new()
    }
}

impl EqualizerEngine {
    pub fn new() -> Self {
        Self {
            target: EqTuning::flat(),
            channel_count: 0,
            sample_rate: 0,
            current_gain_db: [0.0; MAX_SLOTS],
            current_q: [MANUAL_SHELF_Q; MAX_SLOTS],
            current_kind: DEFAULT_KINDS,
            current_freq_hz: DEFAULT_FREQS,
            current_preamp_db: 0.0,
            current_balance: 0.0,
            coeff_a1: [0.0; MAX_SLOTS],
            coeff_a2: [0.0; MAX_SLOTS],
            coeff_a3: [0.0; MAX_SLOTS],
            mix_input: [0.0; MAX_SLOTS],
            mix_band: [0.0; MAX_SLOTS],
            mix_low: [0.0; MAX_SLOTS],
            active_slots: [0; MAX_SLOTS],
            running: [false; MAX_SLOTS],
            state: Vec::new(),
            channel_gain: Vec::new(),
            frame: Vec::new(),
            limiter: PeakLimiter::new(),
            is_shaping: false,
            scratch: Vec::new(),
        }
    }

    pub fn set_target(&mut self, tuning: EqTuning) {
        self.target = tuning;
    }

    pub fn configure(&mut self, sample_rate: i32, channel_count: usize) {
        self.sample_rate = sample_rate;
        self.channel_count = channel_count;
        let required_state = channel_count.saturating_mul(MAX_SLOTS).saturating_mul(2);
        if self.state.len() != required_state {
            self.state.resize(required_state, 0.0);
        }
        if self.channel_gain.len() != channel_count {
            self.channel_gain.resize(channel_count, 1.0);
        }
        if self.frame.len() != channel_count {
            self.frame.resize(channel_count, 0.0);
        }
        self.running.fill(false);
        self.limiter.configure(sample_rate);
        self.snap_to_target();
    }

    pub fn flush(&mut self) {
        self.state.fill(0.0);
        self.running.fill(false);
        self.limiter.reset();
        self.snap_to_target();
    }

    pub fn reset(&mut self) {
        self.state.clear();
        self.channel_gain.clear();
        self.frame.clear();
        self.running.fill(false);
        self.limiter.reset();
        self.is_shaping = false;
        self.channel_count = 0;
        self.sample_rate = 0;
    }

    /// Processes interleaved Float32 samples in-place. Preserves dynamic headroom above +-1.0.
    /// Returns `is_shaping` (true if samples were processed, false if bit-exact idle bypass).
    pub fn process_float(&mut self, samples: &mut [f32], frame_count: usize) -> bool {
        if frame_count == 0 || self.channel_count < 1 || self.sample_rate <= 0 {
            return self.is_shaping;
        }
        let Some(total_samples) = frame_count.checked_mul(self.channel_count) else {
            return self.is_shaping;
        };
        if total_samples > samples.len() {
            return self.is_shaping;
        }
        if self.is_flat() && self.is_settled() {
            self.is_shaping = false;
            return false;
        }
        self.is_shaping = true;

        let ch_count = self.channel_count;
        let mut remaining = frame_count;
        let mut frame_offset = 0;
        while remaining > 0 {
            let sub_block = remaining.min(GLIDE_FRAMES);
            self.glide_towards();
            let active = self.prepare_sections();
            self.prepare_channel_gains();

            for f in 0..sub_block {
                let base_idx = (frame_offset + f) * ch_count;
                for channel in 0..ch_count {
                    let mut sample = samples[base_idx + channel];
                    for index in 0..active {
                        let slot = self.active_slots[index];
                        sample = self.section(slot, channel, sample);
                    }
                    samples[base_idx + channel] = sample * self.channel_gain[channel];
                }
            }
            self.flush_denormals(active);
            frame_offset += sub_block;
            remaining -= sub_block;
        }
        true
    }

    /// Processes 16-bit native-endian PCM frames into `output`, applying `PeakLimiter` when
    /// `limiter_enabled` is true.
    pub fn process_pcm16(
        &mut self,
        input: &[u8],
        output: &mut [u8],
        frame_count: usize,
        limiter_enabled: bool,
    ) {
        if frame_count == 0 || self.channel_count < 1 || self.sample_rate <= 0 {
            return;
        }
        let Some(bytes_per_frame) = self.channel_count.checked_mul(2) else {
            return;
        };
        let Some(byte_len) = frame_count.checked_mul(bytes_per_frame) else {
            return;
        };
        if byte_len > input.len() || byte_len > output.len() {
            return;
        }

        if self.is_flat() && self.is_settled() {
            self.limiter.reset();
            output[..byte_len].copy_from_slice(&input[..byte_len]);
            return;
        }

        let ch_count = self.channel_count;
        let mut remaining = frame_count;
        let mut frame_idx = 0usize;
        while remaining > 0 {
            let sub_block = remaining.min(GLIDE_FRAMES);
            self.glide_towards();
            let active = self.prepare_sections();
            self.prepare_channel_gains();

            for _ in 0..sub_block {
                let mut peak = 0.0_f32;
                let base_byte = frame_idx * bytes_per_frame;
                for channel in 0..ch_count {
                    let off = base_byte + channel * 2;
                    let mut sample =
                        i16::from_ne_bytes([input[off], input[off + 1]]) as f32 * INV_16;
                    for index in 0..active {
                        let slot = self.active_slots[index];
                        sample = self.section(slot, channel, sample);
                    }
                    sample *= self.channel_gain[channel];
                    self.frame[channel] = sample;
                    let mag = sample.abs();
                    if mag > peak {
                        peak = mag;
                    }
                }
                let gain = self.limiter.gain_for(if limiter_enabled { peak } else { 0.0 });
                for (channel, &val) in self.frame.iter().enumerate().take(ch_count) {
                    let off = base_byte + channel * 2;
                    let bytes = clamp_16_from_float(val * gain).to_ne_bytes();
                    output[off] = bytes[0];
                    output[off + 1] = bytes[1];
                }
                frame_idx += 1;
            }
            self.flush_denormals(active);
            remaining -= sub_block;
        }
    }

    fn snap_to_target(&mut self) {
        self.current_gain_db = self.target.gains_db;
        self.current_q = self.target.qs;
        self.current_kind = self.target.kinds;
        self.current_freq_hz = self.target.freqs_hz;
        self.current_preamp_db = self.target.preamp_db;
        self.current_balance = self.target.balance;
    }

    fn glide_towards(&mut self) {
        for slot in 0..MAX_SLOTS {
            let target_kind = self.target.kinds[slot];
            let target_freq = self.target.freqs_hz[slot];
            let target_gain = self.target.gains_db[slot];
            let target_q = self.target.qs[slot];

            if self.current_kind[slot] != target_kind {
                if self.current_gain_db[slot].abs() >= SETTLED_DB {
                    self.current_gain_db[slot] = linear_glide(self.current_gain_db[slot], 0.0);
                } else {
                    self.clear_state(slot);
                    self.running[slot] = false;
                    self.current_kind[slot] = target_kind;
                    self.current_freq_hz[slot] = target_freq;
                    self.current_gain_db[slot] = 0.0;
                    self.current_q[slot] = target_q;
                }
            } else {
                self.current_freq_hz[slot] =
                    geometric_glide_freq(self.current_freq_hz[slot], target_freq);
                self.current_gain_db[slot] = linear_glide(self.current_gain_db[slot], target_gain);
                self.current_q[slot] = geometric_glide_q(self.current_q[slot], target_q);
            }
        }
        self.current_preamp_db = linear_glide(self.current_preamp_db, self.target.preamp_db);
        self.current_balance = linear_glide(self.current_balance, self.target.balance);
    }

    fn is_flat(&self) -> bool {
        self.target.balance.abs() < SETTLED_BALANCE
            && self.target.preamp_db.abs() < SETTLED_DB
            && self.target.gains_db.iter().all(|g| g.abs() < SETTLED_DB)
    }

    fn is_settled(&self) -> bool {
        if (self.current_balance - self.target.balance).abs() >= SETTLED_BALANCE {
            return false;
        }
        if (self.current_preamp_db - self.target.preamp_db).abs() >= SETTLED_DB {
            return false;
        }
        for slot in 0..MAX_SLOTS {
            let target_gain = self.target.gains_db[slot];
            if (self.current_gain_db[slot] - target_gain).abs() >= SETTLED_DB {
                return false;
            }
            if target_gain.abs() >= SETTLED_DB {
                if self.current_kind[slot] != self.target.kinds[slot] {
                    return false;
                }
                if (self.current_freq_hz[slot] - self.target.freqs_hz[slot]).abs() >= 0.5 {
                    return false;
                }
            }
        }
        true
    }

    fn prepare_sections(&mut self) -> usize {
        let mut active = 0;
        for slot in 0..MAX_SLOTS {
            if self.current_gain_db[slot].abs() >= SETTLED_DB {
                self.update_coefficients(slot);
                self.active_slots[active] = slot;
                active += 1;
                self.running[slot] = true;
            } else if self.running[slot] {
                self.clear_state(slot);
                self.running[slot] = false;
            }
        }
        active
    }

    fn update_coefficients(&mut self, slot: usize) {
        if self.sample_rate <= 0 {
            return;
        }
        let a = 10.0_f32.powf(self.current_gain_db[slot] / 40.0);
        let q = self.current_q[slot].max(MIN_Q);
        let usable_hz = self.current_freq_hz[slot]
            .clamp(MIN_HZ, self.sample_rate as f32 * MAX_FREQUENCY_FRACTION);
        let base = (PI * (usable_hz as f64) / (self.sample_rate as f64)).tan() as f32;
        let (g, k) = match self.current_kind[slot] {
            FilterKind::Bell => {
                let g = base;
                let k = 1.0 / (q * a);
                self.mix_input[slot] = 1.0;
                self.mix_band[slot] = k * (a * a - 1.0);
                self.mix_low[slot] = 0.0;
                (g, k)
            }
            FilterKind::LowShelf => {
                let g = base / a.sqrt();
                let k = 1.0 / q;
                self.mix_input[slot] = 1.0;
                self.mix_band[slot] = k * (a - 1.0);
                self.mix_low[slot] = a * a - 1.0;
                (g, k)
            }
            FilterKind::HighShelf => {
                let g = base * a.sqrt();
                let k = 1.0 / q;
                self.mix_input[slot] = a * a;
                self.mix_band[slot] = k * (1.0 - a) * a;
                self.mix_low[slot] = 1.0 - a * a;
                (g, k)
            }
        };
        let d = 1.0 / (1.0 + g * (g + k));
        self.coeff_a1[slot] = d;
        self.coeff_a2[slot] = g * d;
        self.coeff_a3[slot] = g * (g * d);
    }

    fn prepare_channel_gains(&mut self) {
        let preamp = 10.0_f32.powf(self.current_preamp_db / 20.0);
        if self.channel_count == 2 {
            self.channel_gain[0] = preamp * (1.0 - self.current_balance).min(1.0);
            self.channel_gain[1] = preamp * (1.0 + self.current_balance).min(1.0);
        } else {
            self.channel_gain.fill(preamp);
        }
    }

    #[inline]
    fn section(&mut self, slot: usize, channel: usize, input: f32) -> f32 {
        let i = (channel * MAX_SLOTS + slot) * 2;
        let ic1 = self.state[i];
        let ic2 = self.state[i + 1];
        let v3 = input - ic2;
        let v1 = self.coeff_a1[slot] * ic1 + self.coeff_a2[slot] * v3;
        let v2 = ic2 + self.coeff_a2[slot] * ic1 + self.coeff_a3[slot] * v3;
        self.state[i] = 2.0 * v1 - ic1;
        self.state[i + 1] = 2.0 * v2 - ic2;
        self.mix_input[slot] * input + self.mix_band[slot] * v1 + self.mix_low[slot] * v2
    }

    fn clear_state(&mut self, slot: usize) {
        for channel in 0..self.channel_count {
            let i = (channel * MAX_SLOTS + slot) * 2;
            self.state[i] = 0.0;
            self.state[i + 1] = 0.0;
        }
    }

    fn flush_denormals(&mut self, active: usize) {
        for index in 0..active {
            let slot = self.active_slots[index];
            for channel in 0..self.channel_count {
                let i = (channel * MAX_SLOTS + slot) * 2;
                if self.state[i].abs() < DENORMAL_FLOOR {
                    self.state[i] = 0.0;
                }
                if self.state[i + 1].abs() < DENORMAL_FLOOR {
                    self.state[i + 1] = 0.0;
                }
            }
        }
    }
}

#[inline]
fn linear_glide(current: f32, target: f32) -> f32 {
    current + (target - current) * GLIDE_RATE
}

#[inline]
fn geometric_glide_q(current: f32, target: f32) -> f32 {
    let from = current.max(MIN_Q).ln();
    let to = target.max(MIN_Q).ln();
    (from + (to - from) * GLIDE_RATE).exp()
}

#[inline]
fn geometric_glide_freq(current: f32, target: f32) -> f32 {
    let from = current.max(MIN_HZ).ln();
    let to = target.max(MIN_HZ).ln();
    if (to - from).abs() < 0.0005 {
        target
    } else {
        (from + (to - from) * GLIDE_RATE).exp()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn flat_eq_is_bit_exact_bypass() {
        let mut eq = EqualizerEngine::new();
        eq.configure(48_000, 2);
        let orig = vec![0.123456_f32, -0.654321, 0.333, -0.999];
        let mut buf = orig.clone();
        assert!(!eq.process_float(&mut buf, 2));
        assert_eq!(buf, orig);
        assert!(!eq.is_shaping);
    }

    #[test]
    fn bell_boost_amplifies_center_frequency() {
        let mut eq = EqualizerEngine::new();
        let mut gains = [0.0_f32; MAX_SLOTS];
        gains[6] = 6.0; // 1 kHz bell
        let mut qs = [0.707_f32; MAX_SLOTS];
        qs[6] = 2.0;
        eq.set_target(EqTuning::normalized(true, &gains, &qs, None, None, 0.0, 0.0));
        eq.configure(48_000, 1);

        let sr = 48_000.0_f32;
        let frames = 4096;
        let mut sine: Vec<f32> = (0..frames)
            .map(|i| 0.25 * (2.0 * std::f32::consts::PI * 1000.0 * i as f32 / sr).sin())
            .collect();
        let in_rms = (sine[2048..].iter().map(|s| s * s).sum::<f32>() / 2048.0).sqrt();
        assert!(eq.process_float(&mut sine, frames));
        let out_rms = (sine[2048..].iter().map(|s| s * s).sum::<f32>() / 2048.0).sqrt();
        let gain_db = 20.0 * (out_rms / in_rms).log10();
        assert!(
            (gain_db - 6.0).abs() < 0.3,
            "expected ~+6 dB at 1 kHz, got {gain_db:.2} dB"
        );
    }

    #[test]
    fn topology_switch_glides_through_zero_without_click() {
        let mut eq = EqualizerEngine::new();
        let mut gains = [0.0_f32; MAX_SLOTS];
        gains[0] = 9.0;
        let qs = [0.707_f32; MAX_SLOTS];
        let mut kinds = [0_i32; MAX_SLOTS];
        kinds[0] = FilterKind::LowShelf as i32;
        let mut freqs = [1_000.0_f32; MAX_SLOTS];
        freqs[0] = 200.0;
        eq.set_target(EqTuning::normalized(
            true,
            &gains,
            &qs,
            Some(&kinds),
            Some(&freqs),
            0.0,
            0.0,
        ));
        eq.configure(48_000, 1);

        let mut warmup = vec![0.2_f32; 2048];
        eq.process_float(&mut warmup, 2048);

        // Switch slot 0 from LowShelf to HighShelf while hot
        kinds[0] = FilterKind::HighShelf as i32;
        eq.set_target(EqTuning::normalized(
            true,
            &gains,
            &qs,
            Some(&kinds),
            Some(&freqs),
            0.0,
            0.0,
        ));
        let mut buf = vec![0.2_f32; 8192];
        eq.process_float(&mut buf, 8192);
        let max_step = buf
            .windows(2)
            .map(|w| (w[1] - w[0]).abs())
            .fold(0.0_f32, f32::max);
        assert!(max_step < 0.15, "click detected on topology switch: {max_step}");
    }
}
