//! Fused real-time Float32 DSP chain execution:
//! `Spatial -> Equalizer -> Transition(+Echo) -> Loudness(+PeakLimiter)`.
//!
//! Executes all active stages in a single native pass over an L1-hot interleaved
//! Float32 slice with zero allocations and bit-exact idle bypass.

use crate::eq::EqualizerEngine;
use crate::loudness::LoudnessEngine;
use crate::spatial::SpatialEngine;
use crate::transition::TransitionFilterEngine;

/// Bitmask returned by `process_chain_float`.
pub const FLAG_TOUCHED: i32 = 1 << 0;
pub const FLAG_EQ_SHAPING: i32 = 1 << 1;
pub const FLAG_TRANSITION_FILTERING: i32 = 1 << 2;
pub const FLAG_TRANSITION_ECHOING: i32 = 1 << 3;

#[allow(clippy::too_many_arguments)]
pub fn process_chain_float(
    spatial: &mut SpatialEngine,
    spatial_enabled: bool,
    eq: &mut EqualizerEngine,
    eq_limiter_enabled: bool,
    transition: &mut TransitionFilterEngine,
    loudness: &mut LoudnessEngine,
    loudness_target_gain: f32,
    loudness_blend_trim: f32,
    loudness_snap: bool,
    samples: &mut [f32],
    frame_count: usize,
    channel_count: usize,
) -> i32 {
    if frame_count == 0 || channel_count == 0 {
        return 0;
    }
    let Some(total) = frame_count.checked_mul(channel_count) else {
        return 0;
    };
    if total > samples.len() {
        return 0;
    }

    let mut touched = false;
    let spatial_active = spatial.process_float(spatial_enabled, samples, frame_count, channel_count);
    if spatial_active {
        touched = true;
    }
    let eq_shaping = eq.process_float(samples, frame_count);
    if eq_shaping {
        touched = true;
    }
    let (transition_wrote, filtering, echoing) = transition.process_float(samples, frame_count);
    if transition_wrote || filtering || echoing {
        touched = true;
    }

    let hold_limiter = (eq_shaping && eq_limiter_enabled)
        || (spatial_enabled && channel_count == 2)
        || filtering
        || echoing;
    if loudness.process_float(
        samples,
        frame_count,
        loudness_target_gain,
        loudness_blend_trim,
        hold_limiter,
        loudness_snap,
    ) {
        touched = true;
    }

    let mut flags = 0;
    if touched {
        flags |= FLAG_TOUCHED;
    }
    if eq_shaping {
        flags |= FLAG_EQ_SHAPING;
    }
    if filtering {
        flags |= FLAG_TRANSITION_FILTERING;
    }
    if echoing {
        flags |= FLAG_TRANSITION_ECHOING;
    }
    flags
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn idle_chain_is_bit_exact_bypass() {
        let mut spatial = SpatialEngine::new();
        let mut eq = EqualizerEngine::new();
        let mut transition = TransitionFilterEngine::new();
        let mut loudness = LoudnessEngine::new();
        spatial.configure(48_000, 2);
        eq.configure(48_000, 2);
        transition.configure(48_000, 2);
        loudness.configure(48_000, 2);

        let orig = vec![0.111_f32, -0.222, 0.333, -0.444];
        let mut buf = orig.clone();
        let flags = process_chain_float(
            &mut spatial,
            false,
            &mut eq,
            true,
            &mut transition,
            &mut loudness,
            1.0,
            1.0,
            false,
            &mut buf,
            2,
            2,
        );
        assert_eq!(flags & FLAG_TOUCHED, 0);
        assert_eq!(buf, orig);
    }
}
