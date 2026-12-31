use std::collections::HashMap;

use serde::{Deserialize, Serialize};

use crate::{ReChordStore, StoreError};

const UNIT_SEPARATOR: char = '\x1F';

fn default_bucket_version() -> i32 {
    1
}

#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq, Eq)]
pub struct DayStats {
    #[serde(default)]
    pub ms: i64,
    #[serde(default)]
    pub plays: i32,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct TrackEntry {
    #[serde(default)]
    pub id: String,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub artist: String,
    #[serde(default)]
    pub album: Option<String>,
    #[serde(default)]
    pub album_id: Option<String>,
    #[serde(default)]
    pub artist_id: Option<String>,
    #[serde(default)]
    pub art: Option<String>,
    #[serde(default)]
    pub ms: i64,
    #[serde(default)]
    pub plays: i32,
    #[serde(default)]
    pub last: i64,
    #[serde(default)]
    pub days: HashMap<String, DayStats>,
}

impl TrackEntry {
    fn absorb(&mut self, other: TrackEntry) {
        self.ms = self.ms.saturating_add(other.ms);
        self.plays = self.plays.saturating_add(other.plays);
        if other.last > self.last {
            self.last = other.last;
        }
        if self.album.is_none() {
            self.album = other.album;
        }
        if self.album_id.is_none() {
            self.album_id = other.album_id;
        }
        if self.artist_id.is_none() {
            self.artist_id = other.artist_id;
        }
        if self.art.is_none() {
            self.art = other.art;
        }
        for (date_key, stats) in other.days {
            let entry = self.days.entry(date_key).or_default();
            entry.ms = entry.ms.saturating_add(stats.ms);
            entry.plays = entry.plays.saturating_add(stats.plays);
        }
    }

    fn week_range(&self, start: &str, end: &str) -> (i64, i32) {
        if self.days.is_empty() {
            return (self.ms, self.plays);
        }
        let mut total_ms = 0i64;
        let mut total_plays = 0i32;
        for (date_str, stats) in &self.days {
            if is_valid_iso_date(date_str) && date_str.as_str() >= start && date_str.as_str() <= end
            {
                total_ms = total_ms.saturating_add(stats.ms);
                total_plays = total_plays.saturating_add(stats.plays);
            }
        }
        (total_ms, total_plays)
    }
}

#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct NameEntry {
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub sub: Option<String>,
    #[serde(default)]
    pub art: Option<String>,
    #[serde(default)]
    pub id: Option<String>,
    #[serde(default)]
    pub ms: i64,
    #[serde(default)]
    pub plays: i32,
    #[serde(default)]
    pub key: Option<String>,
    #[serde(default)]
    pub days: HashMap<String, DayStats>,
}

impl NameEntry {
    fn absorb(&mut self, other: NameEntry) {
        self.ms = self.ms.saturating_add(other.ms);
        self.plays = self.plays.saturating_add(other.plays);
        if self.art.is_none() {
            self.art = other.art;
        }
        if self.id.is_none() {
            self.id = other.id;
        }
        for (date_key, stats) in other.days {
            let entry = self.days.entry(date_key).or_default();
            entry.ms = entry.ms.saturating_add(stats.ms);
            entry.plays = entry.plays.saturating_add(stats.plays);
        }
    }

    fn week_range(&self, start: &str, end: &str) -> (i64, i32) {
        if self.days.is_empty() {
            return (self.ms, self.plays);
        }
        let mut total_ms = 0i64;
        let mut total_plays = 0i32;
        for (date_str, stats) in &self.days {
            if is_valid_iso_date(date_str) && date_str.as_str() >= start && date_str.as_str() <= end
            {
                total_ms = total_ms.saturating_add(stats.ms);
                total_plays = total_plays.saturating_add(stats.plays);
            }
        }
        (total_ms, total_plays)
    }
}

