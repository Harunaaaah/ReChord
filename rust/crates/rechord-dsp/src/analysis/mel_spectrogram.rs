/*
 * Ported from Orchard (https://github.com/SFG5453/Orchard), whose native mel
 * front end this file is adapted from almost unchanged: every constant here
 * is dictated by the Beat This! model's training data, not a preference, so
 * reimplementing it from a description would silently retrain the input
 * distribution the network has never seen.
 *
 * Copyright (C) 2026 SFG545 (original Orchard implementation)
 * Copyright (C) 2026 Kushagra Singh (BitChord adaptation)
 * Copyright (C) 2026 ReChord Contributors (Rust port)
 *
 * Orchard's original source is licensed under the GNU Affero General Public
 * License, version 3 or later. Per AGPLv3 section 13, this file is combined
 * here into ReChord -- a work licensed under the GNU General Public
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

//! Log-mel spectrogram front end for the Beat This! ONNX beat/downbeat model.

use std::f64::consts::PI;

use rustfft::num_complex::Complex;
use rustfft::FftPlanner;

pub const BEAT_SPECTROGRAM_SAMPLE_RATE: f64 = 22_050.0;
pub const BEAT_SPECTROGRAM_MELS: usize = 128;
pub const BEAT_SPECTROGRAM_FFT: usize = 1024;
pub const BEAT_SPECTROGRAM_HOP: usize = 441;

const MIN_HZ: f64 = 30.0;
const MAX_HZ: f64 = 11_000.0;
const LOG_MULTIPLIER: f64 = 1000.0;
const AMPLITUDE_FLOOR: f64 = 1e-10;

pub struct BeatSpectrogram {
    /// Row-major `[frames][BEAT_SPECTROGRAM_MELS]`, flattened.
    pub values: Vec<f32>,
    pub frames: usize,
}

fn hz_to_mel(hz: f64) -> f64 {
    let f_sp = 200.0 / 3.0;
    let min_log_hz = 1000.0;
    let min_log_mel = min_log_hz / f_sp;
    let logstep = 6.4_f64.ln() / 27.0;
    if hz >= min_log_hz {
        min_log_mel + (hz / min_log_hz).ln() / logstep
    } else {
        hz / f_sp
    }
}

fn mel_to_hz(mel: f64) -> f64 {
    let f_sp = 200.0 / 3.0;
    let min_log_hz = 1000.0;
    let min_log_mel = min_log_hz / f_sp;
    let logstep = 6.4_f64.ln() / 27.0;
    if mel >= min_log_mel {
        min_log_hz * (logstep * (mel - min_log_mel)).exp()
    } else {
        f_sp * mel
    }
}

struct MelFilter {
    first_bin: usize,
    weights: Vec<f64>,
}

fn mel_filterbank(sample_rate: f64) -> Vec<MelFilter> {
    let bins = BEAT_SPECTROGRAM_FFT / 2 + 1;
    let mel_min = hz_to_mel(MIN_HZ);
    let mel_max = hz_to_mel(MAX_HZ);

    let mut edges = vec![0.0_f64; BEAT_SPECTROGRAM_MELS + 2];
    for (index, edge) in edges.iter_mut().enumerate() {
        *edge = mel_to_hz(
            mel_min + (mel_max - mel_min) * (index as f64) / ((BEAT_SPECTROGRAM_MELS + 1) as f64),
        );
    }

    let mut filters = Vec::with_capacity(BEAT_SPECTROGRAM_MELS);
    for mel in 0..BEAT_SPECTROGRAM_MELS {
        let left = edges[mel];
        let centre = edges[mel + 1];
        let right = edges[mel + 2];
        let to_bin = |hz: f64| hz * BEAT_SPECTROGRAM_FFT as f64 / sample_rate;
        let first = to_bin(left).floor().max(0.0) as usize;
        let last = (to_bin(right).ceil() as usize).min(bins - 1);
        if last < first {
            filters.push(MelFilter {
                first_bin: 0,
                weights: Vec::new(),
            });
            continue;
        }
        let mut weights = Vec::with_capacity(last - first + 1);
        for bin in first..=last {
            let hz = (bin as f64) * sample_rate / BEAT_SPECTROGRAM_FFT as f64;
            let rising = if centre > left {
                (hz - left) / (centre - left)
            } else {
                0.0
            };
            let falling = if right > centre {
                (right - hz) / (right - centre)
            } else {
                0.0
            };
            weights.push(rising.min(falling).max(0.0));
        }
        filters.push(MelFilter {
            first_bin: first,
            weights,
        });
    }
    filters
}

/// Periodic Hann window matching `torch.hann_window(n_fft, periodic=True)`.
fn periodic_hann(size: usize) -> Vec<f64> {
    (0..size)
        .map(|i| 0.5 - 0.5 * (2.0 * PI * i as f64 / size as f64).cos())
        .collect()
}

pub fn compute_beat_spectrogram(samples: &[f32], sample_rate: f64) -> BeatSpectrogram {
    let empty = BeatSpectrogram {
        values: Vec::new(),
        frames: 0,
    };
    if !sample_rate.is_finite() || (sample_rate - BEAT_SPECTROGRAM_SAMPLE_RATE).abs() > 1.0 {
        return empty;
    }

    let pad = BEAT_SPECTROGRAM_FFT / 2;
    if samples.len() <= pad + 1 {
        return empty;
    }

    let mut padded = Vec::with_capacity(samples.len() + 2 * pad);
    for index in (1..=pad).rev() {
        padded.push(samples[index]);
    }
    padded.extend_from_slice(samples);
    for index in 1..=pad {
        padded.push(samples[samples.len() - 1 - index]);
    }

    if padded.len() < BEAT_SPECTROGRAM_FFT {
        return empty;
    }
    let frames = (padded.len() - BEAT_SPECTROGRAM_FFT) / BEAT_SPECTROGRAM_HOP + 1;

    let window = periodic_hann(BEAT_SPECTROGRAM_FFT);
    let filters = mel_filterbank(sample_rate);
    let bins = BEAT_SPECTROGRAM_FFT / 2 + 1;
    let normalization = (BEAT_SPECTROGRAM_FFT as f64).sqrt();

    let mut planner = FftPlanner::<f64>::new();
    let fft = planner.plan_fft_forward(BEAT_SPECTROGRAM_FFT);
    let mut fft_scratch = vec![Complex::new(0.0, 0.0); fft.get_inplace_scratch_len()];
    let mut spectrum = vec![Complex::new(0.0, 0.0); BEAT_SPECTROGRAM_FFT];
    let mut magnitude = vec![0.0_f64; bins];

    let mut values = vec![0.0_f32; frames * BEAT_SPECTROGRAM_MELS];
    for frame in 0..frames {
        let start = frame * BEAT_SPECTROGRAM_HOP;
        for index in 0..BEAT_SPECTROGRAM_FFT {
            spectrum[index] = Complex::new(padded[start + index] as f64 * window[index], 0.0);
        }
        fft.process_with_scratch(&mut spectrum, &mut fft_scratch);
        for bin in 0..bins {
            magnitude[bin] = spectrum[bin].norm() / normalization;
        }
        let row = &mut values[frame * BEAT_SPECTROGRAM_MELS..(frame + 1) * BEAT_SPECTROGRAM_MELS];
        for (mel, filter) in filters.iter().enumerate() {
            let mut energy = 0.0_f64;
            for (offset, &w) in filter.weights.iter().enumerate() {
                energy += magnitude[filter.first_bin + offset] * w;
            }
            row[mel] = (LOG_MULTIPLIER * energy.max(AMPLITUDE_FLOOR)).ln_1p() as f32;
        }
    }

    BeatSpectrogram { values, frames }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn mel_spectrogram_contract_matches_torchaudio_dimensions_and_peak_band() {
        // 1 second of 440 Hz tone at 22,050 Hz -> 51 frames (0..=22050 step 441)
        let n = 22_050;
        let samples: Vec<f32> = (0..n)
            .map(|i| (2.0 * PI * 440.0 * i as f64 / BEAT_SPECTROGRAM_SAMPLE_RATE).sin() as f32)
            .collect();
        let spec = compute_beat_spectrogram(&samples, BEAT_SPECTROGRAM_SAMPLE_RATE);
        assert_eq!(spec.frames, 51);
        assert_eq!(spec.values.len(), 51 * BEAT_SPECTROGRAM_MELS);

        // Wrong rate returns empty
        let wrong = compute_beat_spectrogram(&samples, 44_100.0);
        assert_eq!(wrong.frames, 0);
        assert!(wrong.values.is_empty());

        // Middle frame should peak around 440 Hz Slaney mel band (~bin 15 in 30..11000 Hz)
        let mid_row = &spec.values[25 * BEAT_SPECTROGRAM_MELS..26 * BEAT_SPECTROGRAM_MELS];
        let (peak_mel, &peak_val) = mid_row
            .iter()
            .enumerate()
            .max_by(|a, b| a.1.total_cmp(b.1))
            .unwrap();
        assert!(
            (13..=17).contains(&peak_mel),
            "440 Hz peaked at unexpected mel band {peak_mel} (val={peak_val})"
        );
        assert!(peak_val > 5.0, "expected strong log1p(1000*mag), got {peak_val}");
    }
}
