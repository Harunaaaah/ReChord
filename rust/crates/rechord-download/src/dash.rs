//! Single-period MPEG-DASH manifest parser and VOD HLS playlist builder.
//!
//! Sole source of truth replacing `OfflineDash.kt`'s `parse`, `best`, `playlist`,
//! `unescape`, and `isoSeconds`.

use std::cmp::Ordering;
use std::fmt::Write as _;
use std::sync::LazyLock;

use regex::Regex;

use crate::DownloadError;

const MAX_SEGMENTS: usize = 100_000;

static RE_CONTENT_PROTECTION: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"(?i)<ContentProtection").expect("valid regex"));
static RE_PERIOD: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"<Period[\s>]").expect("valid regex"));
static RE_REPRESENTATION: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"(?is)<Representation\b([^>]*?)(?:/>|>(.*?)</Representation>)")
        .expect("valid regex")
});
static RE_SEGMENT_TEMPLATE: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"(?i)<SegmentTemplate([^>]*)>").expect("valid regex"));
static RE_SEGMENT_TIMELINE: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"(?is)<SegmentTimeline>(.*?)</SegmentTimeline>").expect("valid regex")
});
static RE_TIMELINE_S: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"(?i)<S\b([^>]*)/?>").expect("valid regex"));
static RE_MPD_DURATION: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r#"mediaPresentationDuration\s*=\s*"([^"]*)""#).expect("valid regex"));
static RE_ISO_DURATION: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"PT(?:(\d+(?:\.\d+)?)H)?(?:(\d+(?:\.\d+)?)M)?(?:(\d+(?:\.\d+)?)S)?")
        .expect("valid regex")
});
static RE_ATTR_BANDWIDTH: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r#"(?i)\bbandwidth\s*=\s*"([^"]*)""#).expect("valid regex"));
static RE_ATTR_CODECS: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r#"(?i)\bcodecs\s*=\s*"([^"]*)""#).expect("valid regex"));
static RE_ATTR_INIT: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r#"(?i)\binitialization\s*=\s*"([^"]*)""#).expect("valid regex"));
static RE_ATTR_MEDIA: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r#"(?i)\bmedia\s*=\s*"([^"]*)""#).expect("valid regex"));
static RE_ATTR_TIMESCALE: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r#"(?i)\btimescale\s*=\s*"([^"]*)""#).expect("valid regex"));
static RE_ATTR_START_NUMBER: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r#"(?i)\bstartNumber\s*=\s*"([^"]*)""#).expect("valid regex"));
static RE_ATTR_DURATION: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r#"(?i)\bduration\s*=\s*"([^"]*)""#).expect("valid regex"));
static RE_ATTR_D: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r#"\bd\s*=\s*"([^"]*)""#).expect("valid regex"));
static RE_ATTR_R: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r#"\br\s*=\s*"([^"]*)""#).expect("valid regex"));

#[derive(Debug, Clone, PartialEq)]
pub struct DashPlan {
    pub initialization: String,
    pub media: Vec<String>,
    pub seconds: Vec<f64>,
}

struct Rendition<'a> {
    bandwidth: i64,
    codecs: String,
    body: &'a str,
}

impl Rendition<'_> {
    fn is_lossless(&self) -> bool {
        self.codecs.starts_with("flac") || self.codecs.starts_with("alac")
    }
}

