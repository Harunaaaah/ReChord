//! DSD64..DSD1024 -> 176.4 kHz Float32 PCM nibble-LUT FIR decimator and Blackman-sinc filter
//! tap generator.
//!
//! Direct port of `app/src/main/cpp/dsd/dsd_decimator.cpp` and `DsdFilter.coefficients()`.
//! Zero allocations inside `decode()`.

use std::f64::consts::PI;

pub const DSD_CUTOFF_HZ: f64 = 48_000.0;
pub const DSD_PCM_RATE: i32 = 176_400;
pub const DSD_MAX_BLOCK_BYTES: usize = 8192;

/// Computes the unity-normalized Blackman-windowed sinc low-pass taps for a supported DSD bit rate
/// (DSD64 through DSD1024). Returns empty `Vec` for unsupported rates.
pub fn dsd_filter_coefficients(bit_rate: i32) -> Vec<f64> {
    if !matches!(
        bit_rate,
        2_822_400 | 5_644_800 | 11_289_600 | 22_579_200 | 45_158_400
    ) {
        return Vec::new();
    }
    let taps = (512 * (bit_rate / 2_822_400)) as usize;
    let cutoff = DSD_CUTOFF_HZ / bit_rate as f64;
    let mut values = Vec::with_capacity(taps);
    let mut sum = 0.0_f64;
    let half = (taps - 1) as f64 / 2.0;
    let denom = (taps - 1) as f64;
    for i in 0..taps {
        let x = i as f64 - half;
        let window = 0.42
            - 0.5 * (2.0 * PI * i as f64 / denom).cos()
            + 0.08 * (4.0 * PI * i as f64 / denom).cos();
        let val = (2.0 * PI * cutoff * x).sin() / (PI * x) * window;
        sum += val;
        values.push(val);
    }
    if sum != 0.0 {
        for v in &mut values {
            *v /= sum;
        }
    }
    values
}

pub struct DsdDecimator {
    channels: usize,
    decimation: i64,
    groups: usize,
    position: usize,
    full: usize,
    samples: i64,
    source: i64,
    frame: i64,
    coefficients: Vec<f64>,
    lookup: Vec<f32>,
    history: Vec<u16>,
    /// Reusable audio-thread scratch for JNI output marshalling (zero steady-state alloc).
    pub out_scratch: Vec<f32>,
}

impl DsdDecimator {
    pub fn new(
        channels: i32,
        decimation: i32,
        samples: i64,
        coefficients: Vec<f64>,
    ) -> Option<Self> {
        if !(1..=2).contains(&channels) || samples <= 0 {
            return None;
        }
        if !matches!(decimation, 16 | 32 | 64 | 128 | 256) {
            return None;
        }
        let expected_taps = (32 * decimation) as usize;
        if coefficients.len() != expected_taps {
            return None;
        }
        let groups = expected_taps / 8;
        let channels_u = channels as usize;
        let mut lookup = vec![0.0_f32; groups * 32];
        for g in 0..groups {
            for n in 0..2 {
                for v in 0..16 {
                    let mut sum = 0.0_f64;
                    for b in 0..4 {
                        let bit_sign = if (v & (1 << b)) != 0 { 1.0 } else { -1.0 };
                        sum += coefficients[g * 8 + n * 4 + b] * bit_sign;
                    }
                    lookup[g * 32 + n * 16 + v] = sum as f32;
                }
            }
        }
        Some(Self {
            channels: channels_u,
            decimation: decimation as i64,
            groups,
            position: 0,
            full: 0,
            samples,
            source: 0,
            frame: 0,
            coefficients,
            lookup,
            history: vec![0u16; groups * channels_u],
            out_scratch: Vec::new(),
        })
    }

    pub fn channels(&self) -> usize {
        self.channels
    }

    pub fn reset(&mut self, first_byte: i64, first_frame: i64) {
        self.source = first_byte;
        self.frame = first_frame;
        self.position = 0;
        self.full = 0;
        self.history.fill(0);
    }

