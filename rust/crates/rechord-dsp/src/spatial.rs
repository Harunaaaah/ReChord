//! Mid/side stereo widener with delayed, low-passed cross-feed.
//!
//! Zero allocations on the audio thread (`process_float`, `process_pcm16`).
//! Bit-exact idle bypass: when disabled, returns without touching a single sample.

use crate::limiter::PeakLimiter;
use crate::pcm::clamp_16_from_float;

const WIDTH_GAIN: f32 = 2.5;
const OUTPUT_GAIN: f32 = 0.82;
const CROSSFEED_GAIN: f32 = 0.2;
const LOWPASS_COEFF: f32 = 0.3;
const DELAY_MS: f32 = 15.0;
const INV_16: f32 = 1.0 / 32_768.0;

pub struct SpatialEngine {
    sample_rate: i32,
    channel_count: usize,
    delay_left: Vec<f32>,
    delay_right: Vec<f32>,
    delay_index: usize,
    lowpass_left: f32,
    lowpass_right: f32,
    limiter: PeakLimiter,
    /// Reusable audio-thread scratch for JNI float array processing (zero steady-state allocs).
    pub scratch: Vec<f32>,
}

impl Default for SpatialEngine {
    fn default() -> Self {
        Self::new()
    }
}

impl SpatialEngine {
    pub fn new() -> Self {
        Self {
            sample_rate: 0,
            channel_count: 0,
            delay_left: Vec::new(),
            delay_right: Vec::new(),
            delay_index: 0,
            lowpass_left: 0.0,
            lowpass_right: 0.0,
            limiter: PeakLimiter::new(),
            scratch: Vec::new(),
        }
    }

    pub fn configure(&mut self, sample_rate: i32, channel_count: usize) {
        self.sample_rate = sample_rate;
        self.channel_count = channel_count;
        self.limiter.configure(sample_rate);
        if channel_count != 2 || sample_rate <= 0 {
            self.delay_left.clear();
            self.delay_right.clear();
            self.delay_index = 0;
            self.lowpass_left = 0.0;
            self.lowpass_right = 0.0;
            return;
        }
        let delay_samples = (((sample_rate as f32 * DELAY_MS / 1000.0) + 0.5).floor() as usize).max(1);
        if self.delay_left.len() != delay_samples {
            self.delay_left.resize(delay_samples, 0.0);
            self.delay_right.resize(delay_samples, 0.0);
        }
        self.flush();
    }

    pub fn flush(&mut self) {
        self.delay_left.fill(0.0);
        self.delay_right.fill(0.0);
        self.delay_index = 0;
        self.lowpass_left = 0.0;
        self.lowpass_right = 0.0;
        self.limiter.reset();
    }

    pub fn reset(&mut self) {
        self.delay_left.clear();
        self.delay_left.shrink_to_fit();
        self.delay_right.clear();
        self.delay_right.shrink_to_fit();
        self.delay_index = 0;
        self.lowpass_left = 0.0;
        self.lowpass_right = 0.0;
        self.channel_count = 0;
        self.sample_rate = 0;
        self.limiter.reset();
    }

    /// Processes interleaved Float32 samples in-place. Preserves dynamic headroom above +-1.0.
    /// Returns `true` if samples were modified, `false` if bypassed bit-exact.
    pub fn process_float(
        &mut self,
        enabled: bool,
        samples: &mut [f32],
        frame_count: usize,
        channel_count: usize,
    ) -> bool {
        if !enabled || frame_count == 0 || channel_count != 2 {
            return false;
        }
        let delay_size = self.delay_left.len();
        if delay_size == 0 {
            return false;
        }
        let total_samples = match frame_count.checked_mul(2) {
            Some(n) if n <= samples.len() => n,
            _ => return false,
        };

        let mut d_idx = self.delay_index;
        let mut lp_l = self.lowpass_left;
        let mut lp_r = self.lowpass_right;

        let mut idx = 0;
        while idx < total_samples {
            let left = samples[idx];
            let right = samples[idx + 1];

            let mid = (left + right) * 0.5;
            let side = (left - right) * 0.5 * WIDTH_GAIN;
            let mut widened_left = mid + side;
            let mut widened_right = mid - side;

            let delayed_right = self.delay_right[d_idx];
            let delayed_left = self.delay_left[d_idx];
            lp_l += LOWPASS_COEFF * (delayed_right - lp_l);
            lp_r += LOWPASS_COEFF * (delayed_left - lp_r);
            widened_left += lp_l * CROSSFEED_GAIN;
            widened_right += lp_r * CROSSFEED_GAIN;

            self.delay_left[d_idx] = left;
            self.delay_right[d_idx] = right;
            d_idx += 1;
            if d_idx == delay_size {
                d_idx = 0;
            }

            samples[idx] = widened_left * OUTPUT_GAIN;
            samples[idx + 1] = widened_right * OUTPUT_GAIN;
            idx += 2;
        }

        self.delay_index = d_idx;
        self.lowpass_left = lp_l;
        self.lowpass_right = lp_r;
        true
    }

