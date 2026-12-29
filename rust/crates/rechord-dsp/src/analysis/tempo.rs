/*
 * Ported from Orchard (https://github.com/SFG5453/Orchard).
 *
 * Copyright (C) 2026 SFG545 (original Orchard implementation)
 * Copyright (C) 2026 Kushagra Singh (BitChord adaptation)
 * Copyright (C) 2026 ReChord Contributors (Rust port)
 *
 * Orchard's original source is licensed under the GNU Affero General Public
 * License, version 3 or later. Per AGPLv3 section 13, this file is combined
 * here into ReChord -- a work licensed under the GNU Affero General Public
 * License, version 3 or later -- and remains itself governed by the AGPLv3
 * as part of that combination.
 *
 * This program is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero
 * General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */

//! Offline tempo and beat-grid estimation via spectral-flux autocorrelation and a two-pass
//! phase-locked tracking loop.

use std::f64::consts::PI;

use rustfft::num_complex::Complex;
use rustfft::FftPlanner;

const MAX_ENVELOPE_SECONDS: f64 = 1200.0;
const MAX_TEMPO_SEARCH_SECONDS: f64 = 180.0;
const LOW_BAND_HZ: f64 = 150.0;

#[derive(Debug, Clone, Default)]
pub struct TempoResult {
    pub bpm: f64,
    pub beat_interval: f64,
    pub first_beat: f64,
    pub confidence: f64,
    pub beats: Vec<f64>,
    pub downbeats: Vec<f64>,
}

struct OnsetEnvelopes {
    full: Vec<f64>,
    low: Vec<f64>,
}

fn normalize_envelope(envelope: &mut [f64], frames_per_second: f64) {
    if envelope.is_empty() {
        return;
    }
    let radius = ((frames_per_second * 0.35) as usize).max(2);
    let mut prefix = vec![0.0_f64; envelope.len() + 1];
    for (i, &v) in envelope.iter().enumerate() {
        prefix[i + 1] = prefix[i] + v;
    }
    let mut peak = 0.0_f64;
    for i in 0..envelope.len() {
        let left = i.saturating_sub(radius);
        let right = (i + radius + 1).min(envelope.len());
        let local_mean = (prefix[right] - prefix[left]) / (right - left).max(1) as f64;
        let v = (envelope[i] - local_mean * 1.08).max(0.0);
        envelope[i] = v;
        if v > peak {
            peak = v;
        }
    }
    if peak > 0.0 {
        for v in envelope.iter_mut() {
            *v = (*v / peak).sqrt();
        }
    }
}

fn onset_envelope(
    samples: &[f32],
    sample_rate: f64,
    frame_size: usize,
    hop_size: usize,
) -> OnsetEnvelopes {
    let maximum_samples = samples
        .len()
        .min((sample_rate * MAX_ENVELOPE_SECONDS) as usize);
    if maximum_samples < frame_size {
        return OnsetEnvelopes {
            full: Vec::new(),
            low: Vec::new(),
        };
    }

    let frame_count = 1 + (maximum_samples - frame_size) / hop_size;
    let low_band_bins = ((LOW_BAND_HZ * frame_size as f64 / sample_rate) as usize)
        .max(2)
        .min(frame_size / 2);

    let mut full = vec![0.0_f64; frame_count];
    let mut low = vec![0.0_f64; frame_count];
    let mut previous = vec![0.0_f64; frame_size / 2];

    let mut planner = FftPlanner::<f64>::new();
    let fft = planner.plan_fft_forward(frame_size);
    let mut fft_scratch = vec![Complex::new(0.0, 0.0); fft.get_inplace_scratch_len()];
    let mut spectrum = vec![Complex::new(0.0, 0.0); frame_size];

    // Symmetric Hann window matching `tempo_analysis.cpp`.
    let window: Vec<f64> = (0..frame_size)
        .map(|i| 0.5 - 0.5 * (2.0 * PI * i as f64 / (frame_size - 1) as f64).cos())
        .collect();

    for frame in 0..frame_count {
        let start = frame * hop_size;
        for index in 0..frame_size {
            spectrum[index] = Complex::new(samples[start + index] as f64 * window[index], 0.0);
        }
        fft.process_with_scratch(&mut spectrum, &mut fft_scratch);

        let mut flux = 0.0_f64;
        let mut low_flux = 0.0_f64;
        for bin in 1..(frame_size / 2) {
            let magnitude = spectrum[bin].norm().ln_1p();
            let rise = (magnitude - previous[bin]).max(0.0);
            flux += rise;
            if bin < low_band_bins {
                low_flux += rise;
            }
            previous[bin] = magnitude;
        }
        full[frame] = flux;
        low[frame] = low_flux;
    }

    let frames_per_second = sample_rate / hop_size as f64;
    normalize_envelope(&mut full, frames_per_second);
    normalize_envelope(&mut low, frames_per_second);
    OnsetEnvelopes { full, low }
}