    /// Computes how many output frames will be produced for `input` (`None` = flush tail),
    /// validating all invariants first. Returns `None` on invalid block.
    pub fn validate_and_needed_frames(&self, input: Option<&[u8]>) -> Option<(i64, i64, usize)> {
        let size = match input {
            Some(bytes) => {
                if bytes.len() > DSD_MAX_BLOCK_BYTES || bytes.len() % self.channels != 0 {
                    return None;
                }
                bytes.len()
            }
            None => 0,
        };
        let total = (self.samples + self.decimation - 1) / self.decimation;
        if self.frame >= total {
            return Some((total, self.source, 0));
        }
        let count = (size / self.channels) as i64;
        if input.is_some() {
            if self.source + count > (self.samples + 7) / 8 {
                return None;
            }
        } else if self.source * 8 < self.samples {
            return None;
        }
        let end_source = if input.is_some() {
            self.source + count
        } else {
            (total * self.decimation + (self.groups as i64) * 4 + 7) / 8
        };
        let last_frame_trunc = (end_source * 8 - (self.groups as i64) * 4) / self.decimation;
        let needed = (total.min(last_frame_trunc + 1) - self.frame).max(0) as usize;
        Some((total, end_source, needed))
    }

    /// Decodes one block of interleaved MSB-first DSD bytes, or flushes the filter tail when
    /// `input` is `None`. Returns `Some(frames_produced)` or `None` on invalid input/output size.
    pub fn decode(&mut self, input: Option<&[u8]>, output: &mut [f32]) -> Option<usize> {
        let (total, end_source, needed) = self.validate_and_needed_frames(input)?;
        if needed == 0 && self.frame >= total {
            return Some(0);
        }
        let required_floats = needed.checked_mul(self.channels)?;
        if required_floats > output.len() {
            return None;
        }
        let mut produced = 0usize;
        let mut i = 0usize;
        while self.source < end_source && self.frame < total {
            let valid = if input.is_some() {
                (self.samples - self.source * 8).clamp(0, 8) as usize
            } else {
                0
            };
            let byte_slice = input.map(|b| &b[i * self.channels..(i + 1) * self.channels]);
            let out_base = produced * self.channels;
            let out_slice = output
                .get_mut(out_base..out_base + self.channels)
                .unwrap_or_default();
            if self.push(byte_slice, valid, out_slice) {
                produced += 1;
            }
            i += 1;
        }
        Some(produced)
    }

    #[inline]
    fn value(&self, group: usize, byte: u16) -> f64 {
        let lo = (byte & 15) as usize;
        let hi = ((byte >> 4) & 15) as usize;
        self.lookup[group * 32 + lo] as f64 + self.lookup[group * 32 + 16 + hi] as f64
    }

