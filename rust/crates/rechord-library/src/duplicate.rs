use std::collections::{HashMap, HashSet};

use serde::{Deserialize, Serialize};
use unicode_normalization::UnicodeNormalization;

const MAX_DURATION_DELTA_SEC: i32 = 2;
const UNKNOWN_ARTIST_MAX_SIZE_RATIO_DELTA: f64 = 0.02;

const LOSSLESS_TOKENS: &[&str] = &[
    "flac",
    "alac",
    "apple lossless",
    "wav",
    "wave",
    "aiff",
    "aif",
    "aifc",
    "pcm",
    "dsd",
    "dsf",
    "dff",
    "wv",
    "wavpack",
    "ape",
    "tta",
    "tak",
];

const LOSSY_TOKENS: &[&str] = &[
    "opus", "aac", "mp4a", "mp3", "mpeg", "ogg", "oga", "vorbis", "wma", "mpc", "amr",
];

const UNKNOWN_ARTIST_PLACEHOLDERS: &[&str] =
    &["", "unknown artist", "<unknown>", "unknown", "null"];

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DuplicateCandidateInput {
    pub stable_key: String,
    pub video_id: String,
    pub title: String,
    pub artist: String,
    pub album: Option<String>,
    pub local_path: Option<String>,
    pub local_uri: Option<String>,
    pub local_format: Option<String>,
    pub duration_sec: Option<i32>,
    pub size_bytes: Option<i64>,
    pub sample_rate_hz: Option<i32>,
    pub bits_per_sample: Option<i32>,
    pub date_added_sec: Option<i64>,
    pub is_cue_clip: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct DuplicateGroupResult {
    pub signature: String,
    pub title: String,
    pub artist: String,
    pub recommended_keep_key: String,
    pub duplicate_keys: Vec<String>,
    pub reclaimable_bytes: i64,
}

struct Candidate {
    input: DuplicateCandidateInput,
    physical_id: String,
    artist_unknown: bool,
}

pub fn normalize_text(raw: &str) -> String {
    let nfkc: String = raw.nfkc().collect();
    let mut out = String::with_capacity(nfkc.len());
    let mut prev_ws = true;
    for ch in nfkc.to_lowercase().chars() {
        if ch.is_whitespace() {
            if !prev_ws {
                out.push(' ');
                prev_ws = true;
            }
        } else {
            out.push(ch);
            prev_ws = false;
        }
    }
    if out.ends_with(' ') {
        out.pop();
    }
    out
}

pub fn canonical_physical_identity(c: &DuplicateCandidateInput) -> String {
    if let Some(path) = c.local_path.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        let norm = path.replace('\\', "/");
        let norm = norm.trim_end_matches('/');
        let low = norm.to_lowercase();
        let canonical = if let Some(rest) = low.strip_prefix("/sdcard/") {
            format!("/storage/emulated/0/{rest}")
        } else {
            low
        };
        return format!("path:{canonical}");
    }
    if let Some(uri) = c.local_uri.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        return format!("uri:{uri}");
    }
    format!("id:{}", c.video_id)
}

fn format_tier(c: &DuplicateCandidateInput) -> i32 {
    let raw_fmt = c
        .local_format
        .as_deref()
        .map(|s| s.trim().to_ascii_lowercase())
        .unwrap_or_default();
    let ext = c
        .local_path
        .as_deref()
        .or(c.local_uri.as_deref())
        .and_then(|p| p.rsplit_once('.').map(|(_, e)| e.trim().to_ascii_lowercase()))
        .unwrap_or_default();

    if !raw_fmt.is_empty() {
        if LOSSLESS_TOKENS
            .iter()
            .any(|&t| raw_fmt == t || (t.len() >= 3 && raw_fmt.contains(t)))
        {
            return 2;
        }
        if LOSSY_TOKENS
            .iter()
            .any(|&t| raw_fmt == t || (t.len() >= 3 && raw_fmt.contains(t)))
        {
            return 1;
        }
    }

    if LOSSLESS_TOKENS.contains(&ext.as_str()) {
        return 2;
    }
    if ext == "m4a" {
        let bps = c.bits_per_sample.unwrap_or(0);
        let kbps = estimated_bitrate_kbps(c).unwrap_or(0);
        return if bps >= 16 && kbps >= 450 { 2 } else { 1 };
    }
    if LOSSY_TOKENS.contains(&ext.as_str()) {
        return 1;
    }
    0
}

