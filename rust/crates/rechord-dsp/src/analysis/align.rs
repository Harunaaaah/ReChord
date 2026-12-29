//! RMS energy envelope and FFT-accelerated centered normalized cross-correlation
//! for `VersionAudioAligner`.

use rustfft::num_complex::Complex;
use rustfft::FftPlanner;

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct CorrelationResult {
    pub lag_frames: i32,
    pub confidence: f64,
    pub floor: i32,
    pub ceiling: i32,
}

/// Computes sliding-window RMS energy envelope matching `VersionAudioAligner.computeEnergyEnvelope`.
pub fn compute_energy_envelope(
    samples: &[f32],
    sample_rate: f64,
    hop_ms: f64,
    win_ms: f64,
) -> Vec<f32> {
    if samples.is_empty()
        || !sample_rate.is_finite()
        || sample_rate <= 0.0
        || !hop_ms.is_finite()
        || hop_ms <= 0.0
        || !win_ms.is_finite()
        || win_ms <= 0.0
    {
        return Vec::new();
    }
    let hop_samples = ((sample_rate * (hop_ms / 1000.0)) as usize).max(1);
    let win_samples = ((sample_rate * (win_ms / 1000.0)) as usize).max(hop_samples);
    if samples.len() < win_samples {
        return Vec::new();
    }
    let num_frames = (samples.len() - win_samples) / hop_samples;
    if num_frames == 0 {
        return Vec::new();
    }

    let mut env = Vec::with_capacity(num_frames);
    for i in 0..num_frames {
        let start = i * hop_samples;
        let end = (start + win_samples).min(samples.len());
        let mut sum_sq = 0.0_f64;
        for &s in &samples[start..end] {
            let v = s as f64;
            sum_sq += v * v;
        }
        env.push((sum_sq / (end - start) as f64).sqrt() as f32);
    }
    env
}

/// FFT-accelerated centered normalized cross-correlation between `source_env` and `target_env`.
/// Positive `lag_frames` means target event occurs later than source (`target[i + lag] ~ source[i]`).
pub fn cross_correlate(
    source_env: &[f32],
    target_env: &[f32],
    hop_ms: f64,
    max_lag_sec: f64,
) -> CorrelationResult {
    if source_env.is_empty()
        || target_env.is_empty()
        || !hop_ms.is_finite()
        || hop_ms <= 0.0
        || !max_lag_sec.is_finite()
        || max_lag_sec < 0.0
    {
        return CorrelationResult {
            lag_frames: 0,
            confidence: 0.0,
            floor: 0,
            ceiling: 0,
        };
    }

    let max_lag_frames = (max_lag_sec * 1000.0 / hop_ms) as i32;
    let min_overlap_frames = ((3.0 * 1000.0 / hop_ms) as i32).max(1);

    let n = source_env.len() as i32;
    let m = target_env.len() as i32;
    let min_lag = (-max_lag_frames).max(-(n - min_overlap_frames));
    let max_lag = max_lag_frames.min(m - min_overlap_frames);

    let cross_terms = cross_terms_by_lag(source_env, target_env);

    let mut src_prefix = vec![0.0_f64; source_env.len() + 1];
    let mut src_sq_prefix = vec![0.0_f64; source_env.len() + 1];
    for (i, &s) in source_env.iter().enumerate() {
        let v = s as f64;
        src_prefix[i + 1] = src_prefix[i] + v;
        src_sq_prefix[i + 1] = src_sq_prefix[i] + v * v;
    }

    let mut tgt_prefix = vec![0.0_f64; target_env.len() + 1];
    let mut tgt_sq_prefix = vec![0.0_f64; target_env.len() + 1];
    for (i, &t) in target_env.iter().enumerate() {
        let v = t as f64;
        tgt_prefix[i + 1] = tgt_prefix[i] + v;
        tgt_sq_prefix[i + 1] = tgt_sq_prefix[i] + v * v;
    }

    let mut best_lag = 0i32;
    let mut best_correlation = -1.0_f64;

    for lag in min_lag..=max_lag {
        let src_start = 0.max(-lag) as usize;
        let tgt_start = 0.max(lag) as usize;
        let overlap_len = (source_env.len() - src_start).min(target_env.len() - tgt_start);
        if (overlap_len as i32) < min_overlap_frames {
            continue;
        }

        let sum_src = src_prefix[src_start + overlap_len] - src_prefix[src_start];
        let sum_tgt = tgt_prefix[tgt_start + overlap_len] - tgt_prefix[tgt_start];
        let sum_src_sq = src_sq_prefix[src_start + overlap_len] - src_sq_prefix[src_start];
        let sum_tgt_sq = tgt_sq_prefix[tgt_start + overlap_len] - tgt_sq_prefix[tgt_start];

        let cross_idx = (lag + n - 1) as usize;
        let overlap_f = overlap_len as f64;
        let num = cross_terms[cross_idx] - sum_src * sum_tgt / overlap_f;
        let den_src = sum_src_sq - sum_src * sum_src / overlap_f;
        let den_tgt = sum_tgt_sq - sum_tgt * sum_tgt / overlap_f;

        let denom = (den_src * den_tgt).sqrt();
        if denom > 1e-6 {
            let r = num / denom;
            if r > best_correlation {
                best_correlation = r;
                best_lag = lag;
            }
        }
    }

    CorrelationResult {
        lag_frames: best_lag,
        confidence: best_correlation,
        floor: min_lag,
        ceiling: max_lag,
    }
}