    fn push(&mut self, input: Option<&[u8]>, valid: usize, output: &mut [f32]) -> bool {
        if (self.history[self.position] >> 8) == 8 {
            self.full -= 1;
        }
        if valid == 8 {
            self.full += 1;
        }
        for c in 0..self.channels {
            let b = match (valid, input) {
                (v, Some(inp)) if v > 0 => inp[c] as u16,
                _ => 0u16,
            };
            self.history[c * self.groups + self.position] = ((valid as u16) << 8) | b;
        }
        self.source += 1;
        let ready = self.source * 8 >= self.frame * self.decimation + (self.groups as i64) * 4;
        if ready && output.len() >= self.channels {
            let mask = self.groups - 1;
            if self.full == self.groups {
                let mut left = 0.0_f64;
                let mut right = 0.0_f64;
                let mut ring = self.position;
                for g in 0..self.groups {
                    left += self.value(g, self.history[ring]);
                    if self.channels == 2 {
                        right += self.value(g, self.history[self.groups + ring]);
                    }
                    ring = ring.wrapping_sub(1) & mask;
                }
                output[0] = left as f32;
                if self.channels == 2 {
                    output[1] = right as f32;
                }
            } else {
                for c in 0..self.channels {
                    let mut sum = 0.0_f64;
                    let mut ring = self.position;
                    for g in 0..self.groups {
                        let packed = self.history[c * self.groups + ring];
                        let count = (packed >> 8) as usize;
                        if count == 8 {
                            sum += self.value(g, packed);
                        } else {
                            for b in (8 - count)..8 {
                                let bit_sign = if (packed & (1u16 << b)) != 0 {
                                    1.0
                                } else {
                                    -1.0
                                };
                                sum += self.coefficients[g * 8 + b] * bit_sign;
                            }
                        }
                        ring = ring.wrapping_sub(1) & mask;
                    }
                    output[c] = sum as f32;
                }
            }
            self.frame += 1;
        }
        self.position = (self.position + 1) & (self.groups - 1);
        ready
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn filter_coefficients_sum_to_unity_for_all_dsd_rates() {
        for rate in [2_822_400, 5_644_800, 11_289_600, 22_579_200, 45_158_400] {
            let coeffs = dsd_filter_coefficients(rate);
            assert_eq!(coeffs.len(), (512 * (rate / 2_822_400)) as usize);
            let sum: f64 = coeffs.iter().sum();
            assert!((sum - 1.0).abs() < 1e-12, "rate {rate} sum={sum}");
        }
    }

    #[test]
    fn dsd64_dc_all_ones_decodes_near_plus_one_and_flushes_exact_frame_count() {
        let coeffs = dsd_filter_coefficients(2_822_400);
        let sample_count = 16_384_i64; // 2048 bytes/ch -> 1024 PCM frames
        let mut dec = DsdDecimator::new(2, 16, sample_count, coeffs).unwrap();
        let input = vec![0xFF_u8; 4096]; // 2048 stereo byte-frames
        let mut out = vec![0.0_f32; 4096];
        let n1 = dec.decode(Some(&input), &mut out).unwrap();
        let n2 = dec.decode(None, &mut out[n1 * 2..]).unwrap();
        assert_eq!(n1 + n2, (sample_count / 16) as usize);
        // Steady-state middle of DC all-ones DSD stream should decode to +1.0
        let mid = out[512 * 2];
        assert!((mid - 1.0).abs() < 1e-4, "expected +1.0 DC, got {mid}");
    }

    #[test]
    fn dsd64_alternating_bits_decodes_to_silence() {
        let coeffs = dsd_filter_coefficients(2_822_400);
        let sample_count = 16_384_i64;
        let mut dec = DsdDecimator::new(1, 16, sample_count, coeffs).unwrap();
        // 0xAA = 10101010 -> Nyquist tone at 1.4112 MHz, completely rejected by 48 kHz LPF
        let input = vec![0xAA_u8; 2048];
        let mut out = vec![0.0_f32; 2048];
        let n1 = dec.decode(Some(&input), &mut out).unwrap();
        let n2 = dec.decode(None, &mut out[n1..]).unwrap();
        assert_eq!(n1 + n2, 1024);
        let mid_max = out[100..900]
            .iter()
            .map(|s| s.abs())
            .fold(0.0_f32, f32::max);
        assert!(mid_max < 1e-4, "expected silence for 0xAA, got {mid_max}");
    }

    #[test]
    fn dsd64_exact_sized_output_buffer_with_trailing_partial_frame_does_not_panic() {
        let coeffs = dsd_filter_coefficients(2_822_400);
        let sample_count = 16_392_i64; // 2049 bytes/ch -> 1025 PCM frames
        let mut dec = DsdDecimator::new(2, 16, sample_count, coeffs).unwrap();
        let input = vec![0xFF_u8; 4098]; // 2049 stereo byte-frames (trailing byte doesn't emit a frame)
        let (_, _, needed) = dec.validate_and_needed_frames(Some(&input)).unwrap();
        let mut exact_out = vec![0.0_f32; needed * 2];
        let n1 = dec.decode(Some(&input), &mut exact_out).unwrap();
        assert_eq!(n1, needed);
        let (_, _, tail_needed) = dec.validate_and_needed_frames(None).unwrap();
        let mut exact_tail = vec![0.0_f32; tail_needed * 2];
        let n2 = dec.decode(None, &mut exact_tail).unwrap();
        assert_eq!(n1 + n2, ((sample_count + 15) / 16) as usize);
    }
}
