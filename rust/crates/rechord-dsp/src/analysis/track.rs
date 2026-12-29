/*
 * Ported from Orchard (https://github.com/SFG5453/Orchard), whose native
 * analyzer this file is adapted from almost unchanged: the mix-out budget,
 * phrase detection and cue scoring below were tuned against real material,
 * and reimplementing them from a description would produce different numbers
 * that ReChord's transition policy is not calibrated for.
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

//! Offline whole-track DSP analyzer: RMS envelopes, tempo/downbeats, Krumhansl-Schmuckler key,
//! spectral bands, vocal activity curve, 8-bar phrase structure, and JSON serialization.

use std::f64::consts::PI;

use rustfft::num_complex::Complex;
use rustfft::FftPlanner;
use serde::Serialize;

use crate::analysis::tempo::analyze_tempo;

pub const ANALYSIS_SAMPLE_RATE: f64 = 11_025.0;

#[derive(Debug, Clone, Copy)]
pub struct EnergyPoint {
    pub time: f64,
    pub energy: f64,
}

#[derive(Debug, Clone)]
pub struct Phrase {
    pub start: f64,
    pub end: f64,
    pub kind: String,
    pub confidence: f64,
}

#[derive(Debug, Clone)]
pub struct MixCuePoint {
    pub time: f64,
    pub score: f64,
    pub kind: String,
}

#[derive(Debug, Clone)]
pub struct AnalysisResult {
    pub duration: f64,
    pub bpm: f64,
    pub beat_interval: f64,
    pub first_beat: f64,
    pub beat_confidence: f64,
    pub beats: Vec<f64>,
    pub downbeats: Vec<f64>,
    pub phrase_boundaries: Vec<f64>,
    pub phrases: Vec<Phrase>,
    pub key: String,
    pub key_confidence: f64,
    pub chroma: Vec<f64>,
    pub audible_start_time: f64,
    pub pickup_time: f64,
    pub pickup_confidence: f64,
    pub mix_in_time: f64,
    pub mix_in_confidence: f64,
    pub intro_end_time: f64,
    pub outro_start_time: f64,
    pub content_end_time: f64,
    pub mix_out_time: f64,
    pub loudness_lufs: f64,
    pub peak_dbfs: f64,
    pub dynamic_range_db: f64,
    pub energy_curve: Vec<EnergyPoint>,
    pub low_energy_curve: Vec<EnergyPoint>,
    pub mid_energy_curve: Vec<EnergyPoint>,
    pub high_energy_curve: Vec<EnergyPoint>,
    pub vocal_activity_mask: Vec<f64>,
    pub mix_in_candidates: Vec<MixCuePoint>,
    pub mix_out_candidates: Vec<MixCuePoint>,
    pub vocal_probability: f64,
}

impl Default for AnalysisResult {
    fn default() -> Self {
        Self {
            duration: 0.0,
            bpm: 0.0,
            beat_interval: 0.0,
            first_beat: 0.0,
            beat_confidence: 0.0,
            beats: Vec::new(),
            downbeats: Vec::new(),
            phrase_boundaries: Vec::new(),
            phrases: Vec::new(),
            key: String::new(),
            key_confidence: 0.0,
            chroma: Vec::new(),
            audible_start_time: 0.0,
            pickup_time: 0.0,
            pickup_confidence: 0.0,
            mix_in_time: 0.0,
            mix_in_confidence: 0.0,
            intro_end_time: 0.0,
            outro_start_time: 0.0,
            content_end_time: 0.0,
            mix_out_time: 0.0,
            loudness_lufs: -70.0,
            peak_dbfs: -70.0,
            dynamic_range_db: 0.0,
            energy_curve: Vec::new(),
            low_energy_curve: Vec::new(),
            mid_energy_curve: Vec::new(),
            high_energy_curve: Vec::new(),
            vocal_activity_mask: Vec::new(),
            mix_in_candidates: Vec::new(),
            mix_out_candidates: Vec::new(),
            vocal_probability: 0.0,
        }
    }
}

struct EnvelopeResult {
    window_seconds: f64,
    noise_floor: f64,
    reference: f64,
    threshold: f64,
    audible_start: f64,
    pickup_confidence: f64,
    content_end: f64,
    levels: Vec<f64>,
}

fn to_db(value: f64) -> f64 {
    if value > 1e-9 {
        20.0 * value.log10()
    } else {
        -70.0
    }
}

fn percentile(mut values: Vec<f64>, ratio: f64) -> f64 {
    if values.is_empty() {
        return 0.0;
    }
    let index = (ratio.clamp(0.0, 1.0) * (values.len() - 1) as f64) as usize;
    values.select_nth_unstable_by(index, |a, b| a.total_cmp(b));
    values[index]
}

fn average(values: &[f64], start: usize, end: usize) -> f64 {
    let start = start.min(values.len());
    let end = end.max(start).min(values.len());
    if start == end {
        return 0.0;
    }
    values[start..end].iter().sum::<f64>() / (end - start) as f64
}

fn has_material_recovery(
    levels: &[f64],
    start: usize,
    sustain_windows: usize,
    reference: f64,
    quiet_level: f64,
) -> bool {
    if reference <= 0.0 || quiet_level >= reference * 0.38 || sustain_windows == 0 {
        return false;
    }
    let threshold = (reference * 0.72).max(quiet_level * 1.8);
    let mut index = start;
    while index + sustain_windows <= levels.len() {
        if average(levels, index, index + sustain_windows) >= threshold {
            return true;
        }
        index += 1;
    }
    false
}

fn has_quiet_then_recovery(
    levels: &[f64],
    start: usize,
    sustain_windows: usize,
    reference: f64,
) -> bool {
    if reference <= 0.0 || sustain_windows == 0 {
        return false;
    }
    let mut found_quiet = false;
    let mut index = start;
    while index + sustain_windows <= levels.len() {
        let avg = average(levels, index, index + sustain_windows);
        if avg < reference * 0.38 {
            found_quiet = true;
        } else if found_quiet && avg >= reference * 0.72 {
            return true;
        }
        index += 1;
    }
    false
}

fn analyze_envelope(samples: &[f32], sample_rate: f64, duration: f64) -> EnvelopeResult {
    let window_seconds = 0.25_f64;
    let window_size = ((sample_rate * window_seconds) as usize).max(1);
    let mut levels = Vec::with_capacity(samples.len().div_ceil(window_size));
    let mut start = 0usize;
    while start < samples.len() {
        let end = (start + window_size).min(samples.len());
        let mut sum = 0.0_f64;
        for &s in &samples[start..end] {
            let v = s as f64;
            sum += v * v;
        }
        levels.push((sum / (end - start).max(1) as f64).sqrt());
        start += window_size;
    }
    let mut result = EnvelopeResult {
        window_seconds,
        noise_floor: 0.0,
        reference: 0.0,
        threshold: 0.0,
        audible_start: 0.0,
        pickup_confidence: 0.0,
        content_end: duration,
        levels,
    };
    if result.levels.is_empty() {
        return result;
    }

    result.noise_floor = percentile(result.levels.clone(), 0.05);
    result.reference = percentile(result.levels.clone(), 0.85);
    result.threshold = 0.0025_f64
        .max((result.noise_floor * 2.6).min(result.reference * 0.28))
        .max(result.reference * 0.1);

    let sustain = ((1.5 / result.window_seconds).round() as usize).max(4);
    let mut index = 0usize;
    while index + sustain <= result.levels.len() {
        let mut active = 0usize;
        let mut peak = 0.0_f64;
        for &lv in &result.levels[index..index + sustain] {
            if lv >= result.threshold {
                active += 1;
            }
            if lv > peak {
                peak = lv;
            }
        }
        if active >= sustain * 2 / 3 && peak >= result.threshold * 1.45 {
            result.audible_start = (index as f64 * result.window_seconds - 0.1).max(0.0);
            let local = average(&result.levels, index, index + sustain);
            result.pickup_confidence = ((local - result.noise_floor)
                / (result.reference - result.noise_floor).max(1e-6))
            .clamp(0.0, 1.0);
            break;
        }
        index += 1;
    }

    let silence_threshold = 0.0015_f64.max((result.threshold * 0.25).min(result.reference * 0.04));
    let mut quiet_start = result.levels.len();
    while quiet_start > 0 && result.levels[quiet_start - 1] < silence_threshold {
        quiet_start -= 1;
    }
    let trailing_silence = duration - quiet_start as f64 * result.window_seconds;
    if trailing_silence >= 0.35 {
        result.content_end = (quiet_start as f64 * result.window_seconds).max(0.0);
    } else {
        let mut end = result.levels.len();
        while end > sustain {
            let s = end - sustain;
            let active = result.levels[s..end]
                .iter()
                .filter(|&&lv| lv >= result.threshold)
                .count();
            if active >= sustain / 2 && average(&result.levels, s, end) >= result.threshold * 0.85 {
                result.content_end = duration.min(end as f64 * result.window_seconds);
                break;
            }
            end -= 1;
        }
    }
    result
}

fn find_mix_out_time(
    samples: &[f32],
    sample_rate: f64,
    duration: f64,
    envelope: &EnvelopeResult,
) -> f64 {
    const WINDOW_SECONDS: f64 = 0.05;
    let window_size = ((sample_rate * WINDOW_SECONDS) as usize).max(1);
    let mut levels = Vec::with_capacity(samples.len().div_ceil(window_size));
    let mut start = 0usize;
    while start < samples.len() {
        let end = (start + window_size).min(samples.len());
        let mut sum = 0.0_f64;
        for &s in &samples[start..end] {
            let v = s as f64;
            sum += v * v;
        }
        levels.push((sum / (end - start).max(1) as f64).sqrt());
        start += window_size;
    }
    if levels.is_empty() {
        return envelope.content_end;
    }

    let silence_threshold =
        0.0015_f64.max((envelope.threshold * 0.25).min(envelope.reference * 0.04));
    let search_start = levels
        .len()
        .min((duration * 0.55 / WINDOW_SECONDS) as usize);
    let context_windows = (2.0 / WINDOW_SECONDS) as usize;
    let recovery_windows = ((3.0 / WINDOW_SECONDS).round() as usize).max(1);
    let mut best_index = 0usize;
    let mut best_duration = 0.0_f64;

    let mut index = search_start;
    while index < levels.len() {
        if levels[index] >= silence_threshold {
            index += 1;
            continue;
        }
        let mut end = index + 1;
        while end < levels.len() && levels[end] < silence_threshold {
            end += 1;
        }
        let silence_duration = (end - index) as f64 * WINDOW_SECONDS;
        let silence_end = end as f64 * WINDOW_SECONDS;
        if silence_duration >= 0.3 && silence_end <= duration - 4.0 {
            let before_start = index.saturating_sub(context_windows);
            let after_end = (end + context_windows).min(levels.len());
            let before_peak = levels[before_start..index]
                .iter()
                .copied()
                .fold(f64::NEG_INFINITY, f64::max);
            let after_peak = levels[end..after_end]
                .iter()
                .copied()
                .fold(f64::NEG_INFINITY, f64::max);
            let quiet_level = average(&levels, index, end);
            let early_gap = (index as f64 * WINDOW_SECONDS) < envelope.content_end * 0.8;
            if before_peak >= silence_threshold * 2.0
                && after_peak >= silence_threshold * 2.0
                && (!early_gap
                    || !has_material_recovery(
                        &levels,
                        end,
                        recovery_windows,
                        envelope.reference,
                        quiet_level,
                    ))
                && silence_duration > best_duration
            {
                best_index = index;
                best_duration = silence_duration;
            }
        }
        index = end;
    }
    if best_index == 0 {
        return envelope.content_end;
    }

    let cliff_threshold = (silence_threshold * 2.0).max(envelope.reference * 0.65);
    let maximum_backtrack = (4.0 / WINDOW_SECONDS) as usize;
    let mut cliff_start = best_index;
    while cliff_start > search_start
        && best_index - cliff_start < maximum_backtrack
        && levels[cliff_start - 1] < cliff_threshold
    {
        cliff_start -= 1;
    }
    cliff_start as f64 * WINDOW_SECONDS
}

fn nearest_downbeat(downbeats: &[f64], target: f64, fallback: f64) -> f64 {
    if downbeats.is_empty() {
        return fallback;
    }
    let idx = downbeats.partition_point(|&v| v < target);
    if idx == 0 {
        return downbeats[0];
    }
    if idx >= downbeats.len() {
        return *downbeats.last().unwrap();
    }
    if target - downbeats[idx - 1] <= downbeats[idx] - target {
        downbeats[idx - 1]
    } else {
        downbeats[idx]
    }
}

fn downbeat_at_or_before(downbeats: &[f64], target: f64, fallback: f64) -> f64 {
    if downbeats.is_empty() {
        return fallback;
    }
    let idx = downbeats.partition_point(|&v| v <= target);
    if idx == 0 {
        downbeats[0]
    } else {
        downbeats[idx - 1]
    }
}

fn vocal_probability_from(low: f64, vocal: f64, high: f64, flatness: f64) -> f64 {
    let total = low + vocal + high;
    let mid_ratio = vocal / total.max(1e-12);
    let low_ratio = low / total.max(1e-12);
    let score = -2.4 + 5.2 * mid_ratio - 0.8 * low_ratio + 0.6 * flatness;
    (1.0 / (1.0 + (-score).exp())).clamp(0.0, 1.0)
}

fn analyze_key_and_timbre(
    samples: &[f32],
    sample_rate: f64,
    start_time: f64,
    end_time: f64,
    result: &mut AnalysisResult,
    low_frames: &mut Vec<EnergyPoint>,
    vocal_frames: &mut Vec<EnergyPoint>,
) {
    const FRAME_SIZE: usize = 4096;
    let hop_size = ((sample_rate * 0.65) as usize).max(FRAME_SIZE);
    let first_sample = samples.len().min((start_time * sample_rate).max(0.0) as usize);
    let final_sample = samples.len().min((end_time * sample_rate).max(0.0) as usize);

    let mut chroma = [0.0_f64; 12];
    let mut planner = FftPlanner::<f64>::new();
    let fft = planner.plan_fft_forward(FRAME_SIZE);
    let mut fft_scratch = vec![Complex::new(0.0, 0.0); fft.get_inplace_scratch_len()];
    let mut spectrum = vec![Complex::new(0.0, 0.0); FRAME_SIZE];
    let window: Vec<f64> = (0..FRAME_SIZE)
        .map(|i| 0.5 - 0.5 * (2.0 * PI * i as f64 / (FRAME_SIZE - 1) as f64).cos())
        .collect();

    let mut chroma_weight = 0.0_f64;
    let mut low_energy = 0.0_f64;
    let mut vocal_energy = 0.0_f64;
    let mut high_energy = 0.0_f64;
    let mut flatness_total = 0.0_f64;
    let mut accepted_frames = 0usize;

    let max_freq = 5000.0_f64.min(sample_rate * 0.48);

    let mut start = first_sample;
    while start + FRAME_SIZE <= final_sample {
        let mut square_sum = 0.0_f64;
        for index in 0..FRAME_SIZE {
            let value = samples[start + index] as f64;
            square_sum += value * value;
            spectrum[index] = Complex::new(value * window[index], 0.0);
        }
        let rms = (square_sum / FRAME_SIZE as f64).sqrt();
        if rms < 0.0025 {
            start += hop_size;
            continue;
        }
        fft.process_with_scratch(&mut spectrum, &mut fft_scratch);

        let mut frame_chroma = 0.0_f64;
        let mut log_sum = 0.0_f64;
        let mut arithmetic_sum = 0.0_f64;
        let mut flatness_bins = 0usize;
        let mut frame_low = 0.0_f64;
        let mut frame_vocal = 0.0_f64;
        let mut frame_high = 0.0_f64;

        for (bin, c) in spectrum.iter().enumerate().take(FRAME_SIZE / 2).skip(1) {
            let frequency = bin as f64 * sample_rate / FRAME_SIZE as f64;
            if frequency < 45.0 || frequency > max_freq {
                continue;
            }
            let power = c.norm_sqr();
            let perceptual_power = power.ln_1p();
            if frequency < 250.0 {
                frame_low += perceptual_power;
            } else if frequency <= 4000.0 {
                frame_vocal += perceptual_power;
                log_sum += power.max(1e-12).ln();
                arithmetic_sum += power;
                flatness_bins += 1;
            } else {
                frame_high += perceptual_power;
            }
            let midi = (69.0 + 12.0 * (frequency / 440.0).log2()).round() as i32;
            let pitch_class = midi.rem_euclid(12) as usize;
            let weight = perceptual_power;
            chroma[pitch_class] += weight * rms;
            frame_chroma += weight;
        }

        let frame_flatness = if flatness_bins > 0 && arithmetic_sum > 0.0 {
            (log_sum / flatness_bins as f64).exp() / (arithmetic_sum / flatness_bins as f64)
        } else {
            0.0
        };
        flatness_total += frame_flatness;
        low_energy += frame_low;
        vocal_energy += frame_vocal;
        high_energy += frame_high;
        let frame_time = (start as f64 + FRAME_SIZE as f64 / 2.0) / sample_rate;
        low_frames.push(EnergyPoint {
            time: frame_time,
            energy: frame_low,
        });
        vocal_frames.push(EnergyPoint {
            time: frame_time,
            energy: vocal_probability_from(frame_low, frame_vocal, frame_high, frame_flatness),
        });
        chroma_weight += (frame_chroma * rms).max(1e-9);
        accepted_frames += 1;
        start += hop_size;
    }

    let chroma_sum: f64 = chroma.iter().sum();
    result.chroma = if chroma_sum > 0.0 {
        chroma.iter().map(|&v| v / chroma_sum).collect()
    } else {
        chroma.to_vec()
    };

    const MAJOR: [f64; 12] = [
        6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88,
    ];
    const MINOR: [f64; 12] = [
        6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17,
    ];
    const NAMES: [&str; 12] = [
        "C", "C\u{266F}", "D", "E\u{266D}", "E", "F", "F\u{266F}", "G", "A\u{266D}", "A",
        "B\u{266D}", "B",
    ];

    let mut candidates: Vec<(f64, String)> = Vec::with_capacity(24);
    for (root, &name) in NAMES.iter().enumerate() {
        let mut major_score = 0.0_f64;
        let mut minor_score = 0.0_f64;
        for (pitch, &val) in result.chroma.iter().enumerate().take(12) {
            let rel = (pitch + 12 - root) % 12;
            major_score += val * MAJOR[rel];
            minor_score += val * MINOR[rel];
        }
        candidates.push((major_score, format!("{name} major")));
        candidates.push((minor_score, format!("{name} minor")));
    }
    candidates.sort_by(|a, b| b.0.total_cmp(&a.0).then_with(|| b.1.cmp(&a.1)));

    if chroma_weight > 0.0 && candidates.len() >= 2 {
        result.key = candidates[0].1.clone();
        result.key_confidence =
            ((candidates[0].0 - candidates[1].0) / candidates[0].0.max(0.01) * 4.0)
                .clamp(0.0, 1.0);
    }

    result.vocal_probability = vocal_probability_from(
        low_energy,
        vocal_energy,
        high_energy,
        flatness_total / accepted_frames.max(1) as f64,
    );
}

fn build_structure(envelope: &EnvelopeResult, result: &mut AnalysisResult) {
    let phrase_seconds = if result.beat_interval > 0.0 {
        result.beat_interval * 32.0
    } else {
        16.0
    };
    let phrase_start = result
        .downbeats
        .first()
        .copied()
        .unwrap_or(envelope.audible_start);
    let first_window = (envelope.audible_start / envelope.window_seconds).max(0.0) as usize;
    let four_seconds = ((4.0 / envelope.window_seconds) as usize).max(1);
    let quiet_windows = ((3.0 / envelope.window_seconds).round() as usize).max(1);
    let recovery_windows = ((3.0 / envelope.window_seconds).round() as usize).max(1);

    let mut strong_window = first_window;
    let mut index = first_window;
    while index + four_seconds <= envelope.levels.len() {
        if average(&envelope.levels, index, index + four_seconds) >= envelope.reference * 0.62 {
            strong_window = index;
            break;
        }
        index += 1;
    }

    let raw_intro = (phrase_start + phrase_seconds).max(strong_window as f64 * envelope.window_seconds);
    let intro_hi = envelope.content_end.min(48.0).max(envelope.audible_start);
    result.intro_end_time =
        nearest_downbeat(&result.downbeats, raw_intro, raw_intro).clamp(envelope.audible_start, intro_hi);

    let mut raw_outro = result
        .intro_end_time
        .max(envelope.content_end - phrase_seconds);
    let search_start = (result
        .intro_end_time
        .max(envelope.content_end * 0.6)
        / envelope.window_seconds) as usize;
    let mut idx = search_start;
    while idx + four_seconds < envelope.levels.len() {
        let section_avg = average(&envelope.levels, idx, idx + four_seconds);
        let tail_avg = average(&envelope.levels, idx, envelope.levels.len());
        if section_avg >= envelope.reference * 0.68 || tail_avg >= envelope.reference * 0.72 {
            idx += 1;
            continue;
        }
        if !has_quiet_then_recovery(
            &envelope.levels,
            idx,
            quiet_windows.max(recovery_windows),
            envelope.reference,
        ) {
            raw_outro = idx as f64 * envelope.window_seconds;
            break;
        }
        idx += 1;
    }
    let outro_hi = envelope.content_end.max(result.intro_end_time);
    result.outro_start_time =
        nearest_downbeat(&result.downbeats, raw_outro, raw_outro).clamp(result.intro_end_time, outro_hi);

    result.phrase_boundaries.push(phrase_start);
    let mut time = phrase_start + phrase_seconds;
    while time < envelope.content_end {
        result.phrase_boundaries.push(time);
        time += phrase_seconds;
    }
    result.phrase_boundaries.push(result.intro_end_time);
    result.phrase_boundaries.push(result.outro_start_time);
    if result
        .phrase_boundaries
        .last()
        .is_none_or(|&last| last < envelope.content_end - 0.05)
    {
        result.phrase_boundaries.push(envelope.content_end);
    }
    result.phrase_boundaries.sort_by(|a, b| a.total_cmp(b));
    let mut deduped: Vec<f64> = Vec::with_capacity(result.phrase_boundaries.len());
    for &b in &result.phrase_boundaries {
        if deduped.last().is_none_or(|&prev| (b - prev).abs() >= 0.05) {
            deduped.push(b);
        }
    }
    result.phrase_boundaries = deduped;

    for pair in result.phrase_boundaries.windows(2) {
        let start = pair[0];
        let end = pair[1];
        let energy_start = (start / envelope.window_seconds).max(0.0) as usize;
        let energy_end = (end / envelope.window_seconds).ceil().max(0.0) as usize;
        let energy = average(&envelope.levels, energy_start, energy_end);
        let kind = if end <= result.intro_end_time + 0.1 {
            "intro"
        } else if start >= result.outro_start_time - 0.1 {
            "outro"
        } else if energy < envelope.reference * 0.58 {
            "breakdown"
        } else {
            "body"
        };
        result.phrases.push(Phrase {
            start,
            end,
            kind: kind.to_string(),
            confidence: (energy / envelope.reference.max(1e-6)).clamp(0.0, 1.0),
        });
    }

    let eight_bar_target = if result.beat_interval > 0.0 {
        phrase_start + result.beat_interval * 32.0
    } else {
        result.intro_end_time
    };
    let latest_cue = envelope
        .audible_start
        .max(36.0_f64.min(envelope.content_end * 0.28));
    let bounded_target = latest_cue.min(eight_bar_target);
    result.mix_in_time = downbeat_at_or_before(&result.downbeats, bounded_target, bounded_target)
        .clamp(envelope.audible_start, latest_cue);

    let cue_window = (result.mix_in_time / envelope.window_seconds).max(0.0) as usize;
    let cue_energy = average(&envelope.levels, cue_window, cue_window + four_seconds);
    result.mix_in_confidence = (result.beat_confidence * 0.65
        + (cue_energy / envelope.reference.max(1e-6)).clamp(0.0, 1.0) * 0.35)
        .clamp(0.0, 1.0);

    let mut mix_ins = Vec::new();
    mix_ins.push(MixCuePoint {
        time: result.audible_start_time,
        score: 0.8,
        kind: "pickup".to_string(),
    });
    if result.mix_in_time > result.audible_start_time + 0.1 {
        mix_ins.push(MixCuePoint {
            time: result.mix_in_time,
            score: 0.9,
            kind: "intro_drop".to_string(),
        });
    }
    let drop_cue = if result.beat_interval > 0.0 {
        phrase_start + result.beat_interval * 32.0
    } else {
        result.intro_end_time
    };
    if drop_cue > result.mix_in_time + 0.5 && drop_cue < envelope.content_end * 0.4 {
        let aligned_drop = downbeat_at_or_before(&result.downbeats, drop_cue, drop_cue);
        mix_ins.push(MixCuePoint {
            time: aligned_drop,
            score: 0.95,
            kind: "main_drop".to_string(),
        });
    }
    result.mix_in_candidates = mix_ins;

    let mut mix_outs = Vec::new();
    if result.mix_out_time > 0.0 && result.mix_out_time < envelope.content_end - 1.0 {
        mix_outs.push(MixCuePoint {
            time: result.mix_out_time,
            score: 0.95,
            kind: "energy_cliff".to_string(),
        });
    }
    mix_outs.push(MixCuePoint {
        time: result.outro_start_time,
        score: 0.9,
        kind: "outro_start".to_string(),
    });
    mix_outs.push(MixCuePoint {
        time: envelope.content_end,
        score: 0.75,
        kind: "content_end".to_string(),
    });
    result.mix_out_candidates = mix_outs;
}

pub fn analyze_audio(
    samples: &[f32],
    sample_rate: f64,
    supplied_duration: f64,
) -> AnalysisResult {
    let mut result = AnalysisResult::default();
    if !sample_rate.is_finite() || sample_rate < 1000.0 || samples.is_empty() {
        result.duration = if supplied_duration.is_finite() && supplied_duration > 0.0 {
            supplied_duration
        } else {
            0.0
        };
        return result;
    }
    let actual_duration = samples.len() as f64 / sample_rate;
    let max_sane_duration = (actual_duration + 60.0).min(86_400.0);
    result.duration = if supplied_duration.is_finite() && supplied_duration > 0.0 {
        supplied_duration.min(max_sane_duration)
    } else {
        actual_duration
    };
    if result.duration <= 0.0 {
        return result;
    }

    let envelope = analyze_envelope(samples, sample_rate, result.duration);
    result.audible_start_time = envelope.audible_start;
    result.pickup_time = envelope.audible_start;
    result.pickup_confidence = envelope.pickup_confidence;
    result.content_end_time = envelope.content_end;
    result.mix_out_time = find_mix_out_time(samples, sample_rate, result.duration, &envelope);

    let tempo = analyze_tempo(samples, sample_rate, result.duration, envelope.audible_start);
    result.bpm = tempo.bpm;
    result.beat_interval = tempo.beat_interval;
    result.first_beat = tempo.first_beat;
    result.beat_confidence = tempo.confidence;
    result.beats = tempo.beats;
    result.downbeats = tempo.downbeats;

    let mut square_sum = 0.0_f64;
    let mut peak = 0.0_f64;
    let content_start = samples
        .len()
        .min((envelope.audible_start * sample_rate).max(0.0) as usize);
    let content_end = samples
        .len()
        .min((envelope.content_end * sample_rate).max(0.0) as usize);
    if content_end > content_start {
        for &s in &samples[content_start..content_end] {
            let v = s as f64;
            square_sum += v * v;
            let mag = v.abs();
            if mag > peak {
                peak = mag;
            }
        }
    }
    let rms = (square_sum / content_end.saturating_sub(content_start).max(1) as f64).sqrt();
    result.loudness_lufs = (-70.0_f64).max(to_db(rms) - 0.691);
    result.peak_dbfs = to_db(peak);
    result.dynamic_range_db = (to_db(percentile(envelope.levels.clone(), 0.95))
        - to_db(percentile(envelope.levels.clone(), 0.2)))
    .clamp(0.0, 70.0);

    let curve_stride = envelope.levels.len().div_ceil(240).max(1);
    let mut index = 0usize;
    while index < envelope.levels.len() {
        let time = index as f64 * envelope.window_seconds;
        let norm = (envelope.levels[index] / envelope.reference.max(1e-6)).clamp(0.0, 1.5);
        result.energy_curve.push(EnergyPoint { time, energy: norm });
        result.mid_energy_curve.push(EnergyPoint { time, energy: norm });
        result.high_energy_curve.push(EnergyPoint {
            time,
            energy: norm * 0.7,
        });
        index += curve_stride;
    }

    let mut low_frames = Vec::new();
    let mut vocal_frames = Vec::new();
    analyze_key_and_timbre(
        samples,
        sample_rate,
        envelope.audible_start,
        envelope.content_end,
        &mut result,
        &mut low_frames,
        &mut vocal_frames,
    );

    let low_values: Vec<f64> = low_frames.iter().map(|f| f.energy).collect();
    let low_reference = percentile(low_values, 0.85);
    let mut low_cursor = 0usize;
    for point in &result.energy_curve {
        while low_cursor + 1 < low_frames.len()
            && (low_frames[low_cursor + 1].time - point.time).abs()
                < (low_frames[low_cursor].time - point.time).abs()
        {
            low_cursor += 1;
        }
        let energy = if low_frames.is_empty() || point.energy <= 0.1 || low_reference <= 1e-9 {
            0.0
        } else {
            (low_frames[low_cursor].energy / low_reference).clamp(0.0, 1.5)
        };
        result.low_energy_curve.push(EnergyPoint {
            time: point.time,
            energy,
        });
    }

    let mut frame_cursor = 0usize;
    for point in &result.energy_curve {
        while frame_cursor + 1 < vocal_frames.len()
            && (vocal_frames[frame_cursor + 1].time - point.time).abs()
                < (vocal_frames[frame_cursor].time - point.time).abs()
        {
            frame_cursor += 1;
        }
        let probability = if vocal_frames.is_empty() {
            result.vocal_probability
        } else {
            vocal_frames[frame_cursor].energy
        };
        let gate = if point.energy > 0.25 { 1.0 } else { 0.3 };
        result
            .vocal_activity_mask
            .push((probability * gate).clamp(0.0, 1.0));
    }

    build_structure(&envelope, &mut result);
    result
}

#[derive(Serialize)]
struct JsonEnergyPoint {
    t: Option<f64>,
    e: Option<f64>,
}

#[derive(Serialize)]
struct JsonCuePoint<'a> {
    t: Option<f64>,
    s: Option<f64>,
    y: &'a str,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct TrackFeaturesJson<'a> {
    duration: Option<f64>,
    bpm: Option<f64>,
    beat_interval: Option<f64>,
    first_beat: Option<f64>,
    beat_confidence: Option<f64>,
    key_confidence: Option<f64>,
    audible_start_time: Option<f64>,
    pickup_time: Option<f64>,
    intro_end_time: Option<f64>,
    outro_start_time: Option<f64>,
    content_end_time: Option<f64>,
    mix_in_time: Option<f64>,
    mix_out_time: Option<f64>,
    vocal_probability: Option<f64>,
    key: &'a str,
    downbeats: Vec<Option<f64>>,
    phrase_boundaries: Vec<Option<f64>>,
    vocal_activity_mask: Vec<Option<f64>>,
    energy_curve: Vec<JsonEnergyPoint>,
    low_energy_curve: Vec<JsonEnergyPoint>,
    mix_in_candidates: Vec<JsonCuePoint<'a>>,
    mix_out_candidates: Vec<JsonCuePoint<'a>>,
}

#[inline]
fn finite_opt(v: f64) -> Option<f64> {
    if v.is_finite() { Some(v) } else { None }
}

/// Serializes `AnalysisResult` to the exact JSON contract consumed by `TrackFeatures.parse()`.
pub fn serialize_track_features_json(result: &AnalysisResult) -> String {
    let payload = TrackFeaturesJson {
        duration: finite_opt(result.duration),
        bpm: finite_opt(result.bpm),
        beat_interval: finite_opt(result.beat_interval),
        first_beat: finite_opt(result.first_beat),
        beat_confidence: finite_opt(result.beat_confidence),
        key_confidence: finite_opt(result.key_confidence),
        audible_start_time: finite_opt(result.audible_start_time),
        pickup_time: finite_opt(result.pickup_time),
        intro_end_time: finite_opt(result.intro_end_time),
        outro_start_time: finite_opt(result.outro_start_time),
        content_end_time: finite_opt(result.content_end_time),
        mix_in_time: finite_opt(result.mix_in_time),
        mix_out_time: finite_opt(result.mix_out_time),
        vocal_probability: finite_opt(result.vocal_probability),
        key: &result.key,
        downbeats: result.downbeats.iter().copied().map(finite_opt).collect(),
        phrase_boundaries: result
            .phrase_boundaries
            .iter()
            .copied()
            .map(finite_opt)
            .collect(),
        vocal_activity_mask: result
            .vocal_activity_mask
            .iter()
            .copied()
            .map(finite_opt)
            .collect(),
        energy_curve: result
            .energy_curve
            .iter()
            .map(|p| JsonEnergyPoint {
                t: finite_opt(p.time),
                e: finite_opt(p.energy),
            })
            .collect(),
        low_energy_curve: result
            .low_energy_curve
            .iter()
            .map(|p| JsonEnergyPoint {
                t: finite_opt(p.time),
                e: finite_opt(p.energy),
            })
            .collect(),
        mix_in_candidates: result
            .mix_in_candidates
            .iter()
            .map(|c| JsonCuePoint {
                t: finite_opt(c.time),
                s: finite_opt(c.score),
                y: &c.kind,
            })
            .collect(),
        mix_out_candidates: result
            .mix_out_candidates
            .iter()
            .map(|c| JsonCuePoint {
                t: finite_opt(c.time),
                s: finite_opt(c.score),
                y: &c.kind,
            })
            .collect(),
    };
    serde_json::to_string(&payload).unwrap_or_else(|_| "{}".to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn analyze_120bpm_click_track_detects_tempo_key_and_valid_json() {
        let sr = ANALYSIS_SAMPLE_RATE;
        let duration = 20.0_f64;
        let n = (sr * duration) as usize;
        let mut samples = vec![0.0_f32; n];
        let beat_samples = (sr * 0.5) as usize; // 120 BPM = 0.5s/beat
        for beat in 0..40 {
            let start = beat * beat_samples;
            // Short kick/click burst + C major triad undertone (C4=261.63, E4=329.63, G4=392.0)
            for k in 0..beat_samples.min(n - start) {
                let t = (start + k) as f64 / sr;
                let decay = (-(k as f64) / (sr * 0.035)).exp();
                let click = if beat % 4 == 0 {
                    (2.0 * PI * 65.41 * t).sin() * decay * 0.7 // C2 kick
                } else {
                    (2.0 * PI * 261.63 * t).sin() * decay * 0.45 // C4 click
                };
                let chord = 0.22
                    * ((2.0 * PI * 261.63 * t).sin()
                        + (2.0 * PI * 329.63 * t).sin()
                        + (2.0 * PI * 392.00 * t).sin());
                samples[start + k] = (click + chord) as f32;
            }
        }

        let res = analyze_audio(&samples, sr, duration);
        assert!(
            (res.bpm - 120.0).abs() < 2.0,
            "expected ~120 BPM, got {:.2}",
            res.bpm
        );
        assert!(!res.downbeats.is_empty());
        assert!(!res.energy_curve.is_empty());
        assert!(!res.key.is_empty());

        let json = serialize_track_features_json(&res);
        let parsed: serde_json::Value = serde_json::from_str(&json).unwrap();
        assert_eq!(parsed["key"].as_str(), Some(res.key.as_str()));
        assert!(parsed["bpm"].as_f64().unwrap() > 118.0);
        assert!(parsed["energyCurve"].as_array().unwrap().len() > 10);
    }

    #[test]
    fn analyze_c_major_triad_detects_c_major_key() {
        // Pure smooth C major triad (C4, E4, G4, C5) with zero phase discontinuities
        let sr = ANALYSIS_SAMPLE_RATE;
        let duration = 6.0_f64;
        let n = (sr * duration) as usize;
        let mut samples = vec![0.0_f32; n];
        for (i, s) in samples.iter_mut().enumerate() {
            let t = i as f64 / sr;
            *s = (0.30 * (2.0 * PI * 261.63 * t).sin()
                + 0.28 * (2.0 * PI * 329.63 * t).sin()
                + 0.28 * (2.0 * PI * 392.00 * t).sin()
                + 0.20 * (2.0 * PI * 523.25 * t).sin()) as f32;
        }
        let res = analyze_audio(&samples, sr, duration);
        assert_eq!(res.key, "C major");
        assert!(res.key_confidence > 0.1);
    }
}