fn correlation(values: &[f64], lag: usize, limit: usize) -> f64 {
    let length = limit.min(values.len());
    if lag == 0 || lag >= length {
        return 0.0;
    }
    let mut cross = 0.0_f64;
    let mut left_energy = 0.0_f64;
    let mut right_energy = 0.0_f64;
    for index in lag..length {
        let left = values[index];
        let right = values[index - lag];
        cross += left * right;
        left_energy += left * left;
        right_energy += right * right;
    }
    cross / (left_energy * right_energy).max(1e-12).sqrt()
}

fn sample_envelope(values: &[f64], position: f64) -> f64 {
    if values.len() < 2 || position < 0.0 || position >= (values.len() - 1) as f64 {
        return 0.0;
    }
    let left = position as usize;
    let fraction = position - left as f64;
    values[left] * (1.0 - fraction) + values[left + 1] * fraction
}

fn metrical_prior(bpm: f64) -> f64 {
    if !bpm.is_finite() || bpm <= 0.0 {
        return 0.0;
    }
    let octaves = (bpm / 120.0).log2() / 0.7;
    (-0.5 * octaves * octaves).exp()
}

pub fn analyze_tempo(
    samples: &[f32],
    sample_rate: f64,
    duration: f64,
    audible_start: f64,
) -> TempoResult {
    let mut result = TempoResult::default();
    const FRAME_SIZE: usize = 512;
    const HOP_SIZE: usize = 128;

    let envelopes = onset_envelope(samples, sample_rate, FRAME_SIZE, HOP_SIZE);
    let envelope = &envelopes.full;
    if envelope.len() < 64 {
        return result;
    }

    let frames_per_second = sample_rate / HOP_SIZE as f64;
    let search_limit = envelope
        .len()
        .min((frames_per_second * MAX_TEMPO_SEARCH_SECONDS) as usize);
    let minimum_lag = ((frames_per_second * 60.0 / 200.0).floor() as usize).max(2);
    let maximum_lag = (frames_per_second * 60.0 / 70.0).ceil() as usize;
    if maximum_lag < minimum_lag {
        return result;
    }

    let mut scores = vec![0.0_f64; maximum_lag + 1];
    let mut best_lag = minimum_lag;
    for lag in minimum_lag..=maximum_lag {
        let bpm = frames_per_second * 60.0 / lag as f64;
        let tempo_prior = (-((bpm - 118.0) / 75.0).powi(2)).exp();
        scores[lag] = correlation(envelope, lag, search_limit)
            + 0.42 * correlation(envelope, lag * 2, search_limit)
            + 0.08 * tempo_prior;
        if scores[lag] > scores[best_lag] {
            best_lag = lag;
        }
    }

    // Resolve metrical level against half and double lag.
    {
        let mut best_metrical = -1.0_f64;
        let mut metrical_lag = best_lag;
        for ratio in [0.5_f64, 1.0, 2.0] {
            let candidate = (best_lag as f64 * ratio).round() as usize;
            if candidate < minimum_lag || candidate > maximum_lag {
                continue;
            }
            let bpm = frames_per_second * 60.0 / candidate as f64;
            let score = correlation(envelope, candidate, search_limit) * metrical_prior(bpm);
            if score > best_metrical {
                best_metrical = score;
                metrical_lag = candidate;
            }
        }
        best_lag = metrical_lag;
    }

    let mut refined_lag = best_lag as f64;
    if best_lag > minimum_lag && best_lag < maximum_lag {
        let left = correlation(envelope, best_lag - 1, search_limit);
        let center = correlation(envelope, best_lag, search_limit);
        let right = correlation(envelope, best_lag + 1, search_limit);
        let denominator = left - 2.0 * center + right;
        if denominator.abs() > 1e-9 {
            refined_lag += (0.5 * (left - right) / denominator).clamp(-0.5, 0.5);
        }
    }

    let estimate_phase = |lag: f64, limit: usize| -> (usize, f64) {
        let phase_count = (lag.round() as usize).max(1);
        let end = limit.min(envelope.len()) as f64;
        let mut best_score = -1.0_f64;
        let mut best = 0usize;
        for phase in 0..phase_count {
            let mut score = 0.0_f64;
            let mut count = 0usize;
            let mut position = phase as f64;
            while position < end {
                score += sample_envelope(envelope, position);
                count += 1;
                position += lag;
            }
            score /= count.max(1) as f64;
            if score > best_score {
                best_score = score;
                best = phase;
            }
        }
        (best, best_score)
    };

    const PHASE_SEARCH_SECONDS: f64 = 30.0;
    let (mut best_phase, mut best_phase_score) =
        estimate_phase(refined_lag, (frames_per_second * PHASE_SEARCH_SECONDS) as usize);

    let anchor_first_beat = |phase: usize, lag: f64| -> f64 {
        let interval_seconds = lag / frames_per_second;
        let mut first = phase as f64 / frames_per_second;
        while first + interval_seconds < audible_start - 0.15 {
            first += interval_seconds;
        }
        while first > audible_start + interval_seconds {
            first -= interval_seconds;
        }
        first.max(0.0)
    };
    result.first_beat = anchor_first_beat(best_phase, refined_lag);

    let envelope_end = (envelope.len() - 1) as f64;
    let last_frame = duration * frames_per_second;

    struct TrackedGrid {
        beats: Vec<f64>,
        intervals: Vec<f64>,
    }

    let track = |start_lag: f64, first_beat_sec: f64| -> TrackedGrid {
        let mut grid = TrackedGrid {
            beats: Vec::new(),
            intervals: Vec::new(),
        };
        let search_radius = start_lag * 0.25;
        const PHASE_GAIN: f64 = 0.20;
        const INTERVAL_GAIN: f64 = 0.01;
        let max_interval_drift = start_lag * 0.03;

        let mut position = first_beat_sec * frames_per_second;
        let mut interval = start_lag;

        while position <= last_frame + 1e-6 {
            grid.beats.push(position.max(0.0));
            let predicted = position + interval;
            if predicted > last_frame + 1e-6 {
                break;
            }

            if predicted + search_radius < envelope_end {
                let mut best_value = -1.0_f64;
                let mut best_offset = 0.0_f64;
                let low = (predicted - search_radius).floor().max(0.0) as usize;
                let high = ((predicted + search_radius).ceil() as usize).min(envelope.len() - 1);
                for (frame, &val) in envelope.iter().enumerate().take(high + 1).skip(low) {
                    if val > best_value {
                        best_value = val;
                        best_offset = frame as f64;
                    }
                }
                if best_value > 0.15 {
                    let index = best_offset as usize;
                    if index > 0 && index + 1 < envelope.len() {
                        let left = envelope[index - 1];
                        let center = envelope[index];
                        let right = envelope[index + 1];
                        let denominator = left - 2.0 * center + right;
                        if denominator.abs() > 1e-9 {
                            best_offset += (0.5 * (left - right) / denominator).clamp(-0.5, 0.5);
                        }
                    }
                    let error = best_offset - predicted;
                    position = predicted + PHASE_GAIN * error;
                    interval = (interval + INTERVAL_GAIN * error).clamp(
                        start_lag - max_interval_drift,
                        start_lag + max_interval_drift,
                    );
                    grid.intervals.push(interval);
                    continue;
                }
            }
            position = predicted;
        }
        grid
    };

    let learning = track(refined_lag, result.first_beat);
    let grid = if learning.intervals.len() >= 8 {
        let mut sorted = learning.intervals;
        let mid = sorted.len() / 2;
        sorted.select_nth_unstable_by(mid, |a, b| a.total_cmp(b));
        let locked = sorted[mid];
        if locked > 0.0 {
            refined_lag = locked;
        }
        let (p, s) = estimate_phase(refined_lag, envelope.len());
        best_phase = p;
        best_phase_score = s;
        result.first_beat = anchor_first_beat(best_phase, refined_lag);
        track(refined_lag, result.first_beat)
    } else {
        learning
    };

    result.beats.reserve(grid.beats.len());
    for frame in grid.beats {
        result.beats.push(frame / frames_per_second);
    }
    result.bpm = frames_per_second * 60.0 / refined_lag;
    result.beat_interval = 60.0 / result.bpm;

    let mut downbeat_offset = 0usize;
    let mut downbeat_score = -1.0_f64;
    for offset in 0..4 {
        let mut low_score = 0.0_f64;
        let mut full_score = 0.0_f64;
        let mut count = 0usize;
        let mut beat = offset;
        while beat < result.beats.len() && beat < 256 {
            let pos_frames = result.beats[beat] * frames_per_second;
            low_score += sample_envelope(&envelopes.low, pos_frames);
            full_score += sample_envelope(envelope, pos_frames);
            count += 1;
            beat += 4;
        }
        let score = (low_score + 0.4 * full_score) / count.max(1) as f64;
        if score > downbeat_score {
            downbeat_score = score;
            downbeat_offset = offset;
        }
    }
    let mut beat = downbeat_offset;
    while beat < result.beats.len() {
        result.downbeats.push(result.beats[beat]);
        beat += 4;
    }

    let frame_centre_seconds = FRAME_SIZE as f64 / (2.0 * sample_rate);
    result.first_beat += frame_centre_seconds;
    for b in &mut result.beats {
        *b += frame_centre_seconds;
    }
    for db in &mut result.downbeats {
        *db += frame_centre_seconds;
    }

    let mut runner_up = 0.0_f64;
    for (lag, &sc) in scores.iter().enumerate().take(maximum_lag + 1).skip(minimum_lag) {
        if lag.abs_diff(best_lag) > 2 && sc > runner_up {
            runner_up = sc;
        }
    }
    let separation = (scores[best_lag] - runner_up) / scores[best_lag].max(0.05);
    result.confidence =
        (0.35 * scores[best_lag] + 0.35 * best_phase_score + 0.3 * separation.max(0.0))
            .clamp(0.0, 1.0);
    if !result.bpm.is_finite() || result.bpm < 60.0 || result.bpm > 220.0 {
        return TempoResult::default();
    }
    result
}
