/*
 * Ported from Orchard (https://github.com/SFG5453/Orchard), whose native STFT
 * front end this file is adapted from almost unchanged: every constant here
 * is dictated by the open-unmix model's training data, not a preference, so
 * reimplementing it from a description would feed the network an input
 * distribution it has never seen.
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

//! Linear-frequency STFT magnitude front end for the open-unmix vocal separation ONNX model.

use std::f64::consts::PI;

use rustfft::num_complex::Complex;
use rustfft::FftPlanner;

pub const VOCAL_SPECTROGRAM_SAMPLE_RATE: f64 = 44_100.0;
pub const VOCAL_SPECTROGRAM_CHANNELS: usize = 2;
pub const VOCAL_SPECTROGRAM_FFT: usize = 4096;
pub const VOCAL_SPECTROGRAM_BINS: usize = VOCAL_SPECTROGRAM_FFT / 2 + 1;
pub const VOCAL_SPECTROGRAM_HOP: usize = 1024;

pub struct VocalSpectrogram {
    /// Bin-major `[channel][bin][frame]`, flattened for `[1, 2, 2049, frames]` ONNX input.
    pub values: Vec<f32>,
    pub frames: usize,
}

/// Periodic Hann window matching `torch.hann_window(n_fft, periodic=True)`.
fn periodic_hann(size: usize) -> Vec<f64> {
    (0..size)
        .map(|i| 0.5 - 0.5 * (2.0 * PI * i as f64 / size as f64).cos())
        .collect()
}

pub fn compute_vocal_spectrogram(
    left: &[f32],
    right: &[f32],
    sample_rate: f64,
) -> VocalSpectrogram {
    let empty = VocalSpectrogram {
        values: Vec::new(),
        frames: 0,
    };
    if !sample_rate.is_finite() || (sample_rate - VOCAL_SPECTROGRAM_SAMPLE_RATE).abs() > 1.0 {
        return empty;
    }
    let input_length = left.len();
    if right.len() != input_length {
        return empty;
    }
    let pad = VOCAL_SPECTROGRAM_FFT / 2;
    if input_length <= pad + 1 {
        return empty;
    }

    let window = periodic_hann(VOCAL_SPECTROGRAM_FFT);
    let channels = [left, right];
    let padded_length = input_length + 2 * pad;
    if padded_length < VOCAL_SPECTROGRAM_FFT {
        return empty;
    }
    let frames = (padded_length - VOCAL_SPECTROGRAM_FFT) / VOCAL_SPECTROGRAM_HOP + 1;

    let mut planner = FftPlanner::<f64>::new();
    let fft = planner.plan_fft_forward(VOCAL_SPECTROGRAM_FFT);
    let mut fft_scratch = vec![Complex::new(0.0, 0.0); fft.get_inplace_scratch_len()];
    let mut spectrum = vec![Complex::new(0.0, 0.0); VOCAL_SPECTROGRAM_FFT];
    let mut padded = Vec::with_capacity(padded_length);

    let mut values = vec![0.0_f32; VOCAL_SPECTROGRAM_CHANNELS * frames * VOCAL_SPECTROGRAM_BINS];

    for (channel, &input) in channels.iter().enumerate() {
        padded.clear();
        for index in (1..=pad).rev() {
            padded.push(input[index]);
        }
        padded.extend_from_slice(input);
        for index in 1..=pad {
            padded.push(input[input_length - 1 - index]);
        }

        let channel_base = channel * VOCAL_SPECTROGRAM_BINS * frames;
        for frame in 0..frames {
            let start = frame * VOCAL_SPECTROGRAM_HOP;
            for index in 0..VOCAL_SPECTROGRAM_FFT {
                spectrum[index] = Complex::new(padded[start + index] as f64 * window[index], 0.0);
            }
            fft.process_with_scratch(&mut spectrum, &mut fft_scratch);

            // Unnormalized magnitude matching `torch.stft(..., normalized=False)`.
            for bin in 0..VOCAL_SPECTROGRAM_BINS {
                values[channel_base + bin * frames + frame] = spectrum[bin].norm() as f32;
            }
        }
    }

    VocalSpectrogram { values, frames }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn vocal_spectrogram_bin_major_layout_and_unnormalized_magnitude() {
        let n = 44_100;
        let left: Vec<f32> = (0..n)
            .map(|i| (2.0 * PI * 1000.0 * i as f64 / VOCAL_SPECTROGRAM_SAMPLE_RATE).sin() as f32)
            .collect();
        let right = vec![0.0_f32; n];
        let spec = compute_vocal_spectrogram(&left, &right, VOCAL_SPECTROGRAM_SAMPLE_RATE);
        assert_eq!(spec.frames, 44);
        assert_eq!(spec.values.len(), 2 * VOCAL_SPECTROGRAM_BINS * 44);

        // 1 kHz bin index ~= 1000 * 4096 / 44100 ~= 93. Unnormalized Hann sine magnitude ~= 0.25 * 4096 = 1024.
        let mid_frame = 22;
        let bin_93_left = spec.values[93 * spec.frames + mid_frame];
        let bin_93_right = spec.values[(VOCAL_SPECTROGRAM_BINS + 93) * spec.frames + mid_frame];
        assert!(bin_93_left > 800.0, "expected unnormalized ~1024 mag, got {bin_93_left}");
        assert!(bin_93_right < 1e-4, "expected silent right channel, got {bin_93_right}");
    }
}
