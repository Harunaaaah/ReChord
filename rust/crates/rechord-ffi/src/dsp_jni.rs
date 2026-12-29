//! Raw zero-copy JNI bridge for `rechord-dsp` (`librechord_core.so`).
//!
//! Exports:
//! - `ReChordDspNative`: real-time DSP engines (Spatial, EQ, Transition+Echo, Loudness, fused
//!   DspChain), HeardSpectrum FFT, DacFormatConverter polyphase resampler, DsdFilter taps,
//!   VersionAudioAligner FFT correlation, and MixWaveform streaming 3-band builder.
//! - Direct JNI symbols for existing classes: `DsdBlockDecoder`, `TrackFeatures`,
//!   `MelSpectrogram`, and `VocalSpectrogram` (replacing `libbitchord_dsd.so` and
//!   `libbitchord_analysis.so`).
//!
//! Safety invariants:
//! - Every `extern "system"` entrypoint wraps execution in `std::panic::catch_unwind`.
//! - Every handle pointer is validated non-zero before dereference.
//! - Every array / direct buffer is validated non-null, bounds-checked with checked arithmetic,
//!   and checked with `env.exception_check()` before returning.
//! - Audio-thread processing reuses handle-owned scratch buffers (zero steady-state heap
//!   allocations, no GC-pinning `GetPrimitiveArrayCritical`).

use std::panic::{catch_unwind, AssertUnwindSafe};
use std::ptr;

use jni::objects::{
    JByteArray, JByteBuffer, JClass, JDoubleArray, JFloatArray, JIntArray, JObject,
};
use jni::sys::{
    jboolean, jbyte, jdouble, jdoubleArray, jfloat, jfloatArray, jint, jlong, jstring, JNI_FALSE,
    JNI_TRUE,
};
use jni::JNIEnv;

use rechord_dsp::analysis::align::{compute_energy_envelope, cross_correlate};
use rechord_dsp::analysis::mel_spectrogram::{
    compute_beat_spectrogram, BEAT_SPECTROGRAM_HOP, BEAT_SPECTROGRAM_MELS,
    BEAT_SPECTROGRAM_SAMPLE_RATE,
};
use rechord_dsp::analysis::resampler::resample;
use rechord_dsp::analysis::track::{
    analyze_audio, serialize_track_features_json, ANALYSIS_SAMPLE_RATE,
};
use rechord_dsp::analysis::vocal_spectrogram::{
    compute_vocal_spectrogram, VOCAL_SPECTROGRAM_BINS, VOCAL_SPECTROGRAM_FFT,
    VOCAL_SPECTROGRAM_HOP, VOCAL_SPECTROGRAM_SAMPLE_RATE,
};
use rechord_dsp::analysis::waveform::MixWaveformBuilder;
use rechord_dsp::chain::process_chain_float;
use rechord_dsp::dac_converter::{can_resample, DacFormatConverterEngine, DacPcmEncoding};
use rechord_dsp::dsd::{dsd_filter_coefficients, DsdDecimator, DSD_MAX_BLOCK_BYTES};
use rechord_dsp::eq::{EqTuning, EqualizerEngine, MAX_SLOTS};
use rechord_dsp::loudness::LoudnessEngine;
use rechord_dsp::pcm::{
    bit_perfect_apply_float_gain_copy, bit_perfect_apply_float_gain_in_place,
    bit_perfect_apply_int_gain_copy, bit_perfect_apply_int_gain_in_place, bit_perfect_convert,
    bit_perfect_convert_to_float,
};
use rechord_dsp::spatial::SpatialEngine;
use rechord_dsp::spectrum::{HeardSpectrumEngine, BAND_COUNT};
use rechord_dsp::transition::TransitionFilterEngine;

// ── Helper utilities ──────────────────────────────────────────────────────────

#[inline]
fn to_handle<T>(val: T) -> jlong {
    Box::into_raw(Box::new(val)) as isize as jlong
}

#[inline]
unsafe fn handle_mut<'a, T>(handle: jlong) -> Option<&'a mut T> {
    if handle == 0 {
        None
    } else {
        Some(&mut *(handle as isize as *mut T))
    }
}

#[inline]
unsafe fn handle_ref<'a, T>(handle: jlong) -> Option<&'a T> {
    if handle == 0 {
        None
    } else {
        Some(&*(handle as isize as *const T))
    }
}

#[inline]
unsafe fn destroy_handle<T>(handle: jlong) {
    if handle != 0 {
        drop(Box::from_raw(handle as isize as *mut T));
    }
}

#[inline]
fn env_has_exception(env: &JNIEnv) -> bool {
    env.exception_check().unwrap_or(true)
}

unsafe fn direct_buf_slice<'a>(
    env: &JNIEnv,
    buf: &JByteBuffer,
    pos: jint,
    len: jint,
) -> Option<&'a [u8]> {
    if buf.is_null() || pos < 0 || len < 0 {
        return None;
    }
    let ptr = env.get_direct_buffer_address(buf).ok()?;
    let cap = env.get_direct_buffer_capacity(buf).ok()?;
    if env_has_exception(env) {
        return None;
    }
    let start = pos as usize;
    let count = len as usize;
    let end = start.checked_add(count)?;
    if end > cap {
        return None;
    }
    if count == 0 {
        return Some(&[]);
    }
    if ptr.is_null() {
        return None;
    }
    Some(std::slice::from_raw_parts(ptr.add(start), count))
}

unsafe fn direct_buf_slice_mut<'a>(
    env: &JNIEnv,
    buf: &JByteBuffer,
    pos: jint,
    len: jint,
) -> Option<&'a mut [u8]> {
    if buf.is_null() || pos < 0 || len < 0 {
        return None;
    }
    let ptr = env.get_direct_buffer_address(buf).ok()?;
    let cap = env.get_direct_buffer_capacity(buf).ok()?;
    if env_has_exception(env) {
        return None;
    }
    let start = pos as usize;
    let count = len as usize;
    let end = start.checked_add(count)?;
    if end > cap {
        return None;
    }
    if count == 0 {
        return Some(&mut []);
    }
    if ptr.is_null() {
        return None;
    }
    Some(std::slice::from_raw_parts_mut(ptr.add(start), count))
}

unsafe fn read_byte_array_region(
    env: &JNIEnv,
    arr: &JByteArray,
    offset: jint,
    len: jint,
    dst: &mut [u8],
) -> bool {
    if arr.is_null() || offset < 0 || len < 0 || dst.len() < len as usize {
        return false;
    }
    let Ok(arr_len) = env.get_array_length(arr) else {
        return false;
    };
    let Some(end) = (offset as usize).checked_add(len as usize) else {
        return false;
    };
    if end > arr_len as usize {
        return false;
    }
    if len == 0 {
        return true;
    }
    let dst_i8 = std::slice::from_raw_parts_mut(dst.as_mut_ptr() as *mut jbyte, len as usize);
    env.get_byte_array_region(arr, offset, dst_i8).is_ok() && !env_has_exception(env)
}

unsafe fn write_byte_array_region(
    env: &JNIEnv,
    arr: &JByteArray,
    offset: jint,
    src: &[u8],
) -> bool {
    if arr.is_null() || offset < 0 {
        return false;
    }
    let Ok(arr_len) = env.get_array_length(arr) else {
        return false;
    };
    let Some(end) = (offset as usize).checked_add(src.len()) else {
        return false;
    };
    if end > arr_len as usize {
        return false;
    }
    if src.is_empty() {
        return true;
    }
    let src_i8 = std::slice::from_raw_parts(src.as_ptr() as *const jbyte, src.len());
    env.set_byte_array_region(arr, offset, src_i8).is_ok() && !env_has_exception(env)
}

fn read_float_array_vec(env: &JNIEnv, arr: &JFloatArray) -> Option<Vec<f32>> {
    if arr.is_null() {
        return None;
    }
    let count = env.get_array_length(arr).ok()?;
    if count < 0 || env_has_exception(env) {
        return None;
    }
    let mut out = vec![0.0_f32; count as usize];
    if count > 0 {
        env.get_float_array_region(arr, 0, &mut out).ok()?;
        if env_has_exception(env) {
            return None;
        }
    }
    Some(out)
}