pub fn parse_dash_manifest(manifest: &str) -> Result<DashPlan, DownloadError> {
    if RE_CONTENT_PROTECTION.is_match(manifest) {
        return Err(DownloadError::Invalid(
            "Encrypted DASH cannot be saved".into(),
        ));
    }
    if RE_PERIOD.find_iter(manifest).take(2).count() > 1 {
        return Err(DownloadError::Invalid(
            "Multi-period DASH cannot be saved".into(),
        ));
    }

    let best_rendition = best_rendition(manifest);
    let scope = best_rendition
        .as_ref()
        .map(|r| r.body)
        .filter(|b| RE_SEGMENT_TEMPLATE.is_match(b))
        .unwrap_or(manifest);

    let template = RE_SEGMENT_TEMPLATE
        .captures(scope)
        .and_then(|c| c.get(1))
        .map(|m| m.as_str())
        .ok_or_else(|| DownloadError::Invalid("DASH manifest has no segment template".into()))?;

    let initialization = capture_attr(&RE_ATTR_INIT, template)
        .map(unescape_xml)
        .ok_or_else(|| {
            DownloadError::Invalid("DASH manifest has no initialization segment".into())
        })?;
    let media_template = capture_attr(&RE_ATTR_MEDIA, template)
        .map(unescape_xml)
        .ok_or_else(|| DownloadError::Invalid("DASH manifest has no media template".into()))?;
    if !media_template.contains("$Number$") {
        return Err(DownloadError::Invalid(
            "Unsupported DASH media template".into(),
        ));
    }

    let timescale = capture_attr(&RE_ATTR_TIMESCALE, template)
        .and_then(|s| s.parse::<f64>().ok())
        .filter(|&v| v.is_finite() && v > 0.0)
        .unwrap_or(1.0);
    let start_number = capture_attr(&RE_ATTR_START_NUMBER, template)
        .and_then(|s| s.parse::<i32>().ok())
        .unwrap_or(1) as i64;

    let mut ticks: Vec<i64> = Vec::new();
    if let Some(timeline) = RE_SEGMENT_TIMELINE
        .captures(scope)
        .and_then(|c| c.get(1))
        .map(|m| m.as_str())
    {
        for entry in RE_TIMELINE_S.captures_iter(timeline) {
            let body = entry.get(1).map(|m| m.as_str()).unwrap_or("");
            let Some(d) = capture_attr(&RE_ATTR_D, body).and_then(|s| s.parse::<i64>().ok()) else {
                continue;
            };
            let repeat = capture_attr(&RE_ATTR_R, body)
                .and_then(|s| s.parse::<i64>().ok())
                .unwrap_or(0);
            if repeat < 0 {
                continue;
            }
            let count = (repeat as usize).saturating_add(1);
            if ticks.len().saturating_add(count) > MAX_SEGMENTS {
                return Err(DownloadError::Invalid(
                    "DASH manifest exceeds maximum segment count".into(),
                ));
            }
            ticks.extend(std::iter::repeat_n(d, count));
        }
    }

    if ticks.is_empty() {
        let d = capture_attr(&RE_ATTR_DURATION, template)
            .and_then(|s| s.parse::<i64>().ok())
            .filter(|&v| v > 0)
            .ok_or_else(|| {
                DownloadError::Invalid(
                    "DASH manifest has neither a timeline nor a segment duration".into(),
                )
            })?;
        let total = RE_MPD_DURATION
            .captures(manifest)
            .and_then(|c| c.get(1))
            .and_then(|m| iso8601_duration_seconds(m.as_str()))
            .ok_or_else(|| DownloadError::Invalid("DASH manifest states no duration".into()))?;
        let seg_secs = (d as f64) / timescale;
        let count_f = (total / seg_secs).ceil();
        if !count_f.is_finite() || count_f > MAX_SEGMENTS as f64 {
            return Err(DownloadError::Invalid(
                "DASH manifest exceeds maximum segment count".into(),
            ));
        }
        let count = (count_f as usize).max(1);
        ticks.extend(std::iter::repeat_n(d, count));
    }

    if ticks.is_empty() {
        return Err(DownloadError::Invalid(
            "DASH manifest has no segments".into(),
        ));
    }

    let media: Vec<String> = (0..ticks.len())
        .map(|at| media_template.replace("$Number$", &(start_number + at as i64).to_string()))
        .collect();
    let seconds: Vec<f64> = ticks.iter().map(|&t| (t as f64) / timescale).collect();

    Ok(DashPlan {
        initialization,
        media,
        seconds,
    })
}

fn best_rendition(manifest: &str) -> Option<Rendition<'_>> {
    let mut best: Option<Rendition<'_>> = None;
    for caps in RE_REPRESENTATION.captures_iter(manifest) {
        let attrs = caps.get(1).map(|m| m.as_str()).unwrap_or("");
        let body = caps.get(2).map(|m| m.as_str()).unwrap_or("");
        let candidate = Rendition {
            bandwidth: capture_attr(&RE_ATTR_BANDWIDTH, attrs)
                .and_then(|s| s.parse::<i64>().ok())
                .unwrap_or(0),
            codecs: capture_attr(&RE_ATTR_CODECS, attrs)
                .unwrap_or("")
                .to_ascii_lowercase(),
            body,
        };
        let better = match &best {
            None => true,
            Some(curr) => compare_rendition(&candidate, curr) == Ordering::Greater,
        };
        if better {
            best = Some(candidate);
        }
    }
    best
}

fn compare_rendition(a: &Rendition<'_>, b: &Rendition<'_>) -> Ordering {
    a.is_lossless()
        .cmp(&b.is_lossless())
        .then_with(|| a.bandwidth.cmp(&b.bandwidth))
}

