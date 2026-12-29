//! Kaiser-windowed rational polyphase sinc resampler and TPDF-dithered PCM converter for
//! USB DACs that cannot accept a track's native sample rate or bit depth.
//!
//! Direct port of `DacFormatConverter.kt`. Zero heap allocations inside `process()` and `drain()`.

use std::f64::consts::PI;

const ZERO_CROSSINGS: f64 = 64.0;
const CUTOFF: f64 = 0.96;
const KAISER_BETA: f64 = 10.06;
const HEADROOM: f64 = 0.891;
pub const MAX_FILTER_PHASES: i32 = 4096;

/// Platform-independent PCM input encoding IDs passed across JNI.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(i32)]
pub enum DacPcmEncoding {
    Pcm16Le = 0,
    Pcm16Be = 1,
    Pcm24Le = 2,
    Pcm24Be = 3,
    Pcm32Le = 4,
    Pcm32Be = 5,
    PcmFloatLe = 6,
}

impl DacPcmEncoding {
    pub fn from_i32(v: i32) -> Option<Self> {
        match v {
            0 => Some(Self::Pcm16Le),
            1 => Some(Self::Pcm16Be),
            2 => Some(Self::Pcm24Le),
            3 => Some(Self::Pcm24Be),
            4 => Some(Self::Pcm32Le),
            5 => Some(Self::Pcm32Be),
            6 => Some(Self::PcmFloatLe),
            _ => None,
        }
    }

    #[inline]
    pub fn bytes_per_sample(self) -> usize {
        match self {
            Self::Pcm16Le | Self::Pcm16Be => 2,
            Self::Pcm24Le | Self::Pcm24Be => 3,
            Self::Pcm32Le | Self::Pcm32Be | Self::PcmFloatLe => 4,
        }
    }
}

pub fn can_resample(input_rate: i32, output_rate: i32) -> bool {
    if input_rate <= 0 || output_rate <= 0 {
        return false;
    }
    let divisor = gcd(input_rate as u64, output_rate as u64);
    (output_rate as u64 / divisor) <= MAX_FILTER_PHASES as u64
}

fn gcd(mut a: u64, mut b: u64) -> u64 {
    while b != 0 {
        let next = a % b;
        a = b;
        b = next;
    }
    a
}

fn sinc(x: f64) -> f64 {
    if x == 0.0 {
        1.0
    } else {
        (PI * x).sin() / (PI * x)
    }
}

fn bessel_i0(x: f64) -> f64 {
    let mut sum = 1.0_f64;
    let mut term = 1.0_f64;
    let mut k = 1u32;
    while term > sum * 1e-12 {
        let half = x / (2.0 * k as f64);
        term *= half * half;
        sum += term;
        k += 1;
    }
    sum
}

/// Deterministic XorShift64* PRNG for repeatable TPDF dither (no secrecy needed).
struct DitherRng {
    state: u64,
}

impl DitherRng {
    fn new(seed: u64) -> Self {
        Self {
            state: if seed == 0 {
                0x9E37_79B9_7F4A_7C15
            } else {
                seed
            },
        }
    }

    #[inline]
    fn next_f64(&mut self) -> f64 {
        let mut x = self.state;
        x ^= x >> 12;
        x ^= x << 25;
        x ^= x >> 27;
        self.state = x;
        let bits = x.wrapping_mul(0x2545_F491_4F6C_DD1D) >> 11;
        (bits as f64) * (1.0 / ((1u64 << 53) as f64))
    }

    #[inline]
    fn next_tpdf(&mut self) -> f64 {
        self.next_f64() - self.next_f64()
    }
}

struct PolyphaseResampler {
    channels: usize,
    up_factor: usize,
    down_factor: usize,
    half_taps: usize,
    taps: usize,
    table: Vec<f64>,
    history: Vec<f64>,
    filled: usize,
    start: usize,
    phase: usize,
    pushed: u64,
    pulled: u64,
}

