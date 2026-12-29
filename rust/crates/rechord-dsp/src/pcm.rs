//! Lossless-boundary PCM conversion, quantization, and bit-perfect gain kernels
//! matching `PcmBoundary.kt` and `BitPerfectPcm.kt`.

/// Encoding codes shared across `DacFormatConverter` and `BitPerfectPcm` JNI bridges.
pub const BIT_PERFECT_PCM_16_LE: u32 = 0;
pub const BIT_PERFECT_PCM_16_BE: u32 = 1;
pub const BIT_PERFECT_PCM_24_LE: u32 = 2;
pub const BIT_PERFECT_PCM_24_BE: u32 = 3;
pub const BIT_PERFECT_PCM_32_LE: u32 = 4;
pub const BIT_PERFECT_PCM_32_BE: u32 = 5;
pub const BIT_PERFECT_PCM_FLOAT_LE: u32 = 6;

/// Media3's `ToFloatPcmAudioProcessor` int-to-float factor, kept to the bit.
const MEDIA3_FLOAT_FACTOR: f64 = 1.0 / (0x7FFF_FFFF_u32 as f64);

/// Clamps and quantizes a normalized Float32 sample to a signed 16-bit integer.
///
/// Uses round-half-toward-+infinity (`floor(x + 0.5)`) to match Java/Kotlin `Math.round(Float)`.
#[inline]
pub fn clamp_16_from_float(f: f32) -> i16 {
    if f.is_nan() || f == 0.0 {
        return 0;
    }
    let scaled = f * 32_768.0;
    if scaled <= -32_768.0 {
        return i16::MIN;
    }
    if scaled >= 32_767.0 {
        return i16::MAX;
    }
    (scaled + 0.5).floor() as i16
}

/// Clamps and quantizes a normalized Float32 sample to a signed 16-bit integer with optional
/// triangular-PDF dither. Samples already on the 16-bit grid or at exact digital silence (`0.0`)
/// are never dithered, preserving bit-exact round-trip behavior.
#[inline]
pub fn clamp_16_from_float_dithered(f: f32, dither: bool, noise_diff: f32) -> i16 {
    if f.is_nan() || f == 0.0 {
        return 0;
    }
    let exact = f * 32_768.0;
    let on_grid = exact == exact.floor();
    let jitter = if dither && !on_grid { noise_diff } else { 0.0 };
    let scaled = exact + jitter;
    if scaled <= -32_768.0 {
        return i16::MIN;
    }
    if scaled >= 32_767.0 {
        return i16::MAX;
    }
    (scaled + 0.5).floor() as i16
}

/// Clamps and quantizes a normalized Float32 sample to a signed 24-bit integer (`-8388608..8388607`).
#[inline]
pub fn clamp_24_from_float(f: f32) -> i32 {
    if f.is_nan() {
        return 0;
    }
    let scaled = f * 8_388_608.0;
    if scaled <= -8_388_608.0 {
        return -8_388_608;
    }
    if scaled >= 8_388_607.0 {
        return 8_388_607;
    }
    (scaled + 0.5).floor() as i32
}

/// Clamps and quantizes a normalized Float32 sample to a signed 32-bit integer.
#[inline]
pub fn clamp_32_from_float(f: f32) -> i32 {
    if f.is_nan() {
        return 0;
    }
    let scaled = (f as f64) * 2_147_483_648.0;
    if scaled <= -2_147_483_648.0 {
        return i32::MIN;
    }
    if scaled >= 2_147_483_647.0 {
        return i32::MAX;
    }
    (scaled + 0.5).floor() as i32
}

/// Sanitizes Float32 samples: NaN -> `0.0`, +inf -> `+1.0`, -inf -> `-1.0`.
#[inline]
pub fn sanitize_float(f: f32) -> f32 {
    if f.is_nan() {
        0.0
    } else if f == f32::INFINITY {
        1.0
    } else if f == f32::NEG_INFINITY {
        -1.0
    } else {
        f
    }
}

// ── BitPerfectPcm hot-loop kernels ────────────────────────────────────────────

