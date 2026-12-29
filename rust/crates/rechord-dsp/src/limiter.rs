//! Instant-attack, smooth-release peak limiter shared by 16-bit EQ and Spatial processors.

/// Ceiling just below full scale so Float32 and 16-bit outputs round consistently.
pub const LIMITER_CEILING: f32 = 0.985;

/// Release time constant in seconds (100 ms: avoids bass-cycle modulation grit).
const RELEASE_SECONDS: f64 = 0.1;

#[derive(Debug, Clone)]
pub struct PeakLimiter {
    release_coef: f32,
    reduction: f32,
}

impl Default for PeakLimiter {
    fn default() -> Self {
        Self::new()
    }
}

impl PeakLimiter {
    pub fn new() -> Self {
        Self {
            release_coef: 1.0,
            reduction: 1.0,
        }
    }

    pub fn configure(&mut self, sample_rate: i32) {
        self.release_coef = if sample_rate <= 0 {
            1.0
        } else {
            (1.0 - (-1.0 / (RELEASE_SECONDS * sample_rate as f64)).exp()) as f32
        };
        self.reduction = 1.0;
    }

    pub fn reset(&mut self) {
        self.reduction = 1.0;
    }

    #[inline]
    pub fn gain_for(&mut self, peak: f32) -> f32 {
        let wanted = if peak > LIMITER_CEILING {
            LIMITER_CEILING / peak
        } else {
            1.0
        };
        self.reduction = if wanted < self.reduction {
            wanted
        } else {
            self.reduction + (wanted - self.reduction) * self.release_coef
        };
        self.reduction
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn limiter_attenuates_over_and_releases_smoothly() {
        let mut limiter = PeakLimiter::new();
        limiter.configure(48_000);
        let g0 = limiter.gain_for(2.0);
        assert!((g0 - LIMITER_CEILING / 2.0).abs() < 1e-6);
        let g1 = limiter.gain_for(0.0);
        assert!(g1 > g0 && g1 < 1.0);
        for _ in 0..48_000 {
            limiter.gain_for(0.0);
        }
        assert!(limiter.gain_for(0.0) > 0.999);
    }
}
