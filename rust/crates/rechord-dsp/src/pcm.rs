//! Lossless-boundary PCM conversion and quantization helpers matching `PcmBoundary.kt`.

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
}