#[inline]
fn encoding_bytes_and_bits(encoding: u32) -> Option<(usize, u32, bool)> {
    match encoding {
        BIT_PERFECT_PCM_16_LE => Some((2, 16, false)),
        BIT_PERFECT_PCM_16_BE => Some((2, 16, true)),
        BIT_PERFECT_PCM_24_LE => Some((3, 24, false)),
        BIT_PERFECT_PCM_24_BE => Some((3, 24, true)),
        BIT_PERFECT_PCM_32_LE => Some((4, 32, false)),
        BIT_PERFECT_PCM_32_BE => Some((4, 32, true)),
        BIT_PERFECT_PCM_FLOAT_LE => Some((4, 24, false)),
        _ => None,
    }
}

#[inline]
pub fn recover_24(value: f32) -> i32 {
    if value.is_nan() {
        return 0;
    }
    let scaled = ((value as f64) * (0x7FFF_FFFF_u32 as f64) / 256.0).round_ties_even();
    scaled.clamp(-8_388_608.0, 8_388_607.0) as i32
}

#[inline]
pub fn is_exact_24(value: f32, sample: i32) -> bool {
    value == (sample as f32) / 8_388_608.0
        || value == (MEDIA3_FLOAT_FACTOR * ((sample.wrapping_shl(8)) as f64)) as f32
}

#[inline]
fn read_24_signed(slice: &[u8], big_endian: bool) -> i32 {
    if big_endian {
        (((slice[0] as i8) as i32) << 16) | ((slice[1] as i32) << 8) | (slice[2] as i32)
    } else {
        (((slice[2] as i8) as i32) << 16) | ((slice[1] as i32) << 8) | (slice[0] as i32)
    }
}

#[inline]
fn write_sample_le(dst: &mut [u8], sample: i32, output_bits: u32) {
    match output_bits {
        16 => {
            let s = (sample >> 16) as i16;
            dst[0..2].copy_from_slice(&s.to_le_bytes());
        }
        24 => {
            dst[0] = (sample >> 8) as u8;
            dst[1] = (sample >> 16) as u8;
            dst[2] = (sample >> 24) as u8;
        }
        _ => {
            dst[0..4].copy_from_slice(&sample.to_le_bytes());
        }
    }
}

/// Converts whole frames from `input` into little-endian integer PCM (`16`/`24`/`32` bits)
/// in `output`. Supports mono->stereo duplication and IEEE-754 float32 exact-24b recovery.
///
/// Returns `Some((frames_converted, exact))`, or `None` if arguments are invalid.
pub fn bit_perfect_convert(
    input: &[u8],
    encoding: u32,
    in_channels: usize,
    output_bits: u32,
    output: &mut [u8],
    out_channels: usize,
) -> Option<(usize, bool)> {
    let (in_bytes, src_bits, is_be) = encoding_bytes_and_bits(encoding)?;
    if !matches!(output_bits, 16 | 24 | 32) || output_bits < src_bits || in_channels == 0 {
        return None;
    }
    if !(out_channels == in_channels || (in_channels == 1 && out_channels == 2)) {
        return None;
    }
    let out_bytes = (output_bits / 8) as usize;
    let in_frame_bytes = in_bytes.checked_mul(in_channels)?;
    let out_frame_bytes = out_bytes.checked_mul(out_channels)?;
    let frames = (input.len() / in_frame_bytes).min(output.len() / out_frame_bytes);
    if frames == 0 {
        return Some((0, true));
    }

    if out_channels == in_channels
        && !is_be
        && in_bytes == out_bytes
        && encoding != BIT_PERFECT_PCM_FLOAT_LE
    {
        let byte_count = frames * in_frame_bytes;
        output[..byte_count].copy_from_slice(&input[..byte_count]);
        return Some((frames, true));
    }

    let duplicate_mono = in_channels == 1 && out_channels == 2;
    let sample_count = frames * in_channels;
    let mut exact = true;
    let mut in_off = 0usize;
    let mut out_off = 0usize;

    for _ in 0..sample_count {
        let sample: i32 = match encoding {
            BIT_PERFECT_PCM_16_LE => {
                (i16::from_le_bytes([input[in_off], input[in_off + 1]]) as i32) << 16
            }
            BIT_PERFECT_PCM_16_BE => {
                (i16::from_be_bytes([input[in_off], input[in_off + 1]]) as i32) << 16
            }
            BIT_PERFECT_PCM_24_LE => read_24_signed(&input[in_off..in_off + 3], false) << 8,
            BIT_PERFECT_PCM_24_BE => read_24_signed(&input[in_off..in_off + 3], true) << 8,
            BIT_PERFECT_PCM_32_LE => i32::from_le_bytes([
                input[in_off],
                input[in_off + 1],
                input[in_off + 2],
                input[in_off + 3],
            ]),
            BIT_PERFECT_PCM_32_BE => i32::from_be_bytes([
                input[in_off],
                input[in_off + 1],
                input[in_off + 2],
                input[in_off + 3],
            ]),
            BIT_PERFECT_PCM_FLOAT_LE => {
                let value = f32::from_le_bytes([
                    input[in_off],
                    input[in_off + 1],
                    input[in_off + 2],
                    input[in_off + 3],
                ]);
                let recovered = recover_24(value);
                if exact && !is_exact_24(value, recovered) {
                    exact = false;
                }
                recovered.wrapping_shl(8)
            }
            _ => return None,
        };
        in_off += in_bytes;

        write_sample_le(&mut output[out_off..out_off + out_bytes], sample, output_bits);
        out_off += out_bytes;
        if duplicate_mono {
            write_sample_le(&mut output[out_off..out_off + out_bytes], sample, output_bits);
            out_off += out_bytes;
        }
    }

    Some((frames, exact))
}