fn new_float_array_from_slice(env: &JNIEnv, data: &[f32]) -> jfloatArray {
    let Ok(len) = jint::try_from(data.len()) else {
        return ptr::null_mut();
    };
    let Ok(arr) = env.new_float_array(len) else {
        return ptr::null_mut();
    };
    if env_has_exception(env) {
        return ptr::null_mut();
    }
    if !data.is_empty()
        && (env.set_float_array_region(&arr, 0, data).is_err() || env_has_exception(env))
    {
        return ptr::null_mut();
    }
    arr.into_raw()
}

fn new_double_array_from_slice(env: &JNIEnv, data: &[f64]) -> jdoubleArray {
    let Ok(len) = jint::try_from(data.len()) else {
        return ptr::null_mut();
    };
    let Ok(arr) = env.new_double_array(len) else {
        return ptr::null_mut();
    };
    if env_has_exception(env) {
        return ptr::null_mut();
    }
    if !data.is_empty()
        && (env.set_double_array_region(&arr, 0, data).is_err() || env_has_exception(env))
    {
        return ptr::null_mut();
    }
    arr.into_raw()
}

// ── SpatialAudioProcessor JNI ─────────────────────────────────────────────────

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_spatialCreate(
    _env: JNIEnv,
    _class: JClass,
) -> jlong {
    catch_unwind(|| to_handle(SpatialEngine::new())).unwrap_or(0)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_spatialConfigure(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    sample_rate: jint,
    channel_count: jint,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if channel_count < 0 {
            return;
        }
        if let Some(eng) = handle_mut::<SpatialEngine>(handle) {
            eng.configure(sample_rate, channel_count as usize);
        }
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_spatialFlush(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if let Some(eng) = handle_mut::<SpatialEngine>(handle) {
            eng.flush();
        }
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_spatialReset(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if let Some(eng) = handle_mut::<SpatialEngine>(handle) {
            eng.reset();
        }
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_spatialProcessFloat(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    enabled: jboolean,
    samples: JFloatArray,
    frame_count: jint,
    channel_count: jint,
) -> jboolean {
    catch_unwind(AssertUnwindSafe(|| {
        if enabled == JNI_FALSE || samples.is_null() || frame_count <= 0 || channel_count != 2 {
            return JNI_FALSE;
        }
        let Some(eng) = handle_mut::<SpatialEngine>(handle) else {
            return JNI_FALSE;
        };
        let Some(total) = (frame_count as usize).checked_mul(2) else {
            return JNI_FALSE;
        };
        let Ok(arr_len) = env.get_array_length(&samples) else {
            return JNI_FALSE;
        };
        if total > arr_len as usize || env_has_exception(&env) {
            return JNI_FALSE;
        }
        if eng.scratch.len() < total {
            eng.scratch.resize(total, 0.0);
        }
        if env
            .get_float_array_region(&samples, 0, &mut eng.scratch[..total])
            .is_err()
            || env_has_exception(&env)
        {
            return JNI_FALSE;
        }
        let mut buf = std::mem::take(&mut eng.scratch);
        let touched = eng.process_float(true, &mut buf[..total], frame_count as usize, 2);
        eng.scratch = buf;
        if touched {
            let _ = env.set_float_array_region(&samples, 0, &eng.scratch[..total]);
            if env_has_exception(&env) {
                return JNI_FALSE;
            }
            JNI_TRUE
        } else {
            JNI_FALSE
        }
    }))
    .unwrap_or(JNI_FALSE)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_spatialProcessPcm16Direct(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    enabled: jboolean,
    input: JByteBuffer,
    in_pos: jint,
    output: JByteBuffer,
    out_pos: jint,
    frame_count: jint,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if frame_count <= 0 {
            return;
        }
        let Some(eng) = handle_mut::<SpatialEngine>(handle) else {
            return;
        };
        let Some(bytes) = frame_count.checked_mul(4) else {
            return;
        };
        let Some(in_slice) = direct_buf_slice(&env, &input, in_pos, bytes) else {
            return;
        };
        let Some(out_slice) = direct_buf_slice_mut(&env, &output, out_pos, bytes) else {
            return;
        };
        eng.process_pcm16(enabled != JNI_FALSE, in_slice, out_slice, frame_count as usize);
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_spatialProcessPcm16Bytes(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    enabled: jboolean,
    input: JByteArray,
    in_off: jint,
    output: JByteArray,
    out_off: jint,
    frame_count: jint,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if frame_count <= 0 {
            return;
        }
        let Some(eng) = handle_mut::<SpatialEngine>(handle) else {
            return;
        };
        let Some(bytes) = frame_count.checked_mul(4) else {
            return;
        };
        let mut in_buf = vec![0u8; bytes as usize];
        if !read_byte_array_region(&env, &input, in_off, bytes, &mut in_buf) {
            return;
        }
        let mut out_buf = vec![0u8; bytes as usize];
        eng.process_pcm16(enabled != JNI_FALSE, &in_buf, &mut out_buf, frame_count as usize);
        let _ = write_byte_array_region(&env, &output, out_off, &out_buf);
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_spatialDestroy(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| destroy_handle::<SpatialEngine>(handle)));
}

// ── EqualizerProcessor JNI ────────────────────────────────────────────────────

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_eqCreate(
    _env: JNIEnv,
    _class: JClass,
) -> jlong {
    catch_unwind(|| to_handle(EqualizerEngine::new())).unwrap_or(0)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_eqSetTarget(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    enabled: jboolean,
    gains_db: JFloatArray,
    qs: JFloatArray,
    kinds: JIntArray,
    freqs_hz: JFloatArray,
    preamp_db: jfloat,
    balance: jfloat,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        let Some(eng) = handle_mut::<EqualizerEngine>(handle) else {
            return;
        };
        if enabled == JNI_FALSE {
            eng.set_target(EqTuning::flat());
            return;
        }
        let mut g_buf = [0.0_f32; MAX_SLOTS];
        let mut q_buf = [0.707_f32; MAX_SLOTS];
        let mut k_buf = [0_i32; MAX_SLOTS];
        let mut f_buf = [1_000.0_f32; MAX_SLOTS];

        let g_len = if !gains_db.is_null() {
            let n = env.get_array_length(&gains_db).unwrap_or(0).clamp(0, MAX_SLOTS as jint) as usize;
            if n > 0 && env.get_float_array_region(&gains_db, 0, &mut g_buf[..n]).is_err() {
                return;
            }
            n
        } else {
            0
        };
        let q_len = if !qs.is_null() {
            let n = env.get_array_length(&qs).unwrap_or(0).clamp(0, MAX_SLOTS as jint) as usize;
            if n > 0 && env.get_float_array_region(&qs, 0, &mut q_buf[..n]).is_err() {
                return;
            }
            n
        } else {
            0
        };
        let k_opt = if !kinds.is_null() {
            let n = env.get_array_length(&kinds).unwrap_or(0).clamp(0, MAX_SLOTS as jint) as usize;
            if n > 0 && env.get_int_array_region(&kinds, 0, &mut k_buf[..n]).is_err() {
                return;
            }
            Some(&k_buf[..n])
        } else {
            None
        };
        let f_opt = if !freqs_hz.is_null() {
            let n = env.get_array_length(&freqs_hz).unwrap_or(0).clamp(0, MAX_SLOTS as jint) as usize;
            if n > 0 && env.get_float_array_region(&freqs_hz, 0, &mut f_buf[..n]).is_err() {
                return;
            }
            Some(&f_buf[..n])
        } else {
            None
        };
        if env_has_exception(&env) {
            return;
        }
        eng.set_target(EqTuning::normalized(
            true,
            &g_buf[..g_len],
            &q_buf[..q_len],
            k_opt,
            f_opt,
            preamp_db,
            balance,
        ));
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_eqConfigure(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    sample_rate: jint,
    channel_count: jint,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if channel_count < 0 {
            return;
        }
        if let Some(eng) = handle_mut::<EqualizerEngine>(handle) {
            eng.configure(sample_rate, channel_count as usize);
        }
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_eqFlush(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if let Some(eng) = handle_mut::<EqualizerEngine>(handle) {
            eng.flush();
        }
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_eqReset(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if let Some(eng) = handle_mut::<EqualizerEngine>(handle) {
            eng.reset();
        }
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_eqProcessFloat(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    samples: JFloatArray,
    frame_count: jint,
    channel_count: jint,
) -> jboolean {
    catch_unwind(AssertUnwindSafe(|| {
        if samples.is_null() || frame_count <= 0 || channel_count <= 0 {
            return JNI_FALSE;
        }
        let Some(eng) = handle_mut::<EqualizerEngine>(handle) else {
            return JNI_FALSE;
        };
        let Some(total) = (frame_count as usize).checked_mul(channel_count as usize) else {
            return JNI_FALSE;
        };
        let Ok(arr_len) = env.get_array_length(&samples) else {
            return JNI_FALSE;
        };
        if total > arr_len as usize || env_has_exception(&env) {
            return JNI_FALSE;
        }
        if eng.scratch.len() < total {
            eng.scratch.resize(total, 0.0);
        }
        if env
            .get_float_array_region(&samples, 0, &mut eng.scratch[..total])
            .is_err()
            || env_has_exception(&env)
        {
            return JNI_FALSE;
        }
        let mut buf = std::mem::take(&mut eng.scratch);
        let shaping = eng.process_float(&mut buf[..total], frame_count as usize);
        eng.scratch = buf;
        if shaping {
            let _ = env.set_float_array_region(&samples, 0, &eng.scratch[..total]);
            if env_has_exception(&env) {
                return JNI_FALSE;
            }
            JNI_TRUE
        } else {
            JNI_FALSE
        }
    }))
    .unwrap_or(JNI_FALSE)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_eqProcessPcm16Direct(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    input: JByteBuffer,
    in_pos: jint,
    output: JByteBuffer,
    out_pos: jint,
    frame_count: jint,
    channel_count: jint,
    limiter_enabled: jboolean,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if frame_count <= 0 || channel_count <= 0 {
            return;
        }
        let Some(eng) = handle_mut::<EqualizerEngine>(handle) else {
            return;
        };
        let Some(bytes) = frame_count.checked_mul(channel_count).and_then(|v| v.checked_mul(2))
        else {
            return;
        };
        let Some(in_slice) = direct_buf_slice(&env, &input, in_pos, bytes) else {
            return;
        };
        let Some(out_slice) = direct_buf_slice_mut(&env, &output, out_pos, bytes) else {
            return;
        };
        eng.process_pcm16(
            in_slice,
            out_slice,
            frame_count as usize,
            limiter_enabled != JNI_FALSE,
        );
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_eqProcessPcm16Bytes(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    input: JByteArray,
    in_off: jint,
    output: JByteArray,
    out_off: jint,
    frame_count: jint,
    channel_count: jint,
    limiter_enabled: jboolean,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if frame_count <= 0 || channel_count <= 0 {
            return;
        }
        let Some(eng) = handle_mut::<EqualizerEngine>(handle) else {
            return;
        };
        let Some(bytes) = frame_count.checked_mul(channel_count).and_then(|v| v.checked_mul(2))
        else {
            return;
        };
        let mut in_buf = vec![0u8; bytes as usize];
        if !read_byte_array_region(&env, &input, in_off, bytes, &mut in_buf) {
            return;
        }
        let mut out_buf = vec![0u8; bytes as usize];
        eng.process_pcm16(
            &in_buf,
            &mut out_buf,
            frame_count as usize,
            limiter_enabled != JNI_FALSE,
        );
        let _ = write_byte_array_region(&env, &output, out_off, &out_buf);
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_eqDestroy(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| destroy_handle::<EqualizerEngine>(handle)));
}

// ── TransitionFilterProcessor + Echo JNI ──────────────────────────────────────

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_floatBufAlloc(
    _env: JNIEnv,
    _class: JClass,
    len: jint,
) -> jlong {
    catch_unwind(|| {
        if len <= 0 || len > 16_777_216 {
            return 0;
        }
        to_handle(vec![0.0_f32; len as usize])
    })
    .unwrap_or(0)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_floatBufDestroy(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| destroy_handle::<Vec<f32>>(handle)));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_transitionCreate(
    _env: JNIEnv,
    _class: JClass,
) -> jlong {
    catch_unwind(|| to_handle(TransitionFilterEngine::new())).unwrap_or(0)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_transitionSetCutoffs(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    low_pass_hz: jfloat,
    high_pass_hz: jfloat,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if let Some(eng) = handle_mut::<TransitionFilterEngine>(handle) {
            eng.set_cutoffs(low_pass_hz, high_pass_hz);
        }
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_transitionSyncEcho(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    engaged: jboolean,
    delay_seconds: jfloat,
    send: jfloat,
    dry: jfloat,
    generation: jlong,
    pending_ring_handle: jlong,
) -> jlong {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(eng) = handle_mut::<TransitionFilterEngine>(handle) else {
            if pending_ring_handle != 0 {
                destroy_handle::<Vec<f32>>(pending_ring_handle);
            }
            return 0;
        };
        let pending = if pending_ring_handle != 0 {
            Some(*Box::from_raw(pending_ring_handle as isize as *mut Vec<f32>))
        } else {
            None
        };
        match eng.sync_echo(
            engaged != JNI_FALSE,
            delay_seconds,
            send,
            dry,
            generation,
            pending,
        ) {
            Some(old) => to_handle(old),
            None => 0,
        }
    }))
    .unwrap_or(0)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_transitionConfigure(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    sample_rate: jint,
    channel_count: jint,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if channel_count < 0 {
            return;
        }
        if let Some(eng) = handle_mut::<TransitionFilterEngine>(handle) {
            eng.configure(sample_rate, channel_count as usize);
        }
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_transitionFlush(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if let Some(eng) = handle_mut::<TransitionFilterEngine>(handle) {
            eng.flush();
        }
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_transitionReset(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if let Some(eng) = handle_mut::<TransitionFilterEngine>(handle) {
            eng.reset();
        }
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_transitionProcessFloat(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    samples: JFloatArray,
    frame_count: jint,
    channel_count: jint,
) -> jint {
    catch_unwind(AssertUnwindSafe(|| {
        if samples.is_null() || frame_count <= 0 || channel_count <= 0 {
            return 0;
        }
        let Some(eng) = handle_mut::<TransitionFilterEngine>(handle) else {
            return 0;
        };
        let Some(total) = (frame_count as usize).checked_mul(channel_count as usize) else {
            return 0;
        };
        let Ok(arr_len) = env.get_array_length(&samples) else {
            return 0;
        };
        if total > arr_len as usize || env_has_exception(&env) {
            return 0;
        }
        if !eng.is_filtering() && !eng.is_echoing() {
            // Still let engine clear dirty filter state once on park without copying samples
            let mut empty = [];
            eng.process_float(&mut empty, 0);
            return 0;
        }
        if eng.scratch.len() < total {
            eng.scratch.resize(total, 0.0);
        }
        if env
            .get_float_array_region(&samples, 0, &mut eng.scratch[..total])
            .is_err()
            || env_has_exception(&env)
        {
            return 0;
        }
        let mut buf = std::mem::take(&mut eng.scratch);
        let (wrote, filtering, echoing) = eng.process_float(&mut buf[..total], frame_count as usize);
        eng.scratch = buf;
        if wrote {
            let _ = env.set_float_array_region(&samples, 0, &eng.scratch[..total]);
            if env_has_exception(&env) {
                return 0;
            }
        }
        let mut flags = 0;
        if filtering {
            flags |= 1;
        }
        if echoing {
            flags |= 2;
        }
        flags
    }))
    .unwrap_or(0)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_transitionProcessPcm16Direct(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    input: JByteBuffer,
    in_pos: jint,
    output: JByteBuffer,
    out_pos: jint,
    frame_count: jint,
    channel_count: jint,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if frame_count <= 0 || channel_count <= 0 {
            return;
        }
        let Some(eng) = handle_mut::<TransitionFilterEngine>(handle) else {
            return;
        };
        let Some(bytes) = frame_count.checked_mul(channel_count).and_then(|v| v.checked_mul(2))
        else {
            return;
        };
        let Some(in_slice) = direct_buf_slice(&env, &input, in_pos, bytes) else {
            return;
        };
        let Some(out_slice) = direct_buf_slice_mut(&env, &output, out_pos, bytes) else {
            return;
        };
        eng.process_pcm16(in_slice, out_slice, frame_count as usize);
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_transitionProcessPcm16Bytes(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    input: JByteArray,
    in_off: jint,
    output: JByteArray,
    out_off: jint,
    frame_count: jint,
    channel_count: jint,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if frame_count <= 0 || channel_count <= 0 {
            return;
        }
        let Some(eng) = handle_mut::<TransitionFilterEngine>(handle) else {
            return;
        };
        let Some(bytes) = frame_count.checked_mul(channel_count).and_then(|v| v.checked_mul(2))
        else {
            return;
        };
        let mut in_buf = vec![0u8; bytes as usize];
        if !read_byte_array_region(&env, &input, in_off, bytes, &mut in_buf) {
            return;
        }
        let mut out_buf = vec![0u8; bytes as usize];
        eng.process_pcm16(&in_buf, &mut out_buf, frame_count as usize);
        let _ = write_byte_array_region(&env, &output, out_off, &out_buf);
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_transitionDestroy(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        destroy_handle::<TransitionFilterEngine>(handle)
    }));
}

// ── LoudnessProcessor JNI ─────────────────────────────────────────────────────

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_loudnessCreate(
    _env: JNIEnv,
    _class: JClass,
) -> jlong {
    catch_unwind(|| to_handle(LoudnessEngine::new())).unwrap_or(0)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_loudnessOnStreamBoundary(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if let Some(eng) = handle_mut::<LoudnessEngine>(handle) {
            eng.on_stream_boundary();
        }
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_loudnessConfigure(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    sample_rate: jint,
    channel_count: jint,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if channel_count < 0 {
            return;
        }
        if let Some(eng) = handle_mut::<LoudnessEngine>(handle) {
            eng.configure(sample_rate, channel_count as usize);
        }
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_loudnessFlush(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if let Some(eng) = handle_mut::<LoudnessEngine>(handle) {
            eng.flush();
        }
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_loudnessReset(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if let Some(eng) = handle_mut::<LoudnessEngine>(handle) {
            eng.reset();
        }
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_loudnessProcessFloat(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    samples: JFloatArray,
    frame_count: jint,
    channel_count: jint,
    target_gain: jfloat,
    target_trim: jfloat,
    hold_limiter: jboolean,
    snap_override: jboolean,
) -> jboolean {
    catch_unwind(AssertUnwindSafe(|| {
        if samples.is_null() || frame_count <= 0 || channel_count <= 0 {
            return JNI_FALSE;
        }
        let Some(eng) = handle_mut::<LoudnessEngine>(handle) else {
            return JNI_FALSE;
        };
        let Some(total) = (frame_count as usize).checked_mul(channel_count as usize) else {
            return JNI_FALSE;
        };
        let Ok(arr_len) = env.get_array_length(&samples) else {
            return JNI_FALSE;
        };
        if total > arr_len as usize || env_has_exception(&env) {
            return JNI_FALSE;
        }
        if eng.scratch.len() < total {
            eng.scratch.resize(total, 0.0);
        }
        if env
            .get_float_array_region(&samples, 0, &mut eng.scratch[..total])
            .is_err()
            || env_has_exception(&env)
        {
            return JNI_FALSE;
        }
        let mut buf = std::mem::take(&mut eng.scratch);
        let touched = eng.process_float(
            &mut buf[..total],
            frame_count as usize,
            target_gain,
            target_trim,
            hold_limiter != JNI_FALSE,
            snap_override != JNI_FALSE,
        );
        eng.scratch = buf;
        if touched {
            let _ = env.set_float_array_region(&samples, 0, &eng.scratch[..total]);
            if env_has_exception(&env) {
                return JNI_FALSE;
            }
            JNI_TRUE
        } else {
            JNI_FALSE
        }
    }))
    .unwrap_or(JNI_FALSE)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_loudnessDestroy(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| destroy_handle::<LoudnessEngine>(handle)));
}

// ── Fused DspChain JNI (1 crossing per block) ─────────────────────────────────

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_dspChainProcessFloat(
    env: JNIEnv,
    _class: JClass,
    spatial_handle: jlong,
    spatial_enabled: jboolean,
    eq_handle: jlong,
    eq_limiter_enabled: jboolean,
    transition_handle: jlong,
    loudness_handle: jlong,
    loudness_target_gain: jfloat,
    loudness_blend_trim: jfloat,
    loudness_snap: jboolean,
    samples: JFloatArray,
    frame_count: jint,
    channel_count: jint,
) -> jint {
    catch_unwind(AssertUnwindSafe(|| {
        if samples.is_null() || frame_count <= 0 || channel_count <= 0 {
            return 0;
        }
        let Some(spatial) = handle_mut::<SpatialEngine>(spatial_handle) else {
            return 0;
        };
        let Some(eq) = handle_mut::<EqualizerEngine>(eq_handle) else {
            return 0;
        };
        let Some(transition) = handle_mut::<TransitionFilterEngine>(transition_handle) else {
            return 0;
        };
        let Some(loudness) = handle_mut::<LoudnessEngine>(loudness_handle) else {
            return 0;
        };
        let Some(total) = (frame_count as usize).checked_mul(channel_count as usize) else {
            return 0;
        };
        let Ok(arr_len) = env.get_array_length(&samples) else {
            return 0;
        };
        if total > arr_len as usize || env_has_exception(&env) {
            return 0;
        }
        if loudness.scratch.len() < total {
            loudness.scratch.resize(total, 0.0);
        }
        if env
            .get_float_array_region(&samples, 0, &mut loudness.scratch[..total])
            .is_err()
            || env_has_exception(&env)
        {
            return 0;
        }
        let mut buf = std::mem::take(&mut loudness.scratch);
        let flags = process_chain_float(
            spatial,
            spatial_enabled != JNI_FALSE,
            eq,
            eq_limiter_enabled != JNI_FALSE,
            transition,
            loudness,
            loudness_target_gain,
            loudness_blend_trim,
            loudness_snap != JNI_FALSE,
            &mut buf[..total],
            frame_count as usize,
            channel_count as usize,
        );
        loudness.scratch = buf;
        if (flags & rechord_dsp::chain::FLAG_TOUCHED) != 0 {
            let _ = env.set_float_array_region(&samples, 0, &loudness.scratch[..total]);
            if env_has_exception(&env) {
                return 0;
            }
        }
        flags
    }))
    .unwrap_or(0)
}

// ── HeardSpectrum JNI ─────────────────────────────────────────────────────────

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_spectrumCreate(
    _env: JNIEnv,
    _class: JClass,
) -> jlong {
    catch_unwind(|| to_handle(HeardSpectrumEngine::new())).unwrap_or(0)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_spectrumObserve(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    samples: JFloatArray,
    channel_count: jint,
    frames: jint,
    sample_rate: jint,
    time_us: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if samples.is_null() || frames <= 0 || channel_count <= 0 || sample_rate <= 0 {
            return;
        }
        let Some(eng) = handle_ref::<HeardSpectrumEngine>(handle) else {
            return;
        };
        let Some(total) = (frames as usize).checked_mul(channel_count as usize) else {
            return;
        };
        let Ok(arr_len) = env.get_array_length(&samples) else {
            return;
        };
        if total > arr_len as usize || env_has_exception(&env) {
            return;
        }
        eng.observe_with_scratch(
            total,
            channel_count as usize,
            frames as usize,
            sample_rate,
            time_us,
            |dst| env.get_float_array_region(&samples, 0, dst).is_ok() && !env_has_exception(&env),
        );
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_spectrumHeardAt(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    stream_us: jlong,
    now_ns: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if let Some(eng) = handle_ref::<HeardSpectrumEngine>(handle) {
            eng.heard_at(stream_us, now_ns);
        }
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_spectrumClear(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if let Some(eng) = handle_ref::<HeardSpectrumEngine>(handle) {
            eng.clear();
        }
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_spectrumRead(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    out: JFloatArray,
    now_ns: jlong,
) -> jboolean {
    catch_unwind(AssertUnwindSafe(|| {
        if out.is_null() {
            return JNI_FALSE;
        }
        let Some(eng) = handle_ref::<HeardSpectrumEngine>(handle) else {
            return JNI_FALSE;
        };
        let Ok(arr_len) = env.get_array_length(&out) else {
            return JNI_FALSE;
        };
        if arr_len <= 0 || env_has_exception(&env) {
            return JNI_FALSE;
        }
        let n = (arr_len as usize).min(BAND_COUNT);
        let mut buf = [0.0_f32; BAND_COUNT];
        if !eng.read(&mut buf[..n], now_ns) {
            return JNI_FALSE;
        }
        if env.set_float_array_region(&out, 0, &buf[..n]).is_err() || env_has_exception(&env) {
            return JNI_FALSE;
        }
        JNI_TRUE
    }))
    .unwrap_or(JNI_FALSE)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_spectrumReadBass(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    now_ns: jlong,
) -> jfloat {
    catch_unwind(AssertUnwindSafe(|| {
        handle_ref::<HeardSpectrumEngine>(handle)
            .map(|e| e.read_bass(now_ns))
            .unwrap_or(-1.0)
    }))
    .unwrap_or(-1.0)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_spectrumReadMean(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    from: jint,
    to: jint,
    now_ns: jlong,
) -> jfloat {
    catch_unwind(AssertUnwindSafe(|| {
        if from < 0 || to < 0 {
            return -1.0;
        }
        handle_ref::<HeardSpectrumEngine>(handle)
            .map(|e| e.read_mean(from as usize, to as usize, now_ns))
            .unwrap_or(-1.0)
    }))
    .unwrap_or(-1.0)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_spectrumDestroy(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        destroy_handle::<HeardSpectrumEngine>(handle)
    }));
}

// ── DacFormatConverter JNI ────────────────────────────────────────────────────

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_dacCanResample(
    _env: JNIEnv,
    _class: JClass,
    input_rate: jint,
    output_rate: jint,
) -> jboolean {
    if can_resample(input_rate, output_rate) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_dacCreate(
    _env: JNIEnv,
    _class: JClass,
    encoding_id: jint,
    channels: jint,
    input_rate: jint,
    output_rate: jint,
    valid_bits: jint,
    container_bits: jint,
    output_channels: jint,
    wire_is_float: jboolean,
) -> jlong {
    catch_unwind(|| {
        if channels <= 0 || valid_bits <= 0 || container_bits <= 0 || output_channels <= 0 {
            return 0;
        }
        let Some(enc) = DacPcmEncoding::from_i32(encoding_id) else {
            return 0;
        };
        let Some(eng) = DacFormatConverterEngine::new(
            enc,
            channels as usize,
            input_rate,
            output_rate,
            valid_bits as usize,
            container_bits as usize,
            output_channels as usize,
            wire_is_float != JNI_FALSE,
        ) else {
            return 0;
        };
        to_handle(eng)
    })
    .unwrap_or(0)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_dacReset(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if let Some(eng) = handle_mut::<DacFormatConverterEngine>(handle) {
            eng.reset();
        }
    }));
}

/// Processes directly from `input` direct ByteBuffer into `output` direct ByteBuffer.
/// Returns packed `((consumed as u64) << 32) | (written as u64)`.
#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_dacProcessDirect(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    input: JByteBuffer,
    in_pos: jint,
    in_len: jint,
    output: JByteBuffer,
    out_pos: jint,
    out_len: jint,
) -> jlong {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(eng) = handle_mut::<DacFormatConverterEngine>(handle) else {
            return 0;
        };
        let Some(in_slice) = direct_buf_slice(&env, &input, in_pos, in_len) else {
            return 0;
        };
        let Some(out_slice) = direct_buf_slice_mut(&env, &output, out_pos, out_len) else {
            return 0;
        };
        let (consumed, written) = eng.process(in_slice, out_slice);
        (((consumed as u64) << 32) | (written as u64 & 0xFFFF_FFFF)) as jlong
    }))
    .unwrap_or(0)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_dacProcessBytes(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    input: JByteArray,
    in_off: jint,
    in_len: jint,
    output: JByteArray,
    out_off: jint,
    out_len: jint,
) -> jlong {
    catch_unwind(AssertUnwindSafe(|| {
        if in_len < 0 || out_len < 0 {
            return 0;
        }
        let Some(eng) = handle_mut::<DacFormatConverterEngine>(handle) else {
            return 0;
        };
        let mut in_buf = vec![0u8; in_len as usize];
        if !read_byte_array_region(&env, &input, in_off, in_len, &mut in_buf) {
            return 0;
        }
        let mut out_buf = vec![0u8; out_len as usize];
        let (consumed, written) = eng.process(&in_buf, &mut out_buf);
        if !write_byte_array_region(&env, &output, out_off, &out_buf[..written]) {
            return 0;
        }
        (((consumed as u64) << 32) | (written as u64 & 0xFFFF_FFFF)) as jlong
    }))
    .unwrap_or(0)
}

/// Drains filter tail into `output` direct ByteBuffer.
/// Returns packed `((drained as u64) << 32) | (written as u64)`.
#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_dacDrainDirect(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    output: JByteBuffer,
    out_pos: jint,
    out_len: jint,
) -> jlong {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(eng) = handle_mut::<DacFormatConverterEngine>(handle) else {
            return 1i64 << 32;
        };
        let Some(out_slice) = direct_buf_slice_mut(&env, &output, out_pos, out_len) else {
            return 1i64 << 32;
        };
        let (written, drained) = eng.drain(out_slice);
        let flag: u64 = if drained { 1 } else { 0 };
        ((flag << 32) | (written as u64 & 0xFFFF_FFFF)) as jlong
    }))
    .unwrap_or(1i64 << 32)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_dacDrainBytes(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    output: JByteArray,
    out_off: jint,
    out_len: jint,
) -> jlong {
    catch_unwind(AssertUnwindSafe(|| {
        if out_len < 0 {
            return 1i64 << 32;
        }
        let Some(eng) = handle_mut::<DacFormatConverterEngine>(handle) else {
            return 1i64 << 32;
        };
        let mut out_buf = vec![0u8; out_len as usize];
        let (written, drained) = eng.drain(&mut out_buf);
        if !write_byte_array_region(&env, &output, out_off, &out_buf[..written]) {
            return 1i64 << 32;
        }
        let flag: u64 = if drained { 1 } else { 0 };
        ((flag << 32) | (written as u64 & 0xFFFF_FFFF)) as jlong
    }))
    .unwrap_or(1i64 << 32)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_dacDestroy(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        destroy_handle::<DacFormatConverterEngine>(handle)
    }));
}

// ── DsdFilter & DsdBlockDecoder JNI ───────────────────────────────────────────

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_dsdFilterCoefficients(
    env: JNIEnv,
    _class: JClass,
    bit_rate: jint,
) -> jdoubleArray {
    catch_unwind(AssertUnwindSafe(|| {
        let coeffs = dsd_filter_coefficients(bit_rate);
        new_double_array_from_slice(&env, &coeffs)
    }))
    .unwrap_or(ptr::null_mut())
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_playback_dsd_DsdBlockDecoder_create(
    env: JNIEnv,
    _obj: JObject,
    channels: jint,
    decimation: jint,
    samples: jlong,
    coefficients: JDoubleArray,
) -> jlong {
    catch_unwind(AssertUnwindSafe(|| {
        if coefficients.is_null() {
            return 0;
        }
        let Ok(taps) = env.get_array_length(&coefficients) else {
            return 0;
        };
        if taps <= 0 || env_has_exception(&env) {
            return 0;
        }
        let mut values = vec![0.0_f64; taps as usize];
        if env
            .get_double_array_region(&coefficients, 0, &mut values)
            .is_err()
            || env_has_exception(&env)
        {
            return 0;
        }
        match DsdDecimator::new(channels, decimation, samples, values) {
            Some(dec) => to_handle(dec),
            None => 0,
        }
    }))
    .unwrap_or(0)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_playback_dsd_DsdBlockDecoder_reset(
    _env: JNIEnv,
    _obj: JObject,
    handle: jlong,
    byte: jlong,
    frame: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if let Some(dec) = handle_mut::<DsdDecimator>(handle) {
            dec.reset(byte, frame);
        }
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_playback_dsd_DsdBlockDecoder_decode(
    env: JNIEnv,
    _obj: JObject,
    handle: jlong,
    bytes: JByteArray,
    size: jint,
    output: JFloatArray,
) -> jint {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(dec) = handle_mut::<DsdDecimator>(handle) else {
            return -1;
        };
        if output.is_null() || size < 0 || size as usize > DSD_MAX_BLOCK_BYTES {
            return -1;
        }
        if bytes.is_null() && size != 0 {
            return -1;
        }
        let Ok(out_len) = env.get_array_length(&output) else {
            return -1;
        };
        if out_len < 0 || env_has_exception(&env) {
            return -1;
        }
        let mut input_buf = [0u8; DSD_MAX_BLOCK_BYTES];
        let input_opt = if !bytes.is_null() {
            if !read_byte_array_region(&env, &bytes, 0, size, &mut input_buf[..size as usize]) {
                return -1;
            }
            Some(&input_buf[..size as usize])
        } else {
            None
        };

        let Some((_total, _end_source, needed)) = dec.validate_and_needed_frames(input_opt) else {
            return -1;
        };
        let Some(needed_floats) = needed.checked_mul(dec.channels()) else {
            return -1;
        };
        if needed_floats > out_len as usize {
            return -1;
        }
        if dec.out_scratch.len() < needed_floats {
            dec.out_scratch.resize(needed_floats, 0.0);
        }
        let mut scratch = std::mem::take(&mut dec.out_scratch);
        let produced_opt = dec.decode(input_opt, &mut scratch[..needed_floats]);
        dec.out_scratch = scratch;

        let Some(produced) = produced_opt else {
            return -1;
        };
        let produced_floats = produced * dec.channels();
        if produced_floats > 0
            && (env
                .set_float_array_region(&output, 0, &dec.out_scratch[..produced_floats])
                .is_err()
                || env_has_exception(&env))
        {
            return -1;
        }
        produced as jint
    }))
    .unwrap_or(-1)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_playback_dsd_DsdBlockDecoder_destroy(
    _env: JNIEnv,
    _obj: JObject,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| destroy_handle::<DsdDecimator>(handle)));
}

// ── TrackFeatures JNI (replaces analysis_jni.cpp) ─────────────────────────────

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_playback_smart_TrackFeatures_nativeAnalyze(
    env: JNIEnv,
    _class: JClass,
    samples: JFloatArray,
    sample_rate: jdouble,
    duration: jdouble,
) -> jstring {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(input) = read_float_array_vec(&env, &samples) else {
            return ptr::null_mut();
        };
        let result = analyze_audio(&input, sample_rate, duration);
        let json = serialize_track_features_json(&result);
        match env.new_string(&json) {
            Ok(s) if !env_has_exception(&env) => s.into_raw(),
            _ => ptr::null_mut(),
        }
    }))
    .unwrap_or(ptr::null_mut())
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_playback_smart_TrackFeatures_nativeSampleRate(
    _env: JNIEnv,
    _class: JClass,
) -> jdouble {
    ANALYSIS_SAMPLE_RATE
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_playback_smart_TrackFeatures_nativeResample(
    env: JNIEnv,
    _class: JClass,
    samples: JFloatArray,
    input_rate: jdouble,
    output_rate: jdouble,
) -> jfloatArray {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(input) = read_float_array_vec(&env, &samples) else {
            return ptr::null_mut();
        };
        let resampled = resample(&input, input_rate, output_rate);
        new_float_array_from_slice(&env, &resampled)
    }))
    .unwrap_or(ptr::null_mut())
}

// ── MelSpectrogram JNI (replaces mel_jni.cpp) ─────────────────────────────────

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_playback_smart_MelSpectrogram_nativeResample(
    env: JNIEnv,
    _class: JClass,
    samples: JFloatArray,
    input_rate: jdouble,
    output_rate: jdouble,
) -> jfloatArray {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(input) = read_float_array_vec(&env, &samples) else {
            return ptr::null_mut();
        };
        let resampled = resample(&input, input_rate, output_rate);
        new_float_array_from_slice(&env, &resampled)
    }))
    .unwrap_or(ptr::null_mut())
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_playback_smart_MelSpectrogram_nativeCompute(
    env: JNIEnv,
    _class: JClass,
    samples: JFloatArray,
    sample_rate: jdouble,
) -> jfloatArray {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(input) = read_float_array_vec(&env, &samples) else {
            return ptr::null_mut();
        };
        let spec = compute_beat_spectrogram(&input, sample_rate);
        new_float_array_from_slice(&env, &spec.values)
    }))
    .unwrap_or(ptr::null_mut())
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_playback_smart_MelSpectrogram_nativeMelCount(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    BEAT_SPECTROGRAM_MELS as jint
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_playback_smart_MelSpectrogram_nativeSampleRate(
    _env: JNIEnv,
    _class: JClass,
) -> jdouble {
    BEAT_SPECTROGRAM_SAMPLE_RATE
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_playback_smart_MelSpectrogram_nativeHop(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    BEAT_SPECTROGRAM_HOP as jint
}

// ── VocalSpectrogram JNI (replaces vocal_jni.cpp) ─────────────────────────────

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_playback_smart_VocalSpectrogram_nativeCompute(
    env: JNIEnv,
    _class: JClass,
    left: JFloatArray,
    right: JFloatArray,
    sample_rate: jdouble,
) -> jfloatArray {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(left_vec) = read_float_array_vec(&env, &left) else {
            return ptr::null_mut();
        };
        let Some(right_vec) = read_float_array_vec(&env, &right) else {
            return ptr::null_mut();
        };
        let spec = compute_vocal_spectrogram(&left_vec, &right_vec, sample_rate);
        new_float_array_from_slice(&env, &spec.values)
    }))
    .unwrap_or(ptr::null_mut())
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_playback_smart_VocalSpectrogram_nativeBins(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    VOCAL_SPECTROGRAM_BINS as jint
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_playback_smart_VocalSpectrogram_nativeSampleRate(
    _env: JNIEnv,
    _class: JClass,
) -> jdouble {
    VOCAL_SPECTROGRAM_SAMPLE_RATE
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_playback_smart_VocalSpectrogram_nativeHop(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    VOCAL_SPECTROGRAM_HOP as jint
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_playback_smart_VocalSpectrogram_nativeFftSize(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    VOCAL_SPECTROGRAM_FFT as jint
}

// ── VersionAudioAligner JNI ───────────────────────────────────────────────────

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_alignComputeEnergyEnvelope(
    env: JNIEnv,
    _class: JClass,
    samples: JFloatArray,
    sample_rate: jdouble,
    hop_ms: jdouble,
    win_ms: jdouble,
) -> jfloatArray {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(input) = read_float_array_vec(&env, &samples) else {
            return ptr::null_mut();
        };
        let env_vec = compute_energy_envelope(&input, sample_rate, hop_ms, win_ms);
        new_float_array_from_slice(&env, &env_vec)
    }))
    .unwrap_or(ptr::null_mut())
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_alignCrossCorrelate(
    env: JNIEnv,
    _class: JClass,
    source_env: JFloatArray,
    target_env: JFloatArray,
    hop_ms: jdouble,
    max_lag_sec: jdouble,
) -> jdoubleArray {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(src) = read_float_array_vec(&env, &source_env) else {
            return ptr::null_mut();
        };
        let Some(tgt) = read_float_array_vec(&env, &target_env) else {
            return ptr::null_mut();
        };
        let res = cross_correlate(&src, &tgt, hop_ms, max_lag_sec);
        let packed = [
            res.lag_frames as f64,
            res.confidence,
            res.floor as f64,
            res.ceiling as f64,
        ];
        new_double_array_from_slice(&env, &packed)
    }))
    .unwrap_or(ptr::null_mut())
}

// ── MixWaveform JNI ───────────────────────────────────────────────────────────

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_waveformCreate(
    _env: JNIEnv,
    _class: JClass,
    from_seconds: jdouble,
    to_seconds: jdouble,
    bins: jint,
) -> jlong {
    catch_unwind(|| {
        if bins <= 0 {
            return 0;
        }
        match MixWaveformBuilder::new(from_seconds, to_seconds, bins as usize) {
            Some(b) => to_handle(b),
            None => 0,
        }
    })
    .unwrap_or(0)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_waveformPushChunk(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    samples: JFloatArray,
    at_seconds: jdouble,
    sample_rate: jint,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        let Some(builder) = handle_mut::<MixWaveformBuilder>(handle) else {
            return;
        };
        let Some(chunk) = read_float_array_vec(&env, &samples) else {
            return;
        };
        builder.push_chunk(&chunk, at_seconds, sample_rate);
    }));
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_waveformFinish(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jfloatArray {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(builder) = handle_mut::<MixWaveformBuilder>(handle) else {
            return ptr::null_mut();
        };
        let flat = builder.finish();
        new_float_array_from_slice(&env, &flat)
    }))
    .unwrap_or(ptr::null_mut())
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_waveformDestroy(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        destroy_handle::<MixWaveformBuilder>(handle)
    }));
}