fn estimated_bitrate_kbps(c: &DuplicateCandidateInput) -> Option<i64> {
    let size = c.size_bytes.filter(|&v| v > 0)?;
    let dur = c.duration_sec.filter(|&v| v > 0)? as i64;
    let kbps = (size * 8) / dur / 1000;
    (8..=50_000).contains(&kbps).then_some(kbps)
}

fn identity_tiebreaker(c: &DuplicateCandidateInput) -> &str {
    c.local_path
        .as_deref()
        .or(c.local_uri.as_deref())
        .unwrap_or(&c.video_id)
}

fn compare_probed_quality_desc(a: &Candidate, b: &Candidate) -> std::cmp::Ordering {
    let tier_a = format_tier(&a.input);
    let tier_b = format_tier(&b.input);
    let tier_cmp = tier_b.cmp(&tier_a);
    if tier_cmp != std::cmp::Ordering::Equal {
        return tier_cmp;
    }
    let spec_cmp = if tier_a >= 2 {
        b.input
            .bits_per_sample
            .unwrap_or(0)
            .cmp(&a.input.bits_per_sample.unwrap_or(0))
            .then_with(|| {
                b.input
                    .sample_rate_hz
                    .unwrap_or(0)
                    .cmp(&a.input.sample_rate_hz.unwrap_or(0))
            })
            .then_with(|| {
                b.input
                    .size_bytes
                    .unwrap_or(0)
                    .cmp(&a.input.size_bytes.unwrap_or(0))
            })
    } else {
        estimated_bitrate_kbps(&b.input)
            .unwrap_or(0)
            .cmp(&estimated_bitrate_kbps(&a.input).unwrap_or(0))
            .then_with(|| {
                b.input
                    .size_bytes
                    .unwrap_or(0)
                    .cmp(&a.input.size_bytes.unwrap_or(0))
            })
            .then_with(|| {
                b.input
                    .sample_rate_hz
                    .unwrap_or(0)
                    .cmp(&a.input.sample_rate_hz.unwrap_or(0))
            })
    };
    if spec_cmp != std::cmp::Ordering::Equal {
        return spec_cmp;
    }
    let added_a = a.input.date_added_sec.filter(|&v| v > 0).unwrap_or(i64::MAX);
    let added_b = b.input.date_added_sec.filter(|&v| v > 0).unwrap_or(i64::MAX);
    added_a
        .cmp(&added_b)
        .then_with(|| identity_tiebreaker(&a.input).cmp(identity_tiebreaker(&b.input)))
}