#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct StoredBucket {
    #[serde(default = "default_bucket_version")]
    pub version: i32,
    #[serde(default)]
    pub month: String,
    #[serde(default)]
    pub tracks: Vec<TrackEntry>,
    #[serde(default)]
    pub artists: Vec<NameEntry>,
    #[serde(default)]
    pub albums: Vec<NameEntry>,
    #[serde(default)]
    pub hours: Vec<i64>,
    #[serde(default)]
    pub days: HashMap<String, i64>,
    #[serde(default)]
    pub track_days: Option<HashMap<String, DayStats>>,
    #[serde(default)]
    pub artist_days: Option<HashMap<String, DayStats>>,
    #[serde(default)]
    pub album_days: Option<HashMap<String, DayStats>>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RankedTrackResult {
    pub id: String,
    pub title: String,
    pub artist: String,
    pub album: Option<String>,
    pub album_id: Option<String>,
    pub artist_id: Option<String>,
    pub art: Option<String>,
    pub ms: i64,
    pub plays: i32,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RankedNameResult {
    pub name: String,
    pub sub: Option<String>,
    pub art: Option<String>,
    pub id: Option<String>,
    pub ms: i64,
    pub plays: i32,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ReplayAggregate {
    pub total_ms: i64,
    pub total_plays: i32,
    pub songs: Vec<RankedTrackResult>,
    pub artists: Vec<RankedNameResult>,
    pub albums: Vec<RankedNameResult>,
    pub hour_of_day: Vec<i64>,
    pub busiest_day: Option<String>,
    pub busiest_day_ms: i64,
    pub earliest: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ReplayMonthTopResult {
    pub month: String,
    pub song: RankedTrackResult,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ReplayYearAggregate {
    pub summary: ReplayAggregate,
    pub day_ms: HashMap<String, i64>,
    pub month_tops: Vec<ReplayMonthTopResult>,
    pub busiest_day_song_id: Option<String>,
}

pub fn is_valid_month(month: &str) -> bool {
    let bytes = month.as_bytes();
    if bytes.len() != 7 || bytes[4] != b'-' {
        return false;
    }
    if !bytes[0..4].iter().all(|b| b.is_ascii_digit()) {
        return false;
    }
    let m1 = bytes[5];
    let m2 = bytes[6];
    (m1 == b'0' && (b'1'..=b'9').contains(&m2)) || (m1 == b'1' && (b'0'..=b'2').contains(&m2))
}

pub fn is_valid_device_id(device_id: &str) -> bool {
    !device_id.is_empty()
        && device_id.len() <= 64
        && device_id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
}

fn is_valid_iso_date(s: &str) -> bool {
    let bytes = s.as_bytes();
    if bytes.len() != 10 || bytes[4] != b'-' || bytes[7] != b'-' {
        return false;
    }
    if !is_valid_month(&s[0..7]) {
        return false;
    }
    let d1 = bytes[8];
    let d2 = bytes[9];
    if !d1.is_ascii_digit() || !d2.is_ascii_digit() {
        return false;
    }
    let day = (d1 - b'0') * 10 + (d2 - b'0');
    (1..=31).contains(&day)
}

fn album_title_key(name: &str, artist: &str) -> String {
    let mut s = String::with_capacity(name.len() + artist.len() + 1);
    s.push_str(&name.to_lowercase());
    s.push(UNIT_SEPARATOR);
    s.push_str(&artist.to_lowercase());
    s
}

fn album_key(album_id: Option<&str>, name: &str, artist: &str) -> String {
    if let Some(id) = album_id {
        id.to_string()
    } else {
        album_title_key(name, artist)
    }
}

pub fn merge_key(entry: &TrackEntry) -> String {
    if entry.id.starts_with("content://") || entry.id.starts_with("file://") {
        let mut s = String::with_capacity(6 + entry.title.len() + entry.artist.len() + 1);
        s.push_str("local");
        s.push(UNIT_SEPARATOR);
        s.push_str(&album_title_key(&entry.title, &entry.artist));
        s
    } else {
        entry.id.clone()
    }
}

/// Extracts the primary artist from a credit string, matching `ListeningStats.CREDIT_SEPARATORS`:
/// `\s*,\s*|\s+&\s+|\s+x\s+|\s+feat\.?\s+|\s+ft\.?\s+|\s+featuring\s+` (case-insensitive).
pub fn primary_artist(credit: &str) -> Option<String> {
    let mut start = 0usize;
    let bytes = credit.as_bytes();
    let len = bytes.len();
    let mut i = 0usize;

    while i < len {
        if let Some(sep_len) = match_credit_separator(credit, i) {
            let piece = credit[start..i].trim();
            if !piece.is_empty() {
                return Some(piece.to_string());
            }
            i += sep_len;
            start = i;
            continue;
        }
        let ch = credit[i..].chars().next()?;
        i += ch.len_utf8();
    }

    let tail = credit[start..].trim();
    if tail.is_empty() {
        None
    } else {
        Some(tail.to_string())
    }
}

fn match_credit_separator(s: &str, idx: usize) -> Option<usize> {
    let rest = &s[idx..];
    // 1. \s*,\s*
    let ws1 = leading_whitespace_len(rest);
    if rest[ws1..].starts_with(',') {
        let after_comma = ws1 + 1;
        let ws2 = leading_whitespace_len(&rest[after_comma..]);
        return Some(after_comma + ws2);
    }

    // 2. Remaining alternatives all require at least 1 leading whitespace and 1 trailing whitespace.
    if ws1 == 0 {
        return None;
    }
    let after_ws1 = &rest[ws1..];
    const TOKENS: [&str; 6] = ["featuring", "feat.", "feat", "ft.", "ft", "&"];
    for tok in TOKENS {
        if starts_with_ignore_ascii_case(after_ws1, tok) {
            let after_tok = &after_ws1[tok.len()..];
            let ws2 = leading_whitespace_len(after_tok);
            if ws2 > 0 {
                return Some(ws1 + tok.len() + ws2);
            }
        }
    }
    // Single-letter collaboration marker `x` / `X`
    if let Some(first) = after_ws1.as_bytes().first() {
        if *first == b'x' || *first == b'X' {
            let after_tok = &after_ws1[1..];
            let ws2 = leading_whitespace_len(after_tok);
            if ws2 > 0 {
                return Some(ws1 + 1 + ws2);
            }
        }
    }
    None
}

fn leading_whitespace_len(s: &str) -> usize {
    let mut n = 0usize;
    for ch in s.chars() {
        if ch.is_whitespace() {
            n += ch.len_utf8();
        } else {
            break;
        }
    }
    n
}

fn starts_with_ignore_ascii_case(s: &str, prefix: &str) -> bool {
    s.len() >= prefix.len() && s.as_bytes()[..prefix.len()].eq_ignore_ascii_case(prefix.as_bytes())
}

pub fn fold_albums_by_title(albums: Vec<NameEntry>) -> Vec<NameEntry> {
    let mut sorted = albums;
    sorted.sort_by(|a, b| {
        b.id.is_some()
            .cmp(&a.id.is_some())
            .then_with(|| b.plays.cmp(&a.plays))
            .then_with(|| b.ms.cmp(&a.ms))
            .then_with(|| a.name.cmp(&b.name))
            .then_with(|| a.sub.cmp(&b.sub))
            .then_with(|| a.id.cmp(&b.id))
            .then_with(|| a.art.cmp(&b.art))
    });
    let mut index_by_key: HashMap<String, usize> = HashMap::new();
    let mut out: Vec<NameEntry> = Vec::new();
    for entry in sorted {
        let key = album_title_key(&entry.name, entry.sub.as_deref().unwrap_or(""));
        if let Some(&idx) = index_by_key.get(&key) {
            out[idx].absorb(entry);
        } else {
            index_by_key.insert(key, out.len());
            out.push(entry);
        }
    }
    out
}

/// Merges two serialized `StoredBucket` documents for the same month without losing
/// plays from either copy (used when a cold-start write landed before legacy migration).
pub fn merge_stored_bucket_json(primary_json: &str, legacy_json: &str) -> Result<String, StoreError> {
    let primary: StoredBucket = serde_json::from_str(primary_json)?;
    let legacy: StoredBucket = serde_json::from_str(legacy_json)?;
    let mut tracks_map: HashMap<String, TrackEntry> = HashMap::new();
    let mut track_order: Vec<String> = Vec::new();
    for t in primary.tracks.into_iter().chain(legacy.tracks) {
        let key = t.id.clone();
        match tracks_map.get_mut(&key) {
            Some(existing) => existing.absorb(t),
            None => {
                track_order.push(key.clone());
                tracks_map.insert(key, t);
            }
        }
    }

    let mut artists_map: HashMap<String, NameEntry> = HashMap::new();
    let mut artist_order: Vec<String> = Vec::new();
    for mut a in primary.artists.into_iter().chain(legacy.artists) {
        if let Some(lead) = primary_artist(&a.name) {
            a.name = lead;
        }
        let key = a.name.to_lowercase();
        match artists_map.get_mut(&key) {
            Some(existing) => existing.absorb(a),
            None => {
                artist_order.push(key.clone());
                artists_map.insert(key, a);
            }
        }
    }

    let mut albums_map: HashMap<String, NameEntry> = HashMap::new();
    let mut album_order: Vec<String> = Vec::new();
    for al in primary.albums.into_iter().chain(legacy.albums) {
        let key = album_key(
            al.id.as_deref(),
            &al.name,
            al.sub.as_deref().unwrap_or(""),
        );
        match albums_map.get_mut(&key) {
            Some(existing) => existing.absorb(al),
            None => {
                album_order.push(key.clone());
                albums_map.insert(key, al);
            }
        }
    }

    let mut hours = vec![0i64; 24];
    for (i, slot) in hours.iter_mut().enumerate() {
        *slot = primary
            .hours
            .get(i)
            .copied()
            .unwrap_or(0)
            .saturating_add(legacy.hours.get(i).copied().unwrap_or(0));
    }

    let mut days = primary.days;
    for (d, ms) in legacy.days {
        let entry = days.entry(d).or_insert(0);
        *entry = entry.saturating_add(ms);
    }

    let merge_day_map = |a: Option<HashMap<String, DayStats>>, b: Option<HashMap<String, DayStats>>| {
        if a.is_none() && b.is_none() {
            return None;
        }
        let mut out = a.unwrap_or_default();
        if let Some(other) = b {
            for (k, v) in other {
                let entry = out.entry(k).or_default();
                entry.ms = entry.ms.saturating_add(v.ms);
                entry.plays = entry.plays.saturating_add(v.plays);
            }
        }
        Some(out)
    };

    let merged = StoredBucket {
        version: primary.version.max(legacy.version).max(1),
        month: if !primary.month.is_empty() {
            primary.month
        } else {
            legacy.month
        },
        tracks: track_order
            .into_iter()
            .filter_map(|k| tracks_map.remove(&k))
            .collect(),
        artists: artist_order
            .into_iter()
            .filter_map(|k| artists_map.remove(&k))
            .collect(),
        albums: album_order
            .into_iter()
            .filter_map(|k| albums_map.remove(&k))
            .collect(),
        hours,
        days,
        track_days: merge_day_map(primary.track_days, legacy.track_days),
        artist_days: merge_day_map(primary.artist_days, legacy.artist_days),
        album_days: merge_day_map(primary.album_days, legacy.album_days),
    };
    Ok(serde_json::to_string(&merged)?)
}

#[derive(Default)]
struct MergedBucket {
    tracks: HashMap<String, TrackEntry>,
    artists: HashMap<String, NameEntry>,
    albums: HashMap<String, (u64, NameEntry)>,
    album_seq: u64,
    hours: [i64; 24],
    days: HashMap<String, i64>,
    earliest: Option<String>,
}

impl MergedBucket {
    fn add_bucket(&mut self, bucket: StoredBucket, range: Option<(&str, &str)>) {
        for entry in bucket.tracks {
            let key = merge_key(&entry);
            match self.tracks.get_mut(&key) {
                Some(existing) => existing.absorb(entry),
                None => {
                    self.tracks.insert(key, entry);
                }
            }
        }
        for mut entry in bucket.artists {
            if let Some(lead) = primary_artist(&entry.name) {
                entry.name = lead;
            }
            let key = entry.name.to_lowercase();
            match self.artists.get_mut(&key) {
                Some(existing) => existing.absorb(entry),
                None => {
                    self.artists.insert(key, entry);
                }
            }
        }
        for entry in bucket.albums {
            let key = album_key(
                entry.id.as_deref(),
                &entry.name,
                entry.sub.as_deref().unwrap_or(""),
            );
            match self.albums.get_mut(&key) {
                Some((_, existing)) => existing.absorb(entry),
                None => {
                    let seq = self.album_seq;
                    self.album_seq += 1;
                    self.albums.insert(key, (seq, entry));
                }
            }
        }

        if let Some((start, end)) = range {
            for (day_str, ms) in bucket.days {
                if let Ok(day) = day_str.parse::<u32>() {
                    if (1..=31).contains(&day) {
                        let date = format!("{}-{day:02}", bucket.month);
                        if is_valid_iso_date(&date)
                            && date.as_str() >= start
                            && date.as_str() <= end
                        {
                            *self.days.entry(date).or_insert(0) += ms;
                        }
                    }
                }
            }
        } else {
            for (i, slot) in self.hours.iter_mut().enumerate() {
                if let Some(&v) = bucket.hours.get(i) {
                    *slot = slot.saturating_add(v);
                }
            }
            for (day_str, ms) in bucket.days {
                if let Ok(day) = day_str.parse::<u32>() {
                    if (1..=31).contains(&day) {
                        let date = format!("{}-{day:02}", bucket.month);
                        *self.days.entry(date).or_insert(0) += ms;
                    }
                }
            }
            if !bucket.month.is_empty() {
                let replace = self
                    .earliest
                    .as_deref()
                    .map(|e| bucket.month.as_str() < e)
                    .unwrap_or(true);
                if replace {
                    self.earliest = Some(bucket.month);
                }
            }
        }
    }

    fn into_aggregate(self, range: Option<(&str, &str)>) -> ReplayAggregate {
        let mut songs: Vec<RankedTrackResult> = if let Some((start, end)) = range {
            self.tracks
                .into_values()
                .filter_map(|e| {
                    let (ms, plays) = e.week_range(start, end);
                    if ms > 0 {
                        Some(RankedTrackResult {
                            id: e.id,
                            title: e.title,
                            artist: e.artist,
                            album: e.album,
                            album_id: e.album_id,
                            artist_id: e.artist_id,
                            art: e.art,
                            ms,
                            plays,
                        })
                    } else {
                        None
                    }
                })
                .collect()
        } else {
            self.tracks
                .into_values()
                .map(|e| RankedTrackResult {
                    id: e.id,
                    title: e.title,
                    artist: e.artist,
                    album: e.album,
                    album_id: e.album_id,
                    artist_id: e.artist_id,
                    art: e.art,
                    ms: e.ms,
                    plays: e.plays,
                })
                .collect()
        };
        songs.sort_by(|a, b| {
            b.plays
                .cmp(&a.plays)
                .then_with(|| b.ms.cmp(&a.ms))
                .then_with(|| a.id.cmp(&b.id))
        });

        let mut artists: Vec<RankedNameResult> = if let Some((start, end)) = range {
            self.artists
                .into_values()
                .filter_map(|e| {
                    let (ms, plays) = e.week_range(start, end);
                    if ms > 0 {
                        Some(RankedNameResult {
                            name: e.name,
                            sub: e.sub,
                            art: e.art,
                            id: e.id,
                            ms,
                            plays,
                        })
                    } else {
                        None
                    }
                })
                .collect()
        } else {
            self.artists
                .into_values()
                .map(|e| RankedNameResult {
                    name: e.name,
                    sub: e.sub,
                    art: e.art,
                    id: e.id,
                    ms: e.ms,
                    plays: e.plays,
                })
                .collect()
        };
        artists.sort_by(|a, b| {
            b.plays
                .cmp(&a.plays)
                .then_with(|| b.ms.cmp(&a.ms))
                .then_with(|| a.name.cmp(&b.name))
        });

        // Preserve deterministic insertion order (own device first) before folding albums.
        let mut ordered_albums: Vec<(u64, NameEntry)> = self.albums.into_values().collect();
        ordered_albums.sort_by_key(|(seq, _)| *seq);
        let folded_albums =
            fold_albums_by_title(ordered_albums.into_iter().map(|(_, e)| e).collect());
        let mut albums: Vec<RankedNameResult> = if let Some((start, end)) = range {
            folded_albums
                .into_iter()
                .filter_map(|e| {
                    let (ms, plays) = e.week_range(start, end);
                    if ms > 0 {
                        Some(RankedNameResult {
                            name: e.name,
                            sub: e.sub,
                            art: e.art,
                            id: e.id,
                            ms,
                            plays,
                        })
                    } else {
                        None
                    }
                })
                .collect()
        } else {
            folded_albums
                .into_iter()
                .map(|e| RankedNameResult {
                    name: e.name,
                    sub: e.sub,
                    art: e.art,
                    id: e.id,
                    ms: e.ms,
                    plays: e.plays,
                })
                .collect()
        };
        albums.sort_by(|a, b| {
            b.plays
                .cmp(&a.plays)
                .then_with(|| b.ms.cmp(&a.ms))
                .then_with(|| a.name.cmp(&b.name))
                .then_with(|| a.sub.cmp(&b.sub))
                .then_with(|| a.id.cmp(&b.id))
        });

        let total_ms: i64 = songs.iter().map(|s| s.ms).sum();
        let total_plays: i32 = songs.iter().map(|s| s.plays).sum();
        let busiest = self
            .days
            .into_iter()
            .max_by(|(d1, m1), (d2, m2)| m1.cmp(m2).then_with(|| d2.cmp(d1)));
        let (busiest_day, busiest_day_ms) = match busiest {
            Some((d, m)) => (Some(d), m),
            None => (None, 0),
        };

        ReplayAggregate {
            total_ms,
            total_plays,
            songs,
            artists,
            albums,
            hour_of_day: self.hours.to_vec(),
            busiest_day,
            busiest_day_ms,
            earliest: self.earliest,
        }
    }
}

impl ReChordStore {
    fn load_month_buckets(&self, month: &str) -> Result<Vec<StoredBucket>, StoreError> {
        let mut out = Vec::new();
        // Own device FIRST so local playable IDs and metadata win on merge collisions.
        if let Some(own_raw) = self.get_listening_bucket(month)? {
            if let Ok(bucket) = serde_json::from_str::<StoredBucket>(&own_raw) {
                out.push(bucket);
            }
        }
        for peer_raw in self.get_peer_buckets_for_month(month)? {
            if let Ok(bucket) = serde_json::from_str::<StoredBucket>(&peer_raw) {
                out.push(bucket);
            }
        }
        Ok(out)
    }

    pub fn compute_replay_summary(
        &self,
        months: &[String],
        range_start: Option<&str>,
        range_end: Option<&str>,
    ) -> Result<ReplayAggregate, StoreError> {
        let range = match (range_start, range_end) {
            (Some(s), Some(e)) => Some((s, e)),
            _ => None,
        };
        let mut merged = MergedBucket::default();
        for month in months {
            for bucket in self.load_month_buckets(month)? {
                merged.add_bucket(bucket, range);
            }
        }
        Ok(merged.into_aggregate(range))
    }

    pub fn compute_replay_year(&self, year: i32) -> Result<ReplayYearAggregate, StoreError> {
        let prefix = format!("{year:04}-");
        let mut months = self.list_listening_months()?;
        for pm in self.list_peer_months()? {
            if !months.contains(&pm) {
                months.push(pm);
            }
        }
        months.retain(|m| m.starts_with(&prefix));
        months.sort();

        let mut merged = MergedBucket::default();
        let mut day_ms: HashMap<String, i64> = HashMap::new();
        let mut month_tops: Vec<ReplayMonthTopResult> = Vec::new();
        let mut cached_by_month: HashMap<String, Vec<StoredBucket>> = HashMap::new();

        for month in months {
            let buckets = self.load_month_buckets(&month)?;
            let mut single = MergedBucket::default();
            for bucket in &buckets {
                for (day_str, &ms) in &bucket.days {
                    if let Ok(day) = day_str.parse::<u32>() {
                        if (1..=31).contains(&day) {
                            let date = format!("{}-{day:02}", bucket.month);
                            *day_ms.entry(date).or_insert(0) += ms;
                        }
                    }
                }
                single.add_bucket(bucket.clone(), None);
                merged.add_bucket(bucket.clone(), None);
            }
            if let Some(top_song) = single.into_aggregate(None).songs.into_iter().next() {
                month_tops.push(ReplayMonthTopResult {
                    month: month.clone(),
                    song: top_song,
                });
            }
            cached_by_month.insert(month, buckets);
        }

        let summary = merged.into_aggregate(None);
        let busiest_day_song_id = summary.busiest_day.as_deref().and_then(|date| {
            let month_key = date.get(0..7)?;
            let buckets = cached_by_month.get(month_key)?;
            // Group by merge_key (own device first so canonical id matches summary.songs).
            let mut per_track: HashMap<String, (String, i64)> = HashMap::new();
            for bucket in buckets {
                for track in &bucket.tracks {
                    let key = merge_key(track);
                    let day_ms_val = track.days.get(date).map(|d| d.ms).unwrap_or(0);
                    per_track
                        .entry(key)
                        .and_modify(|(_, total)| *total = total.saturating_add(day_ms_val))
                        .or_insert_with(|| (track.id.clone(), day_ms_val));
                }
            }
            per_track
                .into_values()
                .filter(|(_, ms)| *ms > 0)
                .max_by(|(id1, ms1), (id2, ms2)| ms1.cmp(ms2).then_with(|| id2.cmp(id1)))
                .map(|(id, _)| id)
        });

        Ok(ReplayYearAggregate {
            summary,
            day_ms,
            month_tops,
            busiest_day_song_id,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn primary_artist_matches_kotlin_credit_separators() {
        assert_eq!(primary_artist("Daft Punk, Pharrell"), Some("Daft Punk".into()));
        assert_eq!(primary_artist("Simon & Garfunkel"), Some("Simon".into()));
        assert_eq!(primary_artist("Artist A x Artist B"), Some("Artist A".into()));
        assert_eq!(primary_artist("Artist A X Artist B"), Some("Artist A".into()));
        assert_eq!(primary_artist("Drake feat. Rihanna"), Some("Drake".into()));
        assert_eq!(primary_artist("Drake FEAT Rihanna"), Some("Drake".into()));
        assert_eq!(primary_artist("Drake ft. Rihanna"), Some("Drake".into()));
        assert_eq!(primary_artist("Drake ft Rihanna"), Some("Drake".into()));
        assert_eq!(primary_artist("Drake featuring Rihanna"), Some("Drake".into()));
        assert_eq!(
            primary_artist("Florence and the Machine"),
            Some("Florence and the Machine".into())
        );
        assert_eq!(primary_artist(", Leading"), Some("Leading".into()));
        assert_eq!(primary_artist("   "), None);
        assert_eq!(primary_artist("ArtistX"), Some("ArtistX".into()));
    }

    #[test]
    fn own_device_wins_local_collision_and_weekly_filter_works() {
        let store = ReChordStore::open_in_memory().unwrap();
        let own = r#"{
            "version": 1,
            "month": "2026-11",
            "tracks": [{
                "id": "content://media/external/audio/media/10",
                "title": "Midnight",
                "artist": "M83",
                "art": "own-art",
                "ms": 120000,
                "plays": 2,
                "days": {
                    "2026-11-02": {"ms": 60000, "plays": 1},
                    "2026-11-10": {"ms": 60000, "plays": 1}
                }
            }],
            "artists": [{"name": "M83 feat. Guest", "ms": 120000, "plays": 2, "days": {"2026-11-10": {"ms": 60000, "plays": 1}}}],
            "albums": [{"name": "Hurry Up", "sub": "M83", "id": "alb1", "ms": 120000, "plays": 2, "days": {"2026-11-10": {"ms": 60000, "plays": 1}}}],
            "hours": [0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,120000,0,0,0],
            "days": {"2": 60000, "10": 60000}
        }"#;
        let peer = r#"{
            "version": 1,
            "month": "2026-11",
            "tracks": [{
                "id": "content://media/external/audio/media/999",
                "title": "midnight",
                "artist": "m83",
                "art": "peer-art",
                "ms": 30000,
                "plays": 1,
                "days": {
                    "2026-11-10": {"ms": 30000, "plays": 1}
                }
            }],
            "artists": [{"name": "M83", "ms": 30000, "plays": 1, "days": {"2026-11-10": {"ms": 30000, "plays": 1}}}],
            "albums": [{"name": "Hurry Up", "sub": "M83", "ms": 30000, "plays": 1, "days": {"2026-11-10": {"ms": 30000, "plays": 1}}}],
            "hours": [0,0,0,0,0,0,0,0,30000,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0],
            "days": {"10": 30000}
        }"#;

        store.put_listening_bucket("2026-11", own, 1000).unwrap();
        store
            .put_peer_month("peer1", "Tablet", 1000, "2026-11", peer, "md5a")
            .unwrap();

        let all = store
            .compute_replay_summary(&["2026-11".to_string()], None, None)
            .unwrap();
        assert_eq!(all.total_ms, 150_000);
        assert_eq!(all.total_plays, 3);
        assert_eq!(all.songs.len(), 1);
        assert_eq!(all.songs[0].id, "content://media/external/audio/media/10");
        assert_eq!(all.songs[0].art.as_deref(), Some("own-art"));
        assert_eq!(all.albums.len(), 1);
        assert_eq!(all.albums[0].id.as_deref(), Some("alb1"));
        assert_eq!(all.albums[0].ms, 150_000);
        assert_eq!(all.busiest_day.as_deref(), Some("2026-11-10"));
        assert_eq!(all.busiest_day_ms, 90_000);
        assert_eq!(all.hour_of_day[20], 120_000);
        assert_eq!(all.hour_of_day[8], 30_000);

        // Weekly range [2026-11-09, 2026-11-15] excludes 2026-11-02
        let week = store
            .compute_replay_summary(
                &["2026-11".to_string()],
                Some("2026-11-09"),
                Some("2026-11-15"),
            )
            .unwrap();
        assert_eq!(week.total_ms, 90_000);
        assert_eq!(week.total_plays, 2);
        assert_eq!(week.hour_of_day.iter().sum::<i64>(), 0);

        // Year computation finds busiest day song and month top
        let yr = store.compute_replay_year(2026).unwrap();
        assert_eq!(yr.month_tops.len(), 1);
        assert_eq!(yr.month_tops[0].month, "2026-11");
        assert_eq!(
            yr.busiest_day_song_id.as_deref(),
            Some("content://media/external/audio/media/10")
        );
    }

    #[test]
    fn busiest_day_song_groups_by_merge_key_and_picks_own_device_id() {
        let store = ReChordStore::open_in_memory().unwrap();
        // Song A: 40s on phone + 30s on tablet (different content:// IDs) = 70s total
        // Song B: 50s on phone
        let own = r#"{
            "version": 1,
            "month": "2026-11",
            "tracks": [
                {"id": "content://phone/a", "title": "Song A", "artist": "Band", "ms": 40000, "plays": 1, "days": {"2026-11-10": {"ms": 40000, "plays": 1}}},
                {"id": "yt-b", "title": "Song B", "artist": "Band", "ms": 50000, "plays": 1, "days": {"2026-11-10": {"ms": 50000, "plays": 1}}}
            ],
            "days": {"10": 90000}
        }"#;
        let peer = r#"{
            "version": 1,
            "month": "2026-11",
            "tracks": [
                {"id": "content://tablet/a", "title": "song a", "artist": "band", "ms": 30000, "plays": 1, "days": {"2026-11-10": {"ms": 30000, "plays": 1}}}
            ],
            "days": {"10": 30000}
        }"#;
        store.put_listening_bucket("2026-11", own, 1000).unwrap();
        store
            .put_peer_month("tablet", "Tab", 1000, "2026-11", peer, "m1")
            .unwrap();

        let yr = store.compute_replay_year(2026).unwrap();
        assert_eq!(yr.busiest_day_song_id.as_deref(), Some("content://phone/a"));
        assert!(yr
            .summary
            .songs
            .iter()
            .any(|s| s.id == "content://phone/a" && s.ms == 70_000));
    }

    #[test]
    fn replay_ranks_songs_artists_and_albums_by_play_count_then_ms() {
        let store = ReChordStore::open_in_memory().unwrap();
        let bucket = r#"{
            "version": 1,
            "month": "2026-12",
            "tracks": [
                {"id": "long1", "title": "10 Min Epic", "artist": "Long Artist", "album": "Long Album", "ms": 600000, "plays": 1},
                {"id": "short3", "title": "Short Hit", "artist": "Short Artist", "album": "Short Album", "ms": 450000, "plays": 3},
                {"id": "tie3", "title": "Tie Hit", "artist": "Tie Artist", "album": "Tie Album", "ms": 500000, "plays": 3}
            ],
            "artists": [
                {"name": "Long Artist", "ms": 600000, "plays": 1},
                {"name": "Short Artist", "ms": 450000, "plays": 3},
                {"name": "Tie Artist", "ms": 500000, "plays": 3}
            ],
            "albums": [
                {"name": "Long Album", "sub": "Long Artist", "ms": 600000, "plays": 1},
                {"name": "Short Album", "sub": "Short Artist", "ms": 450000, "plays": 3},
                {"name": "Tie Album", "sub": "Tie Artist", "ms": 500000, "plays": 3}
            ],
            "days": {"1": 1550000}
        }"#;
        store.put_listening_bucket("2026-12", bucket, 1000).unwrap();

        let summary = store
            .compute_replay_summary(&["2026-12".to_string()], None, None)
            .unwrap();
        assert_eq!(summary.songs[0].id, "tie3");
        assert_eq!(summary.songs[1].id, "short3");
        assert_eq!(summary.songs[2].id, "long1");

        assert_eq!(summary.artists[0].name, "Tie Artist");
        assert_eq!(summary.artists[1].name, "Short Artist");
        assert_eq!(summary.artists[2].name, "Long Artist");

        assert_eq!(summary.albums[0].name, "Tie Album");
        assert_eq!(summary.albums[1].name, "Short Album");
        assert_eq!(summary.albums[2].name, "Long Album");
    }
}