impl PolyphaseResampler {
    fn new(input_rate: i32, output_rate: i32, channels: usize) -> Option<Self> {
        if !can_resample(input_rate, output_rate) || channels == 0 {
            return None;
        }
        let divisor = gcd(input_rate as u64, output_rate as u64);
        let up_factor = (output_rate as u64 / divisor) as usize;
        let down_factor = (input_rate as u64 / divisor) as usize;
        let half_taps =
            (ZERO_CROSSINGS * (down_factor as f64 / up_factor as f64).max(1.0)).ceil() as usize;
        let taps = half_taps.checked_mul(2)?;
        let table_len = up_factor.checked_mul(taps)?;
        let history_len = taps.checked_mul(2)?.checked_mul(channels)?;

        let mut table = vec![0.0_f64; table_len];
        let cutoff = 0.5 * CUTOFF * (up_factor as f64 / down_factor as f64).min(1.0);
        let window_divisor = bessel_i0(KAISER_BETA);
        for row in 0..up_factor {
            let offset = row as f64 / up_factor as f64;
            let mut sum = 0.0_f64;
            for tap in 0..taps {
                let distance = offset - (tap as isize - (half_taps as isize - 1)) as f64;
                let position = distance / half_taps as f64;
                let arg = (1.0 - position * position).max(0.0).sqrt();
                let window = bessel_i0(KAISER_BETA * arg) / window_divisor;
                let value = sinc(2.0 * cutoff * distance) * window;
                table[row * taps + tap] = value;
                sum += value;
            }
            if sum != 0.0 {
                for tap in 0..taps {
                    table[row * taps + tap] /= sum;
                }
            }
        }

        let mut res = Self {
            channels,
            up_factor,
            down_factor,
            half_taps,
            taps,
            table,
            history: vec![0.0; history_len],
            filled: 0,
            start: 0,
            phase: 0,
            pushed: 0,
            pulled: 0,
        };
        res.reset();
        Some(res)
    }

    #[inline]
    fn ready(&self) -> bool {
        self.start + self.taps <= self.filled
    }

    #[inline]
    fn drained(&self) -> bool {
        let up = self.up_factor as u128;
        let down = self.down_factor as u128;
        let target = ((self.pushed as u128) * up).div_ceil(down);
        (self.pulled as u128) >= target
    }

    fn reset(&mut self) {
        self.history.fill(0.0);
        self.filled = self.half_taps - 1;
        self.start = 0;
        self.phase = 0;
        self.pushed = 0;
        self.pulled = 0;
    }

    fn make_room(&mut self) {
        if (self.filled + 1) * self.channels <= self.history.len() {
            return;
        }
        let src_start = self.start * self.channels;
        let src_end = self.filled * self.channels;
        self.history.copy_within(src_start..src_end, 0);
        self.filled -= self.start;
        self.start = 0;
    }

    fn push(&mut self, frame: &[f64]) {
        self.pushed += 1;
        self.make_room();
        let dst = self.filled * self.channels;
        self.history[dst..dst + self.channels].copy_from_slice(&frame[..self.channels]);
        self.filled += 1;
    }

    fn push_silence(&mut self) {
        self.make_room();
        let dst = self.filled * self.channels;
        self.history[dst..dst + self.channels].fill(0.0);
        self.filled += 1;
    }

    fn pull(&mut self, into: &mut [f64]) {
        let row = self.phase * self.taps;
        let channels = self.channels;
        let taps = self.taps;
        for (channel, out_slot) in into.iter_mut().enumerate().take(channels) {
            let mut sum = 0.0_f64;
            let mut at = self.start * channels + channel;
            for tap in 0..taps {
                sum += self.table[row + tap] * self.history[at];
                at += channels;
            }
            *out_slot = sum * HEADROOM;
        }
        self.phase += self.down_factor;
        self.start += self.phase / self.up_factor;
        self.phase %= self.up_factor;
        self.pulled += 1;
    }
}

pub struct DacFormatConverterEngine {
    encoding: DacPcmEncoding,
    channels: usize,
    output_channels: usize,
    container_bits: usize,
    wire_is_float: bool,
    in_frame_bytes: usize,
    out_frame_bytes: usize,
    scale: f64,
    left_shift: u32,
    resampler: Option<PolyphaseResampler>,
    frame: Vec<f64>,
    rng: DitherRng,
}

impl DacFormatConverterEngine {
    #[allow(clippy::too_many_arguments)]
    pub fn new(
        encoding: DacPcmEncoding,
        channels: usize,
        input_rate: i32,
        output_rate: i32,
        valid_bits: usize,
        container_bits: usize,
        output_channels: usize,
        wire_is_float: bool,
    ) -> Option<Self> {
        if channels == 0 || output_channels == 0 || input_rate <= 0 || output_rate <= 0 {
            return None;
        }
        if output_channels != channels && !(channels == 1 && output_channels == 2) {
            return None;
        }
        if !matches!(container_bits, 16 | 24 | 32) {
            return None;
        }
        if wire_is_float && container_bits != 32 {
            return None;
        }
        if !(1..=container_bits).contains(&valid_bits) {
            return None;
        }
        let in_frame_bytes = encoding.bytes_per_sample().checked_mul(channels)?;
        let out_frame_bytes = (container_bits / 8).checked_mul(output_channels)?;
        let resampler = if input_rate != output_rate {
            Some(PolyphaseResampler::new(input_rate, output_rate, channels)?)
        } else {
            None
        };
        let scale = (1u64 << (valid_bits - 1)) as f64;
        let left_shift = (32 - valid_bits) as u32;
        Some(Self {
            encoding,
            channels,
            output_channels,
            container_bits,
            wire_is_float,
            in_frame_bytes,
            out_frame_bytes,
            scale,
            left_shift,
            resampler,
            frame: vec![0.0; channels],
            rng: DitherRng::new(0),
        })
    }