fn rank_quality(items: Vec<Candidate>) -> Vec<Candidate> {
    if items.len() <= 1 {
        return items;
    }
    let mut unprobed_lossless = Vec::new();
    let mut probed_or_lossy = Vec::new();
    for item in items {
        let is_unprobed_lossless = format_tier(&item.input) >= 2
            && (item.input.bits_per_sample.filter(|&v| v > 0).is_none()
                || item.input.sample_rate_hz.filter(|&v| v > 0).is_none());
        if is_unprobed_lossless {
            unprobed_lossless.push(item);
        } else {
            probed_or_lossy.push(item);
        }
    }
    probed_or_lossy.sort_by(compare_probed_quality_desc);
    if unprobed_lossless.is_empty() {
        return probed_or_lossy;
    }
    unprobed_lossless.sort_by(|a, b| {
        b.input
            .size_bytes
            .unwrap_or(0)
            .cmp(&a.input.size_bytes.unwrap_or(0))
            .then_with(|| {
                b.input
                    .bits_per_sample
                    .unwrap_or(0)
                    .cmp(&a.input.bits_per_sample.unwrap_or(0))
            })
            .then_with(|| {
                b.input
                    .sample_rate_hz
                    .unwrap_or(0)
                    .cmp(&a.input.sample_rate_hz.unwrap_or(0))
            })
            .then_with(|| {
                let aa = a.input.date_added_sec.filter(|&v| v > 0).unwrap_or(i64::MAX);
                let ab = b.input.date_added_sec.filter(|&v| v > 0).unwrap_or(i64::MAX);
                aa.cmp(&ab)
            })
            .then_with(|| identity_tiebreaker(&a.input).cmp(identity_tiebreaker(&b.input)))
    });

    for song in unprobed_lossless {
        let song_size = song.input.size_bytes.unwrap_or(0);
        let insert_at = probed_or_lossy.iter().position(|existing| {
            format_tier(&existing.input) < 2
                || (existing.input.bits_per_sample.unwrap_or(0) <= 16
                    && existing.input.sample_rate_hz.unwrap_or(0) <= 48_000
                    && song_size > existing.input.size_bytes.unwrap_or(0))
        });
        match insert_at {
            Some(idx) => probed_or_lossy.insert(idx, song),
            None => probed_or_lossy.push(song),
        }
    }
    probed_or_lossy
}

/// Ranks `inputs` from highest to lowest audio quality using the exact same deterministic
/// quality order as `find_duplicates`, returning `stable_key`s in ranked order.
pub fn rank_candidates(inputs: Vec<DuplicateCandidateInput>) -> Vec<String> {
    let candidates: Vec<Candidate> = inputs
        .into_iter()
        .map(|input| {
            let physical_id = canonical_physical_identity(&input);
            Candidate {
                input,
                physical_id,
                artist_unknown: false,
            }
        })
        .collect();
    rank_quality(candidates)
        .into_iter()
        .map(|c| c.input.stable_key)
        .collect()
}

fn display_format_label(c: &DuplicateCandidateInput) -> String {
    if let Some(raw) = c
        .local_format
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        return raw.to_ascii_uppercase();
    }
    let file_name = c
        .local_path
        .as_deref()
        .or(c.local_uri.as_deref())
        .map(|p| p.replace('\\', "/"))
        .and_then(|p| p.rsplit('/').next().map(str::to_string))
        .unwrap_or_default();
    if let Some((_, ext)) = file_name.rsplit_once('.') {
        let trimmed = ext.trim();
        if !trimmed.is_empty() && trimmed.len() <= 6 {
            return trimmed.to_ascii_uppercase();
        }
    }
    "AUDIO".to_string()
}

fn format_sample_rate_khz(hz: i32) -> String {
    if hz % 1_000 == 0 {
        format!("{} kHz", hz / 1_000)
    } else {
        format!("{:.1} kHz", hz as f64 / 1_000.0)
    }
}

/// Formats a concise audio-quality summary line (e.g. `FLAC · 24-bit / 96 kHz` or `MP3 · 320 kbps`).
pub fn format_specs_label(c: &DuplicateCandidateInput) -> String {
    let mut parts = Vec::with_capacity(3);
    parts.push(display_format_label(c));

    let bps = c.bits_per_sample.filter(|&v| v > 0);
    let sr = c.sample_rate_hz.filter(|&v| v > 0);
    let tier = format_tier(c);
    if tier >= 2 && (bps.is_some() || sr.is_some()) {
        let sr_text = sr.map(format_sample_rate_khz);
        match (bps, sr_text) {
            (Some(b), Some(s)) => parts.push(format!("{b}-bit / {s}")),
            (None, Some(s)) => parts.push(s),
            (Some(b), None) => parts.push(format!("{b}-bit")),
            (None, None) => {}
        }
    } else if let Some(kbps) = estimated_bitrate_kbps(c) {
        parts.push(format!("{kbps} kbps"));
    } else if let Some(hz) = sr {
        parts.push(format_sample_rate_khz(hz));
    }
    parts.join(" \u{00B7} ")
}