/// Converts whole frames from `input` into little-endian IEEE-754 float32 PCM in `output`.
/// Returns `Some((frames_converted, exact))`.
pub fn bit_perfect_convert_to_float(
    input: &[u8],
    encoding: u32,
    in_channels: usize,
    output: &mut [u8],
    out_channels: usize,
) -> Option<(usize, bool)> {
    let (in_bytes, _, _) = encoding_bytes_and_bits(encoding)?;
    if in_channels == 0 {
        return None;
    }
    if !(out_channels == in_channels || (in_channels == 1 && out_channels == 2)) {
        return None;
    }
    let in_frame_bytes = in_bytes.checked_mul(in_channels)?;
    let out_frame_bytes = 4usize.checked_mul(out_channels)?;
    let frames = (input.len() / in_frame_bytes).min(output.len() / out_frame_bytes);
    if frames == 0 {
        return Some((0, true));
    }

    if out_channels == in_channels && encoding == BIT_PERFECT_PCM_FLOAT_LE {
        let byte_count = frames * in_frame_bytes;
        output[..byte_count].copy_from_slice(&input[..byte_count]);
        return Some((frames, true));
    }

    let duplicate_mono = in_channels == 1 && out_channels == 2;
    let exact = encoding != BIT_PERFECT_PCM_32_LE && encoding != BIT_PERFECT_PCM_32_BE;
    let sample_count = frames * in_channels;
    let mut in_off = 0usize;
    let mut out_off = 0usize;

    for _ in 0..sample_count {
        let sample: f32 = match encoding {
            BIT_PERFECT_PCM_16_LE => {
                (i16::from_le_bytes([input[in_off], input[in_off + 1]]) as f32) / 32_768.0
            }
            BIT_PERFECT_PCM_16_BE => {
                (i16::from_be_bytes([input[in_off], input[in_off + 1]]) as f32) / 32_768.0
            }
            BIT_PERFECT_PCM_24_LE => {
                (read_24_signed(&input[in_off..in_off + 3], false) as f32) / 8_388_608.0
            }
            BIT_PERFECT_PCM_24_BE => {
                (read_24_signed(&input[in_off..in_off + 3], true) as f32) / 8_388_608.0
            }
            BIT_PERFECT_PCM_32_LE => {
                let v = i32::from_le_bytes([
                    input[in_off],
                    input[in_off + 1],
                    input[in_off + 2],
                    input[in_off + 3],
                ]);
                ((v as f64) / 2_147_483_648.0) as f32
            }
            BIT_PERFECT_PCM_32_BE => {
                let v = i32::from_be_bytes([
                    input[in_off],
                    input[in_off + 1],
                    input[in_off + 2],
                    input[in_off + 3],
                ]);
                ((v as f64) / 2_147_483_648.0) as f32
            }
            BIT_PERFECT_PCM_FLOAT_LE => f32::from_le_bytes([
                input[in_off],
                input[in_off + 1],
                input[in_off + 2],
                input[in_off + 3],
            ]),
            _ => return None,
        };
        in_off += in_bytes;

        let fbytes = sample.to_le_bytes();
        output[out_off..out_off + 4].copy_from_slice(&fbytes);
        out_off += 4;
        if duplicate_mono {
            output[out_off..out_off + 4].copy_from_slice(&fbytes);
            out_off += 4;
        }
    }

    Some((frames, exact))
}