    /// Processes stereo 16-bit native-endian PCM frames (`4 bytes/frame`) into `output`.
    pub fn process_pcm16(
        &mut self,
        enabled: bool,
        input: &[u8],
        output: &mut [u8],
        frame_count: usize,
    ) {
        let Some(byte_len) = frame_count.checked_mul(4) else {
            return;
        };
        if byte_len == 0 || byte_len > input.len() || byte_len > output.len() {
            return;
        }
        let delay_size = self.delay_left.len();
        if !enabled || delay_size == 0 {
            output[..byte_len].copy_from_slice(&input[..byte_len]);
            return;
        }

        let mut d_idx = self.delay_index;
        let mut lp_l = self.lowpass_left;
        let mut lp_r = self.lowpass_right;

        for f in 0..frame_count {
            let base = f * 4;
            let left = i16::from_ne_bytes([input[base], input[base + 1]]) as f32 * INV_16;
            let right = i16::from_ne_bytes([input[base + 2], input[base + 3]]) as f32 * INV_16;

            let mid = (left + right) * 0.5;
            let side = (left - right) * 0.5 * WIDTH_GAIN;
            let mut widened_left = mid + side;
            let mut widened_right = mid - side;

            let delayed_right = self.delay_right[d_idx];
            let delayed_left = self.delay_left[d_idx];
            lp_l += LOWPASS_COEFF * (delayed_right - lp_l);
            lp_r += LOWPASS_COEFF * (delayed_left - lp_r);
            widened_left += lp_l * CROSSFEED_GAIN;
            widened_right += lp_r * CROSSFEED_GAIN;

            self.delay_left[d_idx] = left;
            self.delay_right[d_idx] = right;
            d_idx += 1;
            if d_idx == delay_size {
                d_idx = 0;
            }

            let scaled_left = widened_left * OUTPUT_GAIN;
            let scaled_right = widened_right * OUTPUT_GAIN;
            let peak = scaled_left.abs().max(scaled_right.abs());
            let limiter_gain = self.limiter.gain_for(peak);

            let out_l = clamp_16_from_float(scaled_left * limiter_gain).to_ne_bytes();
            let out_r = clamp_16_from_float(scaled_right * limiter_gain).to_ne_bytes();
            output[base] = out_l[0];
            output[base + 1] = out_l[1];
            output[base + 2] = out_r[0];
            output[base + 3] = out_r[1];
        }

        self.delay_index = d_idx;
        self.lowpass_left = lp_l;
        self.lowpass_right = lp_r;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn disabled_is_bit_exact_bypass() {
        let mut engine = SpatialEngine::new();
        engine.configure(48_000, 2);
        let original = vec![0.12345_f32, -0.54321, 0.75, -0.25];
        let mut buf = original.clone();
        assert!(!engine.process_float(false, &mut buf, 2, 2));
        assert_eq!(buf, original);
    }

    #[test]
    fn enabled_widens_stereo_and_preserves_headroom() {
        let mut engine = SpatialEngine::new();
        engine.configure(48_000, 2);
        // Pure side signal: L=+0.8, R=-0.8 -> mid=0, side=0.8*2.5=2.0 -> output=1.64 (> 1.0 headroom)
        let mut buf = vec![0.8_f32, -0.8];
        assert!(engine.process_float(true, &mut buf, 1, 2));
        assert!((buf[0] - 0.8 * WIDTH_GAIN * OUTPUT_GAIN).abs() < 1e-5);
        assert!((buf[1] + 0.8 * WIDTH_GAIN * OUTPUT_GAIN).abs() < 1e-5);
    }

    #[test]
    fn mono_input_is_untouched() {
        let mut engine = SpatialEngine::new();
        engine.configure(48_000, 1);
        let mut buf = vec![0.5_f32, -0.5];
        assert!(!engine.process_float(true, &mut buf, 2, 1));
        assert_eq!(buf, vec![0.5, -0.5]);
    }
}