    pub fn reset(&mut self) {
        if let Some(r) = self.resampler.as_mut() {
            r.reset();
        }
    }

    /// Converts as many whole frames as fit from `input` into `output`.
    /// Returns `(bytes_consumed, bytes_written)`.
    pub fn process(&mut self, input: &[u8], output: &mut [u8]) -> (usize, usize) {
        let mut in_pos = 0usize;
        let mut out_pos = 0usize;

        if self.resampler.is_none() {
            while input.len() - in_pos >= self.in_frame_bytes
                && output.len() - out_pos >= self.out_frame_bytes
            {
                self.read_frame(&input[in_pos..in_pos + self.in_frame_bytes]);
                in_pos += self.in_frame_bytes;
                self.write_frame(&mut output[out_pos..out_pos + self.out_frame_bytes]);
                out_pos += self.out_frame_bytes;
            }
            return (in_pos, out_pos);
        }

        loop {
            while self.resampler.as_ref().is_some_and(PolyphaseResampler::ready) {
                if output.len() - out_pos < self.out_frame_bytes {
                    return (in_pos, out_pos);
                }
                if let Some(res) = self.resampler.as_mut() {
                    res.pull(&mut self.frame);
                }
                self.write_frame(&mut output[out_pos..out_pos + self.out_frame_bytes]);
                out_pos += self.out_frame_bytes;
            }
            if input.len() - in_pos < self.in_frame_bytes {
                return (in_pos, out_pos);
            }
            self.read_frame(&input[in_pos..in_pos + self.in_frame_bytes]);
            in_pos += self.in_frame_bytes;
            if let Some(res) = self.resampler.as_mut() {
                res.push(&self.frame);
            }
        }
    }

    /// Flushes remaining frames inside the resampler filter tail into `output`.
    /// Returns `(bytes_written, fully_drained)`.
    pub fn drain(&mut self, output: &mut [u8]) -> (usize, bool) {
        if self.resampler.is_none() {
            return (0, true);
        }
        let mut out_pos = 0usize;
        while !self.resampler.as_ref().is_some_and(PolyphaseResampler::drained) {
            while !self.resampler.as_ref().is_some_and(PolyphaseResampler::ready) {
                if let Some(res) = self.resampler.as_mut() {
                    res.push_silence();
                }
            }
            if output.len() - out_pos < self.out_frame_bytes {
                return (out_pos, false);
            }
            if let Some(res) = self.resampler.as_mut() {
                res.pull(&mut self.frame);
            }
            self.write_frame(&mut output[out_pos..out_pos + self.out_frame_bytes]);
            out_pos += self.out_frame_bytes;
        }
        (out_pos, true)
    }

    fn read_frame(&mut self, bytes: &[u8]) {
        let bps = self.encoding.bytes_per_sample();
        for ch in 0..self.channels {
            let off = ch * bps;
            self.frame[ch] = match self.encoding {
                DacPcmEncoding::Pcm16Le => {
                    i16::from_le_bytes([bytes[off], bytes[off + 1]]) as f64 / 32_768.0
                }
                DacPcmEncoding::Pcm16Be => {
                    i16::from_be_bytes([bytes[off], bytes[off + 1]]) as f64 / 32_768.0
                }
                DacPcmEncoding::Pcm24Le => {
                    let b0 = bytes[off] as i32;
                    let b1 = bytes[off + 1] as i32;
                    let b2 = bytes[off + 2] as i8 as i32;
                    ((b2 << 16) | (b1 << 8) | b0) as f64 / 8_388_608.0
                }
                DacPcmEncoding::Pcm24Be => {
                    let b0 = bytes[off] as i8 as i32;
                    let b1 = bytes[off + 1] as i32;
                    let b2 = bytes[off + 2] as i32;
                    ((b0 << 16) | (b1 << 8) | b2) as f64 / 8_388_608.0
                }
                DacPcmEncoding::Pcm32Le => {
                    i32::from_le_bytes([bytes[off], bytes[off + 1], bytes[off + 2], bytes[off + 3]])
                        as f64
                        / 2_147_483_648.0
                }
                DacPcmEncoding::Pcm32Be => {
                    i32::from_be_bytes([bytes[off], bytes[off + 1], bytes[off + 2], bytes[off + 3]])
                        as f64
                        / 2_147_483_648.0
                }
                DacPcmEncoding::PcmFloatLe => {
                    let v = f32::from_le_bytes([
                        bytes[off],
                        bytes[off + 1],
                        bytes[off + 2],
                        bytes[off + 3],
                    ]) as f64;
                    if v.is_nan() { 0.0 } else { v }
                }
            };
        }
    }