/// Scales little-endian float32 PCM in place by `gain`.
pub fn bit_perfect_apply_float_gain_in_place(buf: &mut [u8], gain: f64) {
    let g = gain as f32;
    for chunk in buf.as_chunks_mut::<4>().0 {
        let v = f32::from_le_bytes(*chunk);
        *chunk = (v * g).to_le_bytes();
    }
}

/// Scales little-endian float32 PCM from `input` into non-overlapping `output` by `gain`.
pub fn bit_perfect_apply_float_gain_copy(input: &[u8], output: &mut [u8], gain: f64) {
    let g = gain as f32;
    let count = input.len().min(output.len()) & !3;
    for (src, dst) in input[..count]
        .as_chunks::<4>()
        .0
        .iter()
        .zip(output[..count].as_chunks_mut::<4>().0.iter_mut())
    {
        let v = f32::from_le_bytes(*src);
        *dst = (v * g).to_le_bytes();
    }
}

#[inline]
fn scale_int_sample(src: &[u8], dst: &mut [u8], padding: u32, gain: f64) {
    let sample_bytes = src.len();
    let mut sample: i32 = (src[sample_bytes - 1] as i8) as i32;
    for i in (0..sample_bytes - 1).rev() {
        sample = (sample << 8) | (src[i] as i32);
    }
    let scaled = (((sample >> padding) as f64) * gain) as i32;
    let value = scaled.wrapping_shl(padding);
    for (i, out_b) in dst.iter_mut().enumerate().take(sample_bytes) {
        *out_b = ((value >> (i * 8)) & 0xFF) as u8;
    }
}

/// Scales little-endian integer PCM (`output_bits` in 16/24/32, `valid_bits <= output_bits`)
/// in place by `gain`. Returns `false` if bit-depth parameters are invalid.
pub fn bit_perfect_apply_int_gain_in_place(
    buf: &mut [u8],
    output_bits: u32,
    valid_bits: u32,
    gain: f64,
) -> bool {
    if !matches!(output_bits, 16 | 24 | 32) || valid_bits == 0 || valid_bits > output_bits {
        return false;
    }
    let sample_bytes = (output_bits / 8) as usize;
    let padding = output_bits - valid_bits;
    let count = (buf.len() / sample_bytes) * sample_bytes;
    let mut tmp = [0u8; 4];
    for chunk in buf[..count].chunks_exact_mut(sample_bytes) {
        tmp[..sample_bytes].copy_from_slice(chunk);
        scale_int_sample(&tmp[..sample_bytes], chunk, padding, gain);
    }
    true
}

