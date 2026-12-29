//! Streaming 3-band DJ waveform peak envelope builder (low/mid/high crossover + 97th-percentile
//! normalization) matching `MixWaveform.kt`.

use std::f64::consts::PI;

const LOW_HZ: f64 = 200.0;
const HIGH_HZ: f64 = 2_500.0;
const WARM_UP_SECONDS: f64 = 0.05;

pub struct MixWaveformBuilder {
    from_seconds: f64,
    warm_from: f64,
    bins: usize,
    bins_per_second: f64,
    low: Vec<f32>,
    mid: Vec<f32>,
    high: Vec<f32>,
    configured_rate: i32,
    low_a: f32,
    high_a: f32,
    l1: f32,
    l2: f32,
    h1: f32,
    h2: f32,
}

impl MixWaveformBuilder {
    pub fn new(from_seconds: f64, to_seconds: f64, bins: usize) -> Option<Self> {
        if bins == 0
            || !from_seconds.is_finite()
            || !to_seconds.is_finite()
            || to_seconds <= from_seconds
        {
            return None;
        }
        let span = to_seconds - from_seconds;
        Some(Self {
            from_seconds,
            warm_from: from_seconds - WARM_UP_SECONDS,
            bins,
            bins_per_second: bins as f64 / span,
            low: vec![0.0; bins],
            mid: vec![0.0; bins],
            high: vec![0.0; bins],
            configured_rate: 0,
            low_a: 0.0,
            high_a: 0.0,
            l1: 0.0,
            l2: 0.0,
            h1: 0.0,
            h2: 0.0,
        })
    }

    pub fn push_chunk(&mut self, samples: &[f32], at_seconds: f64, sample_rate: i32) {
        if sample_rate <= 0 || samples.is_empty() || !at_seconds.is_finite() {
            return;
        }
        let rate_f = sample_rate as f64;
        if at_seconds + samples.len() as f64 / rate_f < self.warm_from {
            return;
        }
        if sample_rate != self.configured_rate {
            self.configured_rate = sample_rate;
            self.low_a = (1.0 - (-2.0 * PI * LOW_HZ / rate_f).exp()) as f32;
            self.high_a = (1.0 - (-2.0 * PI * HIGH_HZ / rate_f).exp()) as f32;
        }
        let first_bin = (at_seconds - self.from_seconds) * self.bins_per_second;
        let bin_step = self.bins_per_second / rate_f;
        let low_a = self.low_a;
        let high_a = self.high_a;
        let mut l1 = self.l1;
        let mut l2 = self.l2;
        let mut h1 = self.h1;
        let mut h2 = self.h2;

        for (index, &x) in samples.iter().enumerate() {
            l1 += low_a * (x - l1);
            l2 += low_a * (l1 - l2);
            h1 += high_a * (x - h1);
            h2 += high_a * (h1 - h2);
            let position = first_bin + index as f64 * bin_step;
            if position < 0.0 {
                continue;
            }
            let bin = position as usize;
            if bin >= self.bins {
                break;
            }
            let lo = l2.abs();
            let mi = (h2 - l2).abs();
            let hi = (x - h2).abs();
            if lo > self.low[bin] {
                self.low[bin] = lo;
            }
            if mi > self.mid[bin] {
                self.mid[bin] = mi;
            }
            if hi > self.high[bin] {
                self.high[bin] = hi;
            }
        }
        self.l1 = l1;
        self.l2 = l2;
        self.h1 = h1;
        self.h2 = h2;
    }

    /// Normalizes all 3 bands by their 97th percentile and returns `[low..mid..high]` concatenated
    /// (`3 * bins` floats).
    pub fn finish(&mut self) -> Vec<f32> {
        normalize_band(&mut self.low, 1.0);
        normalize_band(&mut self.mid, 0.82);
        normalize_band(&mut self.high, 0.5);
        let mut out = Vec::with_capacity(self.bins * 3);
        out.extend_from_slice(&self.low);
        out.extend_from_slice(&self.mid);
        out.extend_from_slice(&self.high);
        out
    }
}

fn normalize_band(band: &mut [f32], ceiling: f32) {
    let mut positive: Vec<f32> = band.iter().copied().filter(|&v| v > 0.0).collect();
    if positive.is_empty() {
        return;
    }
    positive.sort_by(|a, b| a.total_cmp(b));
    let idx = ((positive.len() as f64 * 0.97) as usize).min(positive.len() - 1);
    let reference = positive[idx];
    if reference <= 1e-6 {
        return;
    }
    let max_val = ceiling * 1.08;
    for v in band.iter_mut() {
        *v = (*v / reference * ceiling).min(max_val);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn three_band_waveform_separates_bass_and_treble_and_normalizes() {
        let mut builder = MixWaveformBuilder::new(0.0, 1.0, 20).unwrap();
        let sr = 44_100;
        let samples: Vec<f32> = (0..sr)
            .map(|i| {
                let t = i as f64 / sr as f64;
                let bass = (2.0 * PI * 80.0 * t).sin() as f32 * 0.5;
                let high = (2.0 * PI * 8000.0 * t).sin() as f32 * 0.5;
                bass + high
            })
            .collect();
        builder.push_chunk(&samples, 0.0, sr);
        let flat = builder.finish();
        assert_eq!(flat.len(), 60);
        let low = &flat[0..20];
        let high = &flat[40..60];
        assert!(low[10] > 0.8, "low band normalized to ~1.0, got {}", low[10]);
        assert!(high[10] > 0.4, "high band normalized to ~0.5, got {}", high[10]);
    }
}
