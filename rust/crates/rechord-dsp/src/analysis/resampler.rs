/*
 * Ported from Orchard (https://github.com/SFG5453/Orchard).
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

//! Anti-aliasing windowed-sinc sample-rate converter for offline audio analysis and spectrograms.

use std::f64::consts::PI;

pub const RESAMPLER_ZERO_CROSSINGS: usize = 32;
const KERNEL_RESOLUTION: f64 = 512.0;
const MAX_PHASES: i64 = 1024;

#[inline]
fn sinc(x: f64) -> f64 {
    if x.abs() < 1e-12 {
        1.0
    } else {
        let scaled = PI * x;
        scaled.sin() / scaled
    }
}

#[inline]
fn blackman(position: f64) -> f64 {
    0.42 - 0.5 * (2.0 * PI * position).cos() + 0.08 * (4.0 * PI * position).cos()
}

#[inline]
fn kernel_at(offset: f64, cutoff: f64, half_width: f64) -> f64 {
    let offset = offset.abs();
    if offset >= half_width {
        return 0.0;
    }
    let window = blackman((offset + half_width) / (2.0 * half_width));
    2.0 * cutoff * sinc(2.0 * cutoff * offset) * window
}

fn whole_rate(rate: f64) -> Option<i64> {
    let rounded = rate.round();
    if !rounded.is_finite() || rounded < 1.0 || (rate - rounded).abs() > 1e-9 {
        return None;
    }
    if rounded > i64::MAX as f64 {
        return None;
    }
    Some(rounded as i64)
}

fn gcd(mut a: i64, mut b: i64) -> i64 {
    while b != 0 {
        let next = a % b;
        a = b;
        b = next;
    }
    a
}

fn resample_polyphase(input: &[f32], input_rate: i64, output_rate: i64) -> Option<Vec<f32>> {
    let divisor = gcd(input_rate, output_rate);
    let up = output_rate / divisor;
    let down = input_rate / divisor;
    if up <= 0 || down <= 0 || up > MAX_PHASES {
        return None;
    }

    let ratio = up as f64 / down as f64;
    let cutoff = 0.5 * ratio.min(1.0);
    let half_width = RESAMPLER_ZERO_CROSSINGS as f64 / (2.0 * cutoff);

    let output_count = (input.len() as f64 * ratio).floor() as usize;
    if output_count == 0 {
        return Some(Vec::new());
    }

    let reach = half_width.ceil() as isize + 1;
    let taps = (2 * reach + 1) as usize;
    let up_u = up as usize;
    let mut weights = vec![0.0_f32; up_u.checked_mul(taps)?];
    let mut row_f64 = vec![0.0_f64; taps];

    for phase in 0..up_u {
        let fraction = phase as f64 / up as f64;
        let mut sum = 0.0_f64;
        for (k, slot) in row_f64.iter_mut().enumerate().take(taps) {
            let val = kernel_at(fraction - (k as isize - reach) as f64, cutoff, half_width);
            *slot = val;
            sum += val;
        }
        let dst = &mut weights[phase * taps..(phase + 1) * taps];
        if sum != 0.0 {
            for k in 0..taps {
                dst[k] = (row_f64[k] / sum) as f32;
            }
        }
    }

    let mut out = vec![0.0_f32; output_count];
    let size = input.len() as isize;
    for (index, out_sample) in out.iter_mut().enumerate() {
        let position = (index as i128) * (down as i128);
        let whole = (position / up as i128) as isize;
        let phase = (position % up as i128) as usize;
        let row = &weights[phase * taps..(phase + 1) * taps];
        let first = whole - reach;

        if first >= 0 && first + (taps as isize) <= size {
            let run = &input[first as usize..first as usize + taps];
            let mut sum = 0.0_f32;
            for k in 0..taps {
                sum += row[k] * run[k];
            }
            *out_sample = sum;
        } else {
            let mut sum = 0.0_f64;
            let mut weight_sum = 0.0_f64;
            for (k, &w) in row.iter().enumerate() {
                let tap = (first + k as isize).clamp(0, size - 1) as usize;
                sum += (w as f64) * (input[tap] as f64);
                weight_sum += w as f64;
            }
            *out_sample = if weight_sum != 0.0 {
                (sum / weight_sum) as f32
            } else {
                0.0
            };
        }
    }
    Some(out)
}

/// Resamples contiguous mono Float32 PCM from `input_rate` to `output_rate`.
/// Returns unchanged copy when rates match within `1e-6`, or empty `Vec` on invalid rates/input.
pub fn resample(input: &[f32], input_rate: f64, output_rate: f64) -> Vec<f32> {
    if input.is_empty()
        || !input_rate.is_finite()
        || !output_rate.is_finite()
        || input_rate <= 0.0
        || output_rate <= 0.0
    {
        return Vec::new();
    }
    if (input_rate - output_rate).abs() < 1e-6 {
        return input.to_vec();
    }

    if let (Some(whole_in), Some(whole_out)) = (whole_rate(input_rate), whole_rate(output_rate)) {
        if let Some(output) = resample_polyphase(input, whole_in, whole_out) {
            return output;
        }
    }

    let ratio = output_rate / input_rate;
    let cutoff = 0.5 * ratio.min(1.0);
    let half_width = RESAMPLER_ZERO_CROSSINGS as f64 / (2.0 * cutoff);

    let output_count = (input.len() as f64 * ratio).floor() as usize;
    if output_count == 0 {
        return Vec::new();
    }

    let table_size = (half_width * KERNEL_RESOLUTION).ceil() as usize + 2;
    let mut kernel = Vec::with_capacity(table_size);
    for index in 0..table_size {
        let offset = index as f64 / KERNEL_RESOLUTION;
        let window = blackman((offset + half_width) / (2.0 * half_width));
        kernel.push(2.0 * cutoff * sinc(2.0 * cutoff * offset) * window);
    }

    let mut output = vec![0.0_f32; output_count];
    let last = input.len() as isize - 1;
    for (index, out_sample) in output.iter_mut().enumerate() {
        let centre = index as f64 / ratio;
        let first_tap = (centre - half_width).ceil() as isize;
        let last_tap = (centre + half_width).floor() as isize;

        let mut sum = 0.0_f64;
        let mut weight_sum = 0.0_f64;
        for tap in first_tap..=last_tap {
            let offset = (centre - tap as f64).abs();
            let scaled = offset * KERNEL_RESOLUTION;
            let slot = scaled as usize;
            if slot + 1 >= table_size {
                continue;
            }
            let fraction = scaled - slot as f64;
            let weight = kernel[slot] + fraction * (kernel[slot + 1] - kernel[slot]);
            let clamped = tap.clamp(0, last) as usize;
            sum += weight * input[clamped] as f64;
            weight_sum += weight;
        }
        *out_sample = if weight_sum != 0.0 {
            (sum / weight_sum) as f32
        } else {
            0.0
        };
    }
    output
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn resample_44100_to_11025_preserves_dc_and_length() {
        let input = vec![0.75_f32; 44_100];
        let out = resample(&input, 44_100.0, 11_025.0);
        assert_eq!(out.len(), 11_025);
        for &s in &out[100..10_900] {
            assert!((s - 0.75).abs() < 1e-4, "expected 0.75, got {s}");
        }
    }

    #[test]
    fn resample_48000_to_22050_rejects_alias_above_output_nyquist() {
        // 18 kHz tone at 48 kHz would alias to 4.05 kHz at 22.05 kHz without anti-aliasing
        let n = 48_000;
        let input: Vec<f32> = (0..n)
            .map(|i| (2.0 * PI * 18_000.0 * i as f64 / 48_000.0).sin() as f32)
            .collect();
        let out = resample(&input, 48_000.0, 22_050.0);
        assert_eq!(out.len(), 22_050);
        let peak = out[500..21_500]
            .iter()
            .map(|s| s.abs())
            .fold(0.0_f32, f32::max);
        assert!(peak < 1e-3, "18 kHz tone aliased through resampler: peak={peak}");
    }
}
