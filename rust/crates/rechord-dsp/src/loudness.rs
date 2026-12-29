//! Per-player loudness normalization, crossfade blend trim, and peak catcher limiter.
//!
//! Zero heap allocations on the audio thread (`process_float`).
//! Bit-exact idle bypass when parked (`!hold_limiter && target_gain == 1.0 && target_trim >= 1.0`).

const LIMIT: f32 = 0.985;
pub const MIN_TRIM: f32 = 0.5;
const GLIDE_SECONDS: f64 = 0.04;
const RELEASE_SECONDS: f64 = 0.08;
const SETTLED: f32 = 1e-4;
const PARK_REDUCTION: f32 = 0.97;

pub struct LoudnessEngine {
    sample_rate: i32,
    channel_count: usize,
    current_gain: f32,
    current_trim: f32,
    reduction: f32,
    glide_coef: f32,
    release_coef: f32,
    snap: bool,
    pub scratch: Vec<f32>,
}

impl Default for LoudnessEngine {
    fn default() -> Self {
        Self::new()
    }
}

impl LoudnessEngine {
    pub fn new() -> Self {
        Self {
            sample_rate: 0,
            channel_count: 0,
            current_gain: 1.0,
            current_trim: 1.0,
            reduction: 1.0,
            glide_coef: 1.0,
            release_coef: 1.0,
            snap: true,
            scratch: Vec::new(),
        }
    }

    pub fn on_stream_boundary(&mut self) {
        self.snap = true;
    }

    pub fn configure(&mut self, sample_rate: i32, channel_count: usize) {
        self.sample_rate = sample_rate;
        self.channel_count = channel_count;
        self.current_gain = 1.0;
        self.current_trim = 1.0;
        self.reduction = 1.0;
        self.glide_coef = coefficient(GLIDE_SECONDS, sample_rate);
        self.release_coef = coefficient(RELEASE_SECONDS, sample_rate);
        self.snap = false;
    }

    pub fn flush(&mut self) {
        self.current_gain = 1.0;
        self.current_trim = 1.0;
        self.reduction = 1.0;
        self.snap = false;
    }

    pub fn reset(&mut self) {
        self.sample_rate = 0;
        self.channel_count = 0;
        self.current_gain = 1.0;
        self.current_trim = 1.0;
        self.reduction = 1.0;
        self.snap = false;
    }

    /// Processes interleaved Float32 samples in-place.
    /// Returns `true` if samples were touched, `false` if bypassed bit-exact.
    pub fn process_float(
        &mut self,
        samples: &mut [f32],
        frame_count: usize,
        target_gain: f32,
        target_trim: f32,
        hold_limiter: bool,
        snap_override: bool,
    ) -> bool {
        let channels = self.channel_count;
        if frame_count == 0 || channels < 1 || self.sample_rate <= 0 {
            return false;
        }
        let Some(total) = frame_count.checked_mul(channels) else {
            return false;
        };
        if total > samples.len() {
            return false;
        }

        let target_gain = if target_gain.is_finite() {
            target_gain
        } else {
            1.0
        };
        let target_trim = if target_trim.is_finite() {
            target_trim.clamp(MIN_TRIM, 1.0)
        } else {
            1.0
        };

        if self.snap || snap_override {
            self.current_gain = target_gain;
            self.current_trim = target_trim;
            self.snap = false;
        }

        if !hold_limiter
            && target_gain == 1.0
            && target_trim >= 1.0
            && (self.current_gain - 1.0).abs() < SETTLED
            && self.current_trim >= 1.0 - SETTLED
            && self.reduction >= PARK_REDUCTION
        {
            self.current_gain = 1.0;
            self.current_trim = 1.0;
            self.reduction = 1.0;
            return false;
        }

        let mut gain = self.current_gain;
        let mut trim = self.current_trim;
        let mut gr = self.reduction;
        let glide_coef = self.glide_coef;
        let release_coef = self.release_coef;

        let mut index = 0usize;
        for _ in 0..frame_count {
            gain += (target_gain - gain) * glide_coef;
            trim += (target_trim - trim) * glide_coef;
            let scale = gain * trim;
            let mut peak = 0.0_f32;
            for ch in 0..channels {
                let mag = samples[index + ch].abs();
                if mag > peak {
                    peak = mag;
                }
            }
            peak *= scale;
            let wanted = if peak > LIMIT { LIMIT / peak } else { 1.0 };
            gr = if wanted < gr {
                wanted
            } else {
                gr + (wanted - gr) * release_coef
            };
            let applied = scale * gr;
            for ch in 0..channels {
                samples[index + ch] *= applied;
            }
            index += channels;
        }

        self.current_gain = gain;
        self.current_trim = trim;
        self.reduction = gr;
        true
    }
}

#[inline]
fn coefficient(seconds: f64, rate: i32) -> f32 {
    if rate <= 0 {
        1.0
    } else {
        (1.0 - (-1.0 / (seconds * rate as f64)).exp()) as f32
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn unity_idle_loudness_is_bit_exact_bypass() {
        let mut engine = LoudnessEngine::new();
        engine.configure(48_000, 2);
        let orig = vec![0.25_f32, -0.75, 0.9999, -0.9999];
        let mut buf = orig.clone();
        assert!(!engine.process_float(&mut buf, 2, 1.0, 1.0, false, false));
        assert_eq!(buf, orig);
    }

    #[test]
    fn loudness_limits_peaks_below_ceiling() {
        let mut engine = LoudnessEngine::new();
        engine.configure(48_000, 2);
        let mut buf = vec![0.8_f32, -0.8, 0.9, -0.9];
        assert!(engine.process_float(&mut buf, 2, 2.0, 1.0, false, false));
        for s in &buf {
            assert!(s.abs() <= LIMIT + 1e-5, "exceeded ceiling: {s}");
        }
    }

    #[test]
    fn late_gain_figure_glides_in_rather_than_snapping() {
        let mut engine = LoudnessEngine::new();
        engine.configure(44_100, 2);
        // Block 1 at unity consumes initial snap and stays parked
        let mut b1 = vec![0.8_f32; 4096 * 2];
        assert!(!engine.process_float(&mut b1, 4096, 1.0, 1.0, false, true));
        // Block 2 introduces late gain=0.5 without snap: first sample glides from 1.0, not 0.5
        let mut b2 = vec![0.8_f32; 4096 * 2];
        assert!(engine.process_float(&mut b2, 4096, 0.5, 1.0, false, false));
        assert!(b2[0] > 0.75, "expected smooth glide from 0.8, got {}", b2[0]);
        assert!(
            (b2[b2.len() - 1] - 0.4).abs() < 0.05,
            "expected glide toward 0.4, got {}",
            b2[b2.len() - 1]
        );
    }
}