/// Scales little-endian integer PCM from `input` into non-overlapping `output` by `gain`.
/// Returns `false` if bit-depth parameters are invalid.
pub fn bit_perfect_apply_int_gain_copy(
    input: &[u8],
    output: &mut [u8],
    output_bits: u32,
    valid_bits: u32,
    gain: f64,
) -> bool {
    if !matches!(output_bits, 16 | 24 | 32) || valid_bits == 0 || valid_bits > output_bits {
        return false;
    }
    let sample_bytes = (output_bits / 8) as usize;
    let padding = output_bits - valid_bits;
    let count = (input.len().min(output.len()) / sample_bytes) * sample_bytes;
    for (src, dst) in input[..count]
        .chunks_exact(sample_bytes)
        .zip(output[..count].chunks_exact_mut(sample_bytes))
    {
        scale_int_sample(src, dst, padding, gain);
    }
    true
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pcm16_roundtrip_is_bit_exact() {
        for s in i16::MIN..=i16::MAX {
            let f = (s as f32) / 32_768.0;
            assert_eq!(clamp_16_from_float(f), s);
            assert_eq!(clamp_16_from_float_dithered(f, true, 0.42), s);
        }
    }

    #[test]
    fn sanitize_handles_nan_and_inf() {
        assert_eq!(sanitize_float(f32::NAN), 0.0);
        assert_eq!(sanitize_float(f32::INFINITY), 1.0);
        assert_eq!(sanitize_float(f32::NEG_INFINITY), -1.0);
        assert_eq!(sanitize_float(0.25), 0.25);
    }

    #[test]
    fn bit_perfect_float_roundtrip_matches_decoder_and_media3_factors() {
        let samples = [-8_388_608i32, -1, 0, 1, 123_456, -4_321_098, 8_388_607];
        // Decoder exact scaling x / 2^23
        let mut in_dec = Vec::new();
        for &s in &samples {
            in_dec.extend_from_slice(&((s as f32) / 8_388_608.0).to_le_bytes());
        }
        let mut out32 = vec![0u8; samples.len() * 4];
        let (frames, exact) =
            bit_perfect_convert(&in_dec, BIT_PERFECT_PCM_FLOAT_LE, 1, 32, &mut out32, 1).unwrap();
        assert_eq!(frames, samples.len());
        assert!(exact);
        for (i, &s) in samples.iter().enumerate() {
            let actual = i32::from_le_bytes(out32[i * 4..i * 4 + 4].try_into().unwrap());
            assert_eq!(actual, s << 8);
        }

        // Media3 factor scaling (1.0 / 0x7FFFFFFF) * (s << 8)
        let mut in_m3 = Vec::new();
        for &s in &samples {
            let f = (MEDIA3_FLOAT_FACTOR * ((s.wrapping_shl(8)) as f64)) as f32;
            in_m3.extend_from_slice(&f.to_le_bytes());
        }
        let mut out24 = vec![0u8; samples.len() * 3];
        let (frames2, exact2) =
            bit_perfect_convert(&in_m3, BIT_PERFECT_PCM_FLOAT_LE, 1, 24, &mut out24, 1).unwrap();
        assert_eq!(frames2, samples.len());
        assert!(exact2);
        for (i, &s) in samples.iter().enumerate() {
            let actual = read_24_signed(&out24[i * 3..i * 3 + 3], false);
            assert_eq!(actual, s);
        }
    }

    #[test]
    fn bit_perfect_mono_to_stereo_and_int_gain_in_place() {
        let mut inp = Vec::new();
        inp.extend_from_slice(&0x1234i16.to_le_bytes());
        inp.extend_from_slice(&(-0x2345i16).to_le_bytes());
        let mut out = vec![0u8; 8];
        let (frames, exact) =
            bit_perfect_convert(&inp, BIT_PERFECT_PCM_16_LE, 1, 16, &mut out, 2).unwrap();
        assert_eq!(frames, 2);
        assert!(exact);
        assert_eq!(i16::from_le_bytes([out[0], out[1]]), 0x1234);
        assert_eq!(i16::from_le_bytes([out[2], out[3]]), 0x1234);
        assert_eq!(i16::from_le_bytes([out[4], out[5]]), -0x2345);
        assert_eq!(i16::from_le_bytes([out[6], out[7]]), -0x2345);

        // In-place int gain on 32-bit container carrying 24 valid bits
        let mut gain_buf = (1000i32 << 8).to_le_bytes().to_vec();
        assert!(bit_perfect_apply_int_gain_in_place(&mut gain_buf, 32, 24, 0.5));
        let scaled = i32::from_le_bytes(gain_buf.as_slice().try_into().unwrap());
        assert_eq!(scaled, 500 << 8);
        assert!(!bit_perfect_apply_int_gain_in_place(&mut gain_buf, 32, 40, 0.5));

        // Big-endian 24-bit -> Float32 mono-to-stereo + float gain copy/in-place
        let be24 = [0x80u8, 0x00, 0x00, 0x7F, 0xFF, 0xFF];
        let mut flt_out = vec![0u8; 16];
        let (f_cnt, f_exact) =
            bit_perfect_convert_to_float(&be24, BIT_PERFECT_PCM_24_BE, 1, &mut flt_out, 2).unwrap();
        assert_eq!(f_cnt, 2);
        assert!(f_exact);
        assert_eq!(f32::from_le_bytes(flt_out[0..4].try_into().unwrap()), -1.0);
        assert_eq!(f32::from_le_bytes(flt_out[4..8].try_into().unwrap()), -1.0);
        bit_perfect_apply_float_gain_in_place(&mut flt_out, 0.5);
        assert_eq!(f32::from_le_bytes(flt_out[0..4].try_into().unwrap()), -0.5);
    }
}