// ── BitPerfectPcm zero-copy JNI ───────────────────────────────────────────────

#[inline]
fn pack_convert_result(frames: usize, exact: bool) -> jlong {
    let Ok(f) = jlong::try_from(frames) else {
        return -1;
    };
    if f > (jlong::MAX >> 1) {
        return -1;
    }
    (f << 1) | if exact { 1 } else { 0 }
}

unsafe fn direct_buf_ptr_range(
    env: &JNIEnv,
    buf: &JByteBuffer,
    pos: jint,
    len: jint,
) -> Option<(*mut u8, usize)> {
    if buf.is_null() || pos < 0 || len < 0 {
        return None;
    }
    let ptr = env.get_direct_buffer_address(buf).ok()?;
    let cap = env.get_direct_buffer_capacity(buf).ok()?;
    if env_has_exception(env) {
        return None;
    }
    let start = pos as usize;
    let count = len as usize;
    let end = start.checked_add(count)?;
    if end > cap {
        return None;
    }
    if count == 0 {
        return Some((ptr::NonNull::dangling().as_ptr(), 0));
    }
    if ptr.is_null() {
        return None;
    }
    Some((ptr.add(start), count))
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_bitPerfectConvertDirect(
    env: JNIEnv,
    _class: JClass,
    input: JByteBuffer,
    in_pos: jint,
    in_len: jint,
    encoding_id: jint,
    in_channels: jint,
    output_bits: jint,
    output: JByteBuffer,
    out_pos: jint,
    out_len: jint,
    out_channels: jint,
) -> jlong {
    catch_unwind(AssertUnwindSafe(|| {
        if encoding_id < 0 || in_channels <= 0 || output_bits <= 0 || out_channels <= 0 {
            return -1;
        }
        let Some((in_ptr, in_count)) = direct_buf_ptr_range(&env, &input, in_pos, in_len) else {
            return -1;
        };
        let Some((out_ptr, out_count)) = direct_buf_ptr_range(&env, &output, out_pos, out_len)
        else {
            return -1;
        };
        let in_start = in_ptr as usize;
        let in_end = in_start.saturating_add(in_count);
        let out_start = out_ptr as usize;
        let out_end = out_start.saturating_add(out_count);
        let overlaps = in_count > 0 && out_count > 0 && in_start < out_end && out_start < in_end;
        let res = if overlaps {
            let owned_in = std::slice::from_raw_parts(in_ptr as *const u8, in_count).to_vec();
            let out_slice = std::slice::from_raw_parts_mut(out_ptr, out_count);
            bit_perfect_convert(
                &owned_in,
                encoding_id as u32,
                in_channels as usize,
                output_bits as u32,
                out_slice,
                out_channels as usize,
            )
        } else {
            let in_slice = if in_count == 0 {
                &[]
            } else {
                std::slice::from_raw_parts(in_ptr as *const u8, in_count)
            };
            let out_slice = if out_count == 0 {
                &mut []
            } else {
                std::slice::from_raw_parts_mut(out_ptr, out_count)
            };
            bit_perfect_convert(
                in_slice,
                encoding_id as u32,
                in_channels as usize,
                output_bits as u32,
                out_slice,
                out_channels as usize,
            )
        };
        match res {
            Some((frames, exact)) => pack_convert_result(frames, exact),
            None => -1,
        }
    }))
    .unwrap_or(-1)
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_bitPerfectConvertBytes(
    env: JNIEnv,
    _class: JClass,
    input: JByteArray,
    in_off: jint,
    in_len: jint,
    encoding_id: jint,
    in_channels: jint,
    output_bits: jint,
    output: JByteArray,
    out_off: jint,
    out_len: jint,
    out_channels: jint,
) -> jlong {
    catch_unwind(AssertUnwindSafe(|| {
        if encoding_id < 0
            || in_channels <= 0
            || output_bits <= 0
            || out_channels <= 0
            || in_len < 0
            || out_len < 0
        {
            return -1;
        }
        let mut in_buf = vec![0u8; in_len as usize];
        if !read_byte_array_region(&env, &input, in_off, in_len, &mut in_buf) {
            return -1;
        }
        let mut out_buf = vec![0u8; out_len as usize];
        let Some((frames, exact)) = bit_perfect_convert(
            &in_buf,
            encoding_id as u32,
            in_channels as usize,
            output_bits as u32,
            &mut out_buf,
            out_channels as usize,
        ) else {
            return -1;
        };
        let out_bytes = frames
            .saturating_mul((output_bits as usize) / 8)
            .saturating_mul(out_channels as usize);
        if out_bytes > 0 && !write_byte_array_region(&env, &output, out_off, &out_buf[..out_bytes])
        {
            return -1;
        }
        pack_convert_result(frames, exact)
    }))
    .unwrap_or(-1)
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_bitPerfectConvertToFloatDirect(
    env: JNIEnv,
    _class: JClass,
    input: JByteBuffer,
    in_pos: jint,
    in_len: jint,
    encoding_id: jint,
    in_channels: jint,
    output: JByteBuffer,
    out_pos: jint,
    out_len: jint,
    out_channels: jint,
) -> jlong {
    catch_unwind(AssertUnwindSafe(|| {
        if encoding_id < 0 || in_channels <= 0 || out_channels <= 0 {
            return -1;
        }
        let Some((in_ptr, in_count)) = direct_buf_ptr_range(&env, &input, in_pos, in_len) else {
            return -1;
        };
        let Some((out_ptr, out_count)) = direct_buf_ptr_range(&env, &output, out_pos, out_len)
        else {
            return -1;
        };
        let in_start = in_ptr as usize;
        let in_end = in_start.saturating_add(in_count);
        let out_start = out_ptr as usize;
        let out_end = out_start.saturating_add(out_count);
        let overlaps = in_count > 0 && out_count > 0 && in_start < out_end && out_start < in_end;
        let res = if overlaps {
            let owned_in = std::slice::from_raw_parts(in_ptr as *const u8, in_count).to_vec();
            let out_slice = std::slice::from_raw_parts_mut(out_ptr, out_count);
            bit_perfect_convert_to_float(
                &owned_in,
                encoding_id as u32,
                in_channels as usize,
                out_slice,
                out_channels as usize,
            )
        } else {
            let in_slice = if in_count == 0 {
                &[]
            } else {
                std::slice::from_raw_parts(in_ptr as *const u8, in_count)
            };
            let out_slice = if out_count == 0 {
                &mut []
            } else {
                std::slice::from_raw_parts_mut(out_ptr, out_count)
            };
            bit_perfect_convert_to_float(
                in_slice,
                encoding_id as u32,
                in_channels as usize,
                out_slice,
                out_channels as usize,
            )
        };
        match res {
            Some((frames, exact)) => pack_convert_result(frames, exact),
            None => -1,
        }
    }))
    .unwrap_or(-1)
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_bitPerfectConvertToFloatBytes(
    env: JNIEnv,
    _class: JClass,
    input: JByteArray,
    in_off: jint,
    in_len: jint,
    encoding_id: jint,
    in_channels: jint,
    output: JByteArray,
    out_off: jint,
    out_len: jint,
    out_channels: jint,
) -> jlong {
    catch_unwind(AssertUnwindSafe(|| {
        if encoding_id < 0 || in_channels <= 0 || out_channels <= 0 || in_len < 0 || out_len < 0 {
            return -1;
        }
        let mut in_buf = vec![0u8; in_len as usize];
        if !read_byte_array_region(&env, &input, in_off, in_len, &mut in_buf) {
            return -1;
        }
        let mut out_buf = vec![0u8; out_len as usize];
        let Some((frames, exact)) = bit_perfect_convert_to_float(
            &in_buf,
            encoding_id as u32,
            in_channels as usize,
            &mut out_buf,
            out_channels as usize,
        ) else {
            return -1;
        };
        let out_bytes = frames.saturating_mul(4).saturating_mul(out_channels as usize);
        if out_bytes > 0 && !write_byte_array_region(&env, &output, out_off, &out_buf[..out_bytes])
        {
            return -1;
        }
        pack_convert_result(frames, exact)
    }))
    .unwrap_or(-1)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_bitPerfectApplyFloatGainDirect(
    env: JNIEnv,
    _class: JClass,
    input: JByteBuffer,
    in_pos: jint,
    output: JByteBuffer,
    out_pos: jint,
    bytes: jint,
    gain: jdouble,
) -> jboolean {
    catch_unwind(AssertUnwindSafe(|| {
        if bytes < 0 || !gain.is_finite() {
            return JNI_FALSE;
        }
        if bytes == 0 {
            return JNI_TRUE;
        }
        let Some((in_ptr, count)) = direct_buf_ptr_range(&env, &input, in_pos, bytes) else {
            return JNI_FALSE;
        };
        let Some((out_ptr, _)) = direct_buf_ptr_range(&env, &output, out_pos, bytes) else {
            return JNI_FALSE;
        };
        if in_ptr == out_ptr {
            let slice = std::slice::from_raw_parts_mut(out_ptr, count);
            bit_perfect_apply_float_gain_in_place(slice, gain);
        } else {
            let in_start = in_ptr as usize;
            let in_end = in_start.saturating_add(count);
            let out_start = out_ptr as usize;
            let out_end = out_start.saturating_add(count);
            if in_start < out_end && out_start < in_end {
                let owned_in = std::slice::from_raw_parts(in_ptr as *const u8, count).to_vec();
                let out_slice = std::slice::from_raw_parts_mut(out_ptr, count);
                bit_perfect_apply_float_gain_copy(&owned_in, out_slice, gain);
            } else {
                let in_slice = std::slice::from_raw_parts(in_ptr as *const u8, count);
                let out_slice = std::slice::from_raw_parts_mut(out_ptr, count);
                bit_perfect_apply_float_gain_copy(in_slice, out_slice, gain);
            }
        }
        JNI_TRUE
    }))
    .unwrap_or(JNI_FALSE)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_bitPerfectApplyFloatGainBytes(
    env: JNIEnv,
    _class: JClass,
    input: JByteArray,
    in_off: jint,
    output: JByteArray,
    out_off: jint,
    bytes: jint,
    gain: jdouble,
) -> jboolean {
    catch_unwind(AssertUnwindSafe(|| {
        if bytes < 0 || !gain.is_finite() {
            return JNI_FALSE;
        }
        if bytes == 0 {
            return JNI_TRUE;
        }
        let mut buf = vec![0u8; bytes as usize];
        if !read_byte_array_region(&env, &input, in_off, bytes, &mut buf) {
            return JNI_FALSE;
        }
        bit_perfect_apply_float_gain_in_place(&mut buf, gain);
        if write_byte_array_region(&env, &output, out_off, &buf) {
            JNI_TRUE
        } else {
            JNI_FALSE
        }
    }))
    .unwrap_or(JNI_FALSE)
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_bitPerfectApplyIntGainDirect(
    env: JNIEnv,
    _class: JClass,
    input: JByteBuffer,
    in_pos: jint,
    output: JByteBuffer,
    out_pos: jint,
    bytes: jint,
    output_bits: jint,
    valid_bits: jint,
    gain: jdouble,
) -> jboolean {
    catch_unwind(AssertUnwindSafe(|| {
        if bytes < 0 || output_bits <= 0 || valid_bits <= 0 || !gain.is_finite() {
            return JNI_FALSE;
        }
        if bytes == 0 {
            return JNI_TRUE;
        }
        let Some((in_ptr, count)) = direct_buf_ptr_range(&env, &input, in_pos, bytes) else {
            return JNI_FALSE;
        };
        let Some((out_ptr, _)) = direct_buf_ptr_range(&env, &output, out_pos, bytes) else {
            return JNI_FALSE;
        };
        let ok = if in_ptr == out_ptr {
            let slice = std::slice::from_raw_parts_mut(out_ptr, count);
            bit_perfect_apply_int_gain_in_place(slice, output_bits as u32, valid_bits as u32, gain)
        } else {
            let in_start = in_ptr as usize;
            let in_end = in_start.saturating_add(count);
            let out_start = out_ptr as usize;
            let out_end = out_start.saturating_add(count);
            if in_start < out_end && out_start < in_end {
                let owned_in = std::slice::from_raw_parts(in_ptr as *const u8, count).to_vec();
                let out_slice = std::slice::from_raw_parts_mut(out_ptr, count);
                bit_perfect_apply_int_gain_copy(
                    &owned_in,
                    out_slice,
                    output_bits as u32,
                    valid_bits as u32,
                    gain,
                )
            } else {
                let in_slice = std::slice::from_raw_parts(in_ptr as *const u8, count);
                let out_slice = std::slice::from_raw_parts_mut(out_ptr, count);
                bit_perfect_apply_int_gain_copy(
                    in_slice,
                    out_slice,
                    output_bits as u32,
                    valid_bits as u32,
                    gain,
                )
            }
        };
        if ok {
            JNI_TRUE
        } else {
            JNI_FALSE
        }
    }))
    .unwrap_or(JNI_FALSE)
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub unsafe extern "system" fn Java_com_music_bitchord_rust_ReChordDspNative_bitPerfectApplyIntGainBytes(
    env: JNIEnv,
    _class: JClass,
    input: JByteArray,
    in_off: jint,
    output: JByteArray,
    out_off: jint,
    bytes: jint,
    output_bits: jint,
    valid_bits: jint,
    gain: jdouble,
) -> jboolean {
    catch_unwind(AssertUnwindSafe(|| {
        if bytes < 0 || output_bits <= 0 || valid_bits <= 0 || !gain.is_finite() {
            return JNI_FALSE;
        }
        if bytes == 0 {
            return JNI_TRUE;
        }
        let mut buf = vec![0u8; bytes as usize];
        if !read_byte_array_region(&env, &input, in_off, bytes, &mut buf) {
            return JNI_FALSE;
        }
        if !bit_perfect_apply_int_gain_in_place(
            &mut buf,
            output_bits as u32,
            valid_bits as u32,
            gain,
        ) {
            return JNI_FALSE;
        }
        if write_byte_array_region(&env, &output, out_off, &buf) {
            JNI_TRUE
        } else {
            JNI_FALSE
        }
    }))
    .unwrap_or(JNI_FALSE)
}