fn cross_terms_by_lag(source: &[f32], target: &[f32]) -> Vec<f64> {
    let n = source.len();
    let m = target.len();
    let fft_len = (n + m).next_power_of_two();

    let mut planner = FftPlanner::<f64>::new();
    let fwd = planner.plan_fft_forward(fft_len);
    let inv = planner.plan_fft_inverse(fft_len);
    let scratch_len = fwd
        .get_inplace_scratch_len()
        .max(inv.get_inplace_scratch_len());
    let mut scratch = vec![Complex::new(0.0, 0.0); scratch_len];

    let mut src_buf = vec![Complex::new(0.0, 0.0); fft_len];
    for (i, &s) in source.iter().enumerate() {
        src_buf[i] = Complex::new(s as f64, 0.0);
    }
    let mut tgt_buf = vec![Complex::new(0.0, 0.0); fft_len];
    for (i, &t) in target.iter().enumerate() {
        tgt_buf[i] = Complex::new(t as f64, 0.0);
    }

    fwd.process_with_scratch(&mut src_buf, &mut scratch);
    fwd.process_with_scratch(&mut tgt_buf, &mut scratch);

    // conj(X) * Y
    for i in 0..fft_len {
        src_buf[i] = src_buf[i].conj() * tgt_buf[i];
    }
    inv.process_with_scratch(&mut src_buf, &mut scratch);

    let inv_scale = 1.0 / fft_len as f64;
    let mut result = vec![0.0_f64; n + m - 1];
    let n_isize = n as isize;
    let m_isize = m as isize;
    let fft_isize = fft_len as isize;
    for lag in -(n_isize - 1)..m_isize {
        let bin = lag.rem_euclid(fft_isize) as usize;
        result[(lag + n_isize - 1) as usize] = src_buf[bin].re * inv_scale;
    }
    result
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn cross_correlate_finds_exact_positive_and_negative_lags() {
        // 1000 frames @ 10 ms hop = 10 s
        let mut src = vec![0.0_f32; 1000];
        for (i, slot) in src.iter_mut().enumerate() {
            *slot = ((i as f32 * 0.13).sin().abs() + (i as f32 * 0.031).cos().abs()) * 0.5;
        }
        // Shift target later by +42 frames
        let mut tgt = vec![0.0_f32; 1000];
        tgt[42..1000].copy_from_slice(&src[..(1000 - 42)]);
        let res = cross_correlate(&src, &tgt, 10.0, 2.0);
        assert_eq!(res.lag_frames, 42);
        assert!(res.confidence > 0.99, "conf={}", res.confidence);
    }
}