fn are_sizes_within_ratio(a: Option<i64>, b: Option<i64>) -> bool {
    let (Some(sa), Some(sb)) = (a.filter(|&v| v > 0), b.filter(|&v| v > 0)) else {
        return false;
    };
    let diff = (sa - sb).abs() as f64;
    let denom = sa.max(sb) as f64;
    (diff / denom) <= UNKNOWN_ARTIST_MAX_SIZE_RATIO_DELTA
}

pub fn find_duplicates(
    inputs: Vec<DuplicateCandidateInput>,
    dismissed_signatures: &HashSet<String>,
) -> Vec<DuplicateGroupResult> {
    if inputs.len() < 2 {
        return Vec::new();
    }

    let mut seen_physical = HashSet::with_capacity(inputs.len());
    let mut seen_keys = HashSet::with_capacity(inputs.len());
    let mut buckets: HashMap<String, Vec<Candidate>> = HashMap::new();

    for item in inputs {
        if item.is_cue_clip {
            continue;
        }
        let has_loc = item.local_uri.as_deref().is_some_and(|s| !s.trim().is_empty())
            || item.local_path.as_deref().is_some_and(|s| !s.trim().is_empty());
        if !has_loc {
            continue;
        }
        let physical_id = canonical_physical_identity(&item);
        if !seen_physical.insert(physical_id.clone()) || !seen_keys.insert(item.stable_key.clone())
        {
            continue;
        }

        let norm_title = normalize_text(&item.title);
        if norm_title.is_empty() {
            continue;
        }
        let norm_artist = normalize_text(&item.artist);
        let norm_album = item.album.as_deref().map(normalize_text).unwrap_or_default();
        let artist_unknown = UNKNOWN_ARTIST_PLACEHOLDERS.contains(&norm_artist.as_str());

        let bucket_key = if !artist_unknown {
            format!("{norm_title}\0{norm_artist}")
        } else if !norm_album.is_empty() {
            format!("{norm_title}\0\x01album:{norm_album}")
        } else {
            format!("{norm_title}\0\x01untagged")
        };

        buckets.entry(bucket_key).or_default().push(Candidate {
            input: item,
            physical_id,
            artist_unknown,
        });
    }

    let mut groups = Vec::new();

    for (_, bucket) in buckets {
        if bucket.len() < 2 {
            continue;
        }
        let require_tight_size = bucket[0].artist_unknown;

        let mut with_dur = Vec::new();
        let mut without_dur = Vec::new();
        for c in bucket {
            if c.input.duration_sec.is_some_and(|d| d > 0) {
                with_dur.push(c);
            } else {
                without_dur.push(c);
            }
        }

        let mut clusters: Vec<Vec<Candidate>> = Vec::new();

        if with_dur.len() >= 2 {
            with_dur.sort_by(|a, b| {
                a.input
                    .duration_sec
                    .unwrap_or(0)
                    .cmp(&b.input.duration_sec.unwrap_or(0))
                    .then_with(|| a.input.size_bytes.unwrap_or(0).cmp(&b.input.size_bytes.unwrap_or(0)))
                    .then_with(|| a.physical_id.cmp(&b.physical_id))
            });
            let mut used = vec![false; with_dur.len()];
            let mut slots: Vec<Option<Candidate>> = with_dur.into_iter().map(Some).collect();
            for i in 0..slots.len() {
                if used[i] {
                    continue;
                }
                let anchor_dur = slots[i].as_ref().unwrap().input.duration_sec.unwrap_or(0);
                let anchor_sz = slots[i].as_ref().unwrap().input.size_bytes;
                let mut cluster = vec![slots[i].take().unwrap()];
                used[i] = true;
                for j in (i + 1)..slots.len() {
                    if used[j] {
                        continue;
                    }
                    let next_dur = slots[j].as_ref().unwrap().input.duration_sec.unwrap_or(0);
                    if next_dur - anchor_dur > MAX_DURATION_DELTA_SEC {
                        break;
                    }
                    if require_tight_size
                        && !are_sizes_within_ratio(anchor_sz, slots[j].as_ref().unwrap().input.size_bytes)
                    {
                        continue;
                    }
                    cluster.push(slots[j].take().unwrap());
                    used[j] = true;
                }
                if cluster.len() >= 2 {
                    clusters.push(cluster);
                }
            }
        }

        if without_dur.len() >= 2 {
            let mut by_size: HashMap<i64, Vec<Candidate>> = HashMap::new();
            for c in without_dur {
                if let Some(sz) = c.input.size_bytes.filter(|&v| v > 0) {
                    by_size.entry(sz).or_default().push(c);
                }
            }
            for (_, same_sz) in by_size {
                if same_sz.len() >= 2 {
                    clusters.push(same_sz);
                }
            }
        }

        for cluster in clusters {
            if cluster.len() < 2 {
                continue;
            }
            let cluster = rank_quality(cluster);
            let mut sig_keys: Vec<&str> = cluster.iter().map(|c| c.input.stable_key.as_str()).collect();
            sig_keys.sort_unstable();
            let sig = sig_keys.join("\n");
            if dismissed_signatures.contains(&sig) {
                continue;
            }
            let keep = &cluster[0].input;
            let duplicate_keys: Vec<String> = cluster[1..]
                .iter()
                .map(|c| c.input.stable_key.clone())
                .collect();
            let reclaimable_bytes: i64 = cluster[1..]
                .iter()
                .filter_map(|c| c.input.size_bytes.filter(|&v| v > 0))
                .sum();
            groups.push(DuplicateGroupResult {
                signature: sig,
                title: keep.title.trim().to_string(),
                artist: keep.artist.trim().to_string(),
                recommended_keep_key: keep.stable_key.clone(),
                duplicate_keys,
                reclaimable_bytes,
            });
        }
    }

    groups.sort_by(|a, b| {
        b.reclaimable_bytes
            .cmp(&a.reclaimable_bytes)
            .then_with(|| a.title.to_lowercase().cmp(&b.title.to_lowercase()))
            .then_with(|| a.signature.cmp(&b.signature))
    });
    groups
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn picks_lossless_flac_over_mp3_duplicate() {
        let flac = DuplicateCandidateInput {
            stable_key: "k_flac".to_string(),
            video_id: "v1".to_string(),
            title: "Midnight City".to_string(),
            artist: "M83".to_string(),
            album: Some("Hurry Up".to_string()),
            local_path: Some("/storage/emulated/0/Music/a.flac".to_string()),
            local_uri: None,
            local_format: Some("FLAC".to_string()),
            duration_sec: Some(243),
            size_bytes: Some(32_000_000),
            sample_rate_hz: Some(44_100),
            bits_per_sample: Some(16),
            date_added_sec: Some(1_000),
            is_cue_clip: false,
        };
        let mp3 = DuplicateCandidateInput {
            stable_key: "k_mp3".to_string(),
            video_id: "v2".to_string(),
            title: "Midnight City".to_string(),
            artist: "M83".to_string(),
            album: Some("Hurry Up".to_string()),
            local_path: Some("/storage/emulated/0/Music/a.mp3".to_string()),
            local_uri: None,
            local_format: Some("MP3".to_string()),
            duration_sec: Some(244),
            size_bytes: Some(9_000_000),
            sample_rate_hz: Some(44_100),
            bits_per_sample: None,
            date_added_sec: Some(1_000),
            is_cue_clip: false,
        };
        let groups = find_duplicates(vec![mp3, flac], &HashSet::new());
        assert_eq!(groups.len(), 1);
        assert_eq!(groups[0].recommended_keep_key, "k_flac");
        assert_eq!(groups[0].duplicate_keys, vec!["k_mp3"]);
        assert_eq!(groups[0].reclaimable_bytes, 9_000_000);
    }
}