pub fn build_dash_hls_playlist(plan: &DashPlan) -> String {
    let max_sec = plan
        .seconds
        .iter()
        .copied()
        .fold(0.0_f64, |acc, s| if s > acc { s } else { acc });
    let target_duration = max_sec.ceil() as i64;
    let mut out = String::with_capacity(128 + plan.seconds.len() * 40);
    let _ = writeln!(out, "#EXTM3U");
    let _ = writeln!(out, "#EXT-X-VERSION:7");
    let _ = writeln!(out, "#EXT-X-PLAYLIST-TYPE:VOD");
    let _ = writeln!(out, "#EXT-X-TARGETDURATION:{target_duration}");
    let _ = writeln!(out, "#EXT-X-MAP:URI=\"{}\"", local_segment_name(0));
    for (at, sec) in plan.seconds.iter().enumerate() {
        let _ = writeln!(out, "#EXTINF:{sec:.3},");
        let _ = writeln!(out, "{}", local_segment_name(at + 1));
    }
    let _ = writeln!(out, "#EXT-X-ENDLIST");
    out
}

pub fn local_segment_name(index: usize) -> String {
    format!("segment-{index:05}.m4s")
}

fn capture_attr<'a>(re: &Regex, text: &'a str) -> Option<&'a str> {
    re.captures(text).and_then(|c| c.get(1)).map(|m| m.as_str())
}

pub fn unescape_xml(value: &str) -> String {
    value
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&amp;", "&")
}

pub fn iso8601_duration_seconds(value: &str) -> Option<f64> {
    let caps = RE_ISO_DURATION.captures(value)?;
    let h = caps
        .get(1)
        .and_then(|m| m.as_str().parse::<f64>().ok())
        .unwrap_or(0.0);
    let m = caps
        .get(2)
        .and_then(|m| m.as_str().parse::<f64>().ok())
        .unwrap_or(0.0);
    let s = caps
        .get(3)
        .and_then(|m| m.as_str().parse::<f64>().ok())
        .unwrap_or(0.0);
    let total = h * 3600.0 + m * 60.0 + s;
    (total.is_finite() && total > 0.0).then_some(total)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn prefers_lossless_over_higher_bandwidth_lossy_and_counts_r_plus_one() {
        let mpd = r#"
<MPD mediaPresentationDuration="PT12S">
  <Period>
    <AdaptationSet>
      <Representation codecs="mp4a.40.2" bandwidth="320000">
        <SegmentTemplate timescale="44100" initialization="aac-init.mp4" media="aac-$Number$.m4s" startNumber="1">
          <SegmentTimeline><S d="44100" r="1"/></SegmentTimeline>
        </SegmentTemplate>
      </Representation>
      <Representation codecs="flac" bandwidth="1411000">
        <SegmentTemplate timescale="44100" initialization="flac-init.mp4?a=1&amp;b=2" media="flac-$Number$.m4s?x=1&amp;y=2" startNumber="1">
          <SegmentTimeline><S d="176400" r="2"/><S d="88200"/></SegmentTimeline>
        </SegmentTemplate>
      </Representation>
    </AdaptationSet>
  </Period>
</MPD>"#;
        let plan = parse_dash_manifest(mpd).unwrap();
        assert_eq!(plan.initialization, "flac-init.mp4?a=1&b=2");
        assert_eq!(plan.media.len(), 4);
        assert_eq!(plan.media[0], "flac-1.m4s?x=1&y=2");
        assert_eq!(plan.media[3], "flac-4.m4s?x=1&y=2");
        assert_eq!(plan.seconds, vec![4.0, 4.0, 4.0, 2.0]);

        let hls = build_dash_hls_playlist(&plan);
        assert!(hls.contains("#EXT-X-TARGETDURATION:4\n"));
        assert!(hls.contains("#EXT-X-MAP:URI=\"segment-00000.m4s\"\n"));
        assert!(hls.contains("#EXTINF:2.000,\nsegment-00004.m4s\n"));
        assert!(hls.ends_with("#EXT-X-ENDLIST\n"));
    }

    #[test]
    fn rejects_encrypted_and_multi_period_and_parses_iso_fallback() {
        assert!(parse_dash_manifest("<MPD><ContentProtection/></MPD>").is_err());
        assert!(parse_dash_manifest("<MPD><Period></Period><Period></Period></MPD>").is_err());
        assert_eq!(iso8601_duration_seconds("PT3M50.461S"), Some(230.461));

        let fixed = r#"
<MPD mediaPresentationDuration="PT10S">
  <Period>
    <SegmentTemplate timescale="1000" duration="4000" initialization="i.mp4" media="m-$Number$.m4s" startNumber="0"/>
  </Period>
</MPD>"#;
        let plan = parse_dash_manifest(fixed).unwrap();
        assert_eq!(plan.media, vec!["m-0.m4s", "m-1.m4s", "m-2.m4s"]);
    }
}