    fn write_frame(&mut self, out: &mut [u8]) {
        let duplicate_mono = self.channels == 1 && self.output_channels == 2;
        let out_bps = self.container_bits / 8;
        let mut cursor = 0usize;

        if self.wire_is_float {
            for &val in self.frame.iter().take(self.channels) {
                let clamped = val.clamp(-1.0, 1.0) as f32;
                let bytes = clamped.to_le_bytes();
                out[cursor..cursor + 4].copy_from_slice(&bytes);
                cursor += 4;
                if duplicate_mono {
                    out[cursor..cursor + 4].copy_from_slice(&bytes);
                    cursor += 4;
                }
            }
            return;
        }

        for ch in 0..self.channels {
            let sample = self.frame[ch];
            let scaled = if sample == 0.0 {
                0.0
            } else {
                sample * self.scale + self.rng.next_tpdf()
            };
            let rounded = (scaled + 0.5).floor().clamp(-self.scale, self.scale - 1.0);
            let packed = ((rounded as i64) << self.left_shift) as i32;
            put_sample(&mut out[cursor..cursor + out_bps], packed, self.container_bits);
            cursor += out_bps;
            if duplicate_mono {
                put_sample(&mut out[cursor..cursor + out_bps], packed, self.container_bits);
                cursor += out_bps;
            }
        }
    }
}

#[inline]
fn put_sample(out: &mut [u8], sample: i32, container_bits: usize) {
    match container_bits {
        16 => {
            let bytes = ((sample >> 16) as i16).to_le_bytes();
            out[0] = bytes[0];
            out[1] = bytes[1];
        }
        24 => {
            out[0] = ((sample >> 8) & 0xFF) as u8;
            out[1] = ((sample >> 16) & 0xFF) as u8;
            out[2] = ((sample >> 24) & 0xFF) as u8;
        }
        _ => {
            let bytes = sample.to_le_bytes();
            out[0..4].copy_from_slice(&bytes);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn silence_stays_digital_silence() {
        let mut conv = DacFormatConverterEngine::new(
            DacPcmEncoding::Pcm24Le,
            2,
            96_000,
            48_000,
            16,
            16,
            2,
            false,
        )
        .unwrap();
        let input = vec![0u8; 6 * 512];
        let mut output = vec![0u8; 4 * 512];
        let (consumed, written) = conv.process(&input, &mut output);
        assert_eq!(consumed, input.len());
        assert!(written > 0);
        assert!(output[..written].iter().all(|&b| b == 0));
    }

    #[test]
    fn downsample_96k_to_48k_preserves_dc_at_headroom_and_drains_exact_count() {
        let mut conv = DacFormatConverterEngine::new(
            DacPcmEncoding::PcmFloatLe,
            1,
            96_000,
            48_000,
            24,
            32,
            1,
            true,
        )
        .unwrap();
        let in_frames = 1000usize;
        let mut input = Vec::with_capacity(in_frames * 4);
        for _ in 0..in_frames {
            input.extend_from_slice(&0.5_f32.to_le_bytes());
        }
        let mut output = vec![0u8; in_frames * 4];
        let (consumed, w1) = conv.process(&input, &mut output);
        assert_eq!(consumed, input.len());
        let (w2, drained) = conv.drain(&mut output[w1..]);
        assert!(drained);
        let out_frames = (w1 + w2) / 4;
        assert_eq!(out_frames, in_frames / 2);
        // Middle sample should be 0.5 * HEADROOM
        let mid_idx = (out_frames / 2) * 4;
        let mid = f32::from_le_bytes(output[mid_idx..mid_idx + 4].try_into().unwrap());
        assert!(
            (mid - 0.5 * HEADROOM as f32).abs() < 1e-4,
            "expected {}, got {mid}",
            0.5 * HEADROOM
        );
    }
}
