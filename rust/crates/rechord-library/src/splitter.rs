use std::collections::HashSet;
use std::sync::LazyLock;

use regex::Regex;

// Rust's regex crate has no lookaround, so spaced bullet is matched as `\s+\u{2022}\s+`.
static HARD_DELIM_REGEX: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(
        r"(?i)(?:\x00|\s*;\s*|\s*\|\s*|\s*\\\\\s*|\s*[\u{3001}\u{FF0C}\u{FF1B}\u{FF0F}]\s*|\s+\u{2022}\s+|\s*//\s*|\s+/\s+|\s*\(\s*(?:feat\.?|ft\.?|featuring)\s+|\s*\[\s*(?:feat\.?|ft\.?|featuring)\s+|\s+\b(?:feat(?:\.|\b)|ft(?:\.|\b)|featuring\b)\s+)",
    )
    .expect("valid hard delim regex")
});

static COMMA_SUFFIX_REGEX: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"(?i)^(?:the|jr\.?|sr\.?|inc\.?|ltd\.?|llc|ii|iii|iv|esq\.?)$")
        .expect("valid comma suffix regex")
});

static GENRE_DELIM_REGEX: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(
        r"(?:\x00|\s*;\s*|\s*\|\s*|\s*\\\\\s*|\s*,\s*|\s*[\u{3001}\u{FF0C}\u{FF1B}\u{FF0F}]\s*|\s+\u{2022}\s+|\s*//\s*|\s+/\s+)",
    )
    .expect("valid genre delim regex")
});

const PLACEHOLDER_START: char = '\u{E000}';
const PLACEHOLDER_END: char = '\u{E001}';

/// Splits `raw` into individual credited artists using universal structural rules
/// plus user-library-learned protected names (zero hardcoded artist lists):
///
/// 1. Tight initialism/acronym slashes (`AC/DC`, `K/DA`, `M/A/R/R/S`, `24/7`, `KO/DA`, `X/Y`)
///    stay intact while spaced ` / ` and multi-word/longer names (`Bruno Mars/Lady Gaga`) split.
/// 2. Comma + name suffix (`, Jr.`, `, Sr.`, `, Inc.`, `, II`, `, The`) OR single-word +
///    leading `"The "` epithet (`Tyler, The Creator`, `Alex, The Astronaut`) stay intact
///    while multi-word collabs (`Bruno Mars, The Weeknd`) split cleanly.
/// 3. Single-word ampersand / `and` band series (`Earth, Wind & Fire`, `Crosby, Stills, Nash & Young`,
///    `Lock, Stock & Barrel`) stay intact while multi-word collabs split cleanly.
/// 4. Reduplicated / echo names (`Now, Now`, `Talk, Talk`, `Echo, Echo`) stay intact.
/// 5. Data-driven `library_protected` names (learned from `ALBUMARTIST` and consistent multi-track
///    album credits) are masked at token boundaries before splitting.
pub fn split_artists(
    raw: &str,
    library_protected: &[String],
    known_solo_artists: &[String],
) -> Vec<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Vec::new();
    }

    let low = trimmed.to_lowercase();
    if !trimmed.contains([
        ',', ';', '|', '/', '\\', '\0', '\u{3001}', '\u{FF0C}', '\u{FF1B}', '\u{FF0F}', '\u{2022}',
    ]) && !low.contains("feat")
        && !low.contains("ft.")
        && !low.contains(" ft ")
    {
        return vec![trimmed.to_string()];
    }

    let known_solo_lower: HashSet<String> = known_solo_artists
        .iter()
        .map(|s| s.trim().to_lowercase())
        .filter(|s| !s.is_empty())
        .collect();

    let mut placeholders: Vec<String> = Vec::new();
    let mut masked = trimmed.to_string();

    if !library_protected.is_empty() {
        let mut candidates: Vec<&str> = library_protected
            .iter()
            .map(String::as_str)
            .filter(|name| !name.is_empty() && contains_ignore_case(&masked, name))
            .collect();
        candidates.sort_by_key(|a| std::cmp::Reverse(a.len()));
        for atomic in candidates {
            masked = mask_atomic_at_boundary(&masked, atomic, &mut placeholders);
        }
    }

    let mut result = Vec::new();
    let mut seen_lower = HashSet::new();

    for raw_part in HARD_DELIM_REGEX.split(&masked) {
        let cleaned_part = trim_unbalanced_brackets(raw_part);
        if cleaned_part.is_empty() {
            continue;
        }
        // Split non-atomic unspaced slashes first (e.g. "Earth, Wind & Fire/Chicago",
        // "AC/DC/Metallica", "Bruno Mars/Lady Gaga") while preserving tight 1-2 char
        // initialism runs ("AC/DC", "K/DA", "M/A/R/R/S", "KO/DA").
        for slash_part in split_unspaced_slashes(cleaned_part) {
            let seg = slash_part.trim();
            if seg.is_empty() {
                continue;
            }
            if !seg.contains(',') {
                emit_token(seg, &placeholders, &mut seen_lower, &mut result);
            } else {
                for tok in split_comma_smart(seg, &known_solo_lower) {
                    emit_token(&tok, &placeholders, &mut seen_lower, &mut result);
                }
            }
        }
    }

    if result.is_empty() {
        vec![trimmed.to_string()]
    } else {
        result
    }
}

pub fn split_genres(raw: &str) -> Vec<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Vec::new();
    }
    if !trimmed.contains([
        ',', ';', '|', '/', '\\', '\0', '\u{3001}', '\u{FF0C}', '\u{FF1B}', '\u{FF0F}', '\u{2022}',
    ]) {
        return vec![trimmed.to_string()];
    }

    let trim_chars: &[char] = &[
        ',', ';', '|', '/', '\u{3001}', '\u{FF0C}', '\u{FF1B}', '\u{FF0F}',
    ];
    let mut result = Vec::new();
    let mut seen_lower = HashSet::new();

    for part in GENRE_DELIM_REGEX.split(trimmed) {
        let cleaned = part.trim().trim_matches(trim_chars).trim();
        if cleaned.is_empty() || cleaned == "\u{2022}" {
            continue;
        }
        if seen_lower.insert(cleaned.to_lowercase()) {
            result.push(cleaned.to_string());
        }
    }
    result
}

fn contains_ignore_case(haystack: &str, needle: &str) -> bool {
    haystack.to_lowercase().contains(&needle.to_lowercase())
}

fn is_boundary_char(c: char) -> bool {
    c.is_whitespace()
        || matches!(
            c,
            ',' | ';'
                | '|'
                | '/'
                | '\\'
                | '('
                | ')'
                | '['
                | ']'
                | '\0'
                | '\u{3001}'
                | '\u{FF0C}'
                | '\u{FF1B}'
                | '\u{FF0F}'
                | '\u{2022}'
        )
}

fn mask_atomic_at_boundary(input: &str, atomic: &str, placeholders: &mut Vec<String>) -> String {
    let in_chars: Vec<char> = input.chars().collect();
    let atom_low: Vec<char> = atomic.to_lowercase().chars().collect();
    if atom_low.is_empty() || in_chars.len() < atom_low.len() {
        return input.to_string();
    }
    let in_low: Vec<char> = in_chars
        .iter()
        .map(|c| c.to_lowercase().next().unwrap_or(*c))
        .collect();

    let mut out = String::with_capacity(input.len());
    let mut i = 0usize;
    let mut changed = false;

    while i < in_chars.len() {
        if i + atom_low.len() <= in_chars.len() && in_low[i..i + atom_low.len()] == atom_low[..] {
            let before_ok = i == 0 || is_boundary_char(in_chars[i - 1]);
            let end = i + atom_low.len();
            let after_ok = end == in_chars.len() || is_boundary_char(in_chars[end]);
            if before_ok && after_ok {
                let idx = placeholders.len();
                let original: String = in_chars[i..end].iter().collect();
                placeholders.push(original);
                out.push(PLACEHOLDER_START);
                out.push_str(&idx.to_string());
                out.push(PLACEHOLDER_END);
                i = end;
                changed = true;
                continue;
            }
        }
        out.push(in_chars[i]);
        i += 1;
    }

    if changed {
        out
    } else {
        input.to_string()
    }
}

fn restore_placeholders(token: &str, placeholders: &[String]) -> String {
    if !token.contains(PLACEHOLDER_START) {
        return token.to_string();
    }
    let mut out = String::with_capacity(token.len());
    let mut rest = token;
    while let Some(start) = rest.find(PLACEHOLDER_START) {
        out.push_str(&rest[..start]);
        let after_start = &rest[start + PLACEHOLDER_START.len_utf8()..];
        if let Some(end) = after_start.find(PLACEHOLDER_END) {
            if let Ok(idx) = after_start[..end].parse::<usize>() {
                if let Some(orig) = placeholders.get(idx) {
                    out.push_str(orig);
                }
            }
            rest = &after_start[end + PLACEHOLDER_END.len_utf8()..];
        } else {
            out.push(PLACEHOLDER_START);
            rest = after_start;
        }
    }
    out.push_str(rest);
    out
}

fn trim_unbalanced_brackets(text: &str) -> &str {
    let mut s = text.trim();
    loop {
        if (s.ends_with(')') && !s.contains('(')) || (s.ends_with(']') && !s.contains('[')) {
            s = s[..s.len() - 1].trim_end();
        } else if (s.starts_with('(') && !s.contains(')')) || (s.starts_with('[') && !s.contains(']')) {
            s = s[1..].trim_start();
        } else {
            break;
        }
    }
    s
}

/// Rule 1 helper: returns true when a slash-delimited token (after stripping outer
/// punctuation like commas/brackets) is a short 1–2 alphanumeric initialism piece.
fn is_short_initialism_part(part: &str) -> bool {
    let trimmed = part.trim_matches(|c: char| matches!(c, '(' | ')' | '[' | ']' | '"' | '\'' | ','));
    let count = trimmed.chars().count();
    (1..=2).contains(&count) && trimmed.chars().all(|c| c.is_alphanumeric())
}

/// Splits `segment` on `/` only where the slash does NOT join two consecutive short
/// 1–2 char initialism parts inside the same whitespace-delimited word.
///
/// Examples:
/// - `"AC/DC"` -> `["AC/DC"]`
/// - `"AC/DC/Metallica"` -> `["AC/DC", "Metallica"]`
/// - `"Earth, Wind & Fire/Chicago"` -> `["Earth, Wind & Fire", "Chicago"]`
/// - `"AC/DC, Metallica"` -> `["AC/DC, Metallica"]` (split later on `,`)
/// - `"Bruno Mars/Lady Gaga"` -> `["Bruno Mars", "Lady Gaga"]`
/// - `"IU/SUGA"` -> `["IU", "SUGA"]`
fn split_unspaced_slashes(segment: &str) -> Vec<String> {
    if !segment.contains('/') {
        return vec![segment.to_string()];
    }
    let mut out = Vec::new();
    let mut start = 0usize;
    let bytes = segment.as_bytes();
    let mut i = 0usize;
    while i < bytes.len() {
        if bytes[i] == b'/' {
            // Inspect the immediate slash-separated parts directly to the left and right
            // of this '/' within the same whitespace/comma-delimited word.
            let left_bound = segment[..i]
                .rfind(|c: char| c.is_whitespace() || c == '/' || c == ',')
                .map(|idx| idx + segment[idx..].chars().next().map_or(1, char::len_utf8))
                .unwrap_or(0);
            let right_bound = segment[i + 1..]
                .find(|c: char| c.is_whitespace() || c == '/' || c == ',')
                .map(|off| i + 1 + off)
                .unwrap_or(segment.len());
            let left_part = &segment[left_bound..i];
            let right_part = &segment[i + 1..right_bound];
            let atomic_join =
                is_short_initialism_part(left_part) && is_short_initialism_part(right_part);
            if !atomic_join {
                let piece = segment[start..i].trim();
                if !piece.is_empty() {
                    out.push(piece.to_string());
                }
                start = i + 1;
            }
        }
        i += 1;
    }
    let tail = segment[start..].trim();
    if !tail.is_empty() {
        out.push(tail.to_string());
    }
    out
}

fn is_single_word(s: &str) -> bool {
    !s.is_empty()
        && !s.contains(char::is_whitespace)
        && !s.contains(',')
        && !s.contains(PLACEHOLDER_START)
}

fn contains_conjunction(s: &str) -> bool {
    if s.contains('&') || s.contains('+') {
        return true;
    }
    s.split_whitespace()
        .any(|w| w.eq_ignore_ascii_case("and"))
}

/// Rule 2 helper: matches leading `"The <Epithet>"` (e.g., `"The Creator"`, `"The Astronaut"`,
/// `"The Man"`) without an internal conjunction (`&`, `+`, `and`).
fn is_leading_the_epithet(piece: &str) -> bool {
    let mut words = piece.split_whitespace();
    let Some(first) = words.next() else {
        return false;
    };
    if !first.eq_ignore_ascii_case("the") {
        return false;
    }
    let rest_count = words.count();
    rest_count >= 1 && !contains_conjunction(piece)
}

/// Rule 3 helper: parses the tail of a single-word Oxford band series such as
/// `"Wind & Fire"`, `"Nash & Young"`, `"Sweat & Tears"`, `"Stock & Barrel"`,
/// `"Wind and Fire"`, or `"Stills & the Band"`, returning `(left, right)` on match.
fn split_single_word_ampersand_tail(piece: &str) -> Option<(String, String)> {
    if let Some((l, r)) = piece.split_once('&') {
        let left = l.trim();
        let right = r.trim();
        if is_single_word(left) && is_series_right_operand(right) {
            return Some((left.to_string(), right.to_string()));
        }
        return None;
    }
    let words: Vec<&str> = piece.split_whitespace().collect();
    if let Some(pos) = words.iter().position(|w| w.eq_ignore_ascii_case("and")) {
        if pos > 0 && pos + 1 < words.len() {
            let left = words[..pos].join(" ");
            let right = words[pos + 1..].join(" ");
            if is_single_word(&left) && is_series_right_operand(&right) {
                return Some((left, right));
            }
        }
    }
    None
}

fn is_known_solo(token: &str, known_solo_lower: &HashSet<String>) -> bool {
    !known_solo_lower.is_empty() && known_solo_lower.contains(&token.trim().to_lowercase())
}

fn is_series_right_operand(right: &str) -> bool {
    if right.is_empty() || right.contains('&') || right.contains('/') {
        return false;
    }
    let words: Vec<&str> = right.split_whitespace().collect();
    match words.as_slice() {
        [w] => !w.is_empty(),
        [article, w] => article.eq_ignore_ascii_case("the") && !w.is_empty(),
        _ => false,
    }
}

/// Applies Rules 2, 3, and 4 on comma-separated pieces within a hard-delimited segment,
/// consulting `known_solo_lower` so collaborations between known solo artists in the library
/// (e.g. `"Drake, The Weeknd"` or `"Adele, Sia & Zayn"`) split cleanly instead of merging.
fn split_comma_smart(segment: &str, known_solo_lower: &HashSet<String>) -> Vec<String> {
    let pieces: Vec<&str> = segment
        .split(',')
        .map(str::trim)
        .filter(|p| !p.is_empty())
        .collect();
    if pieces.len() <= 1 {
        return pieces.into_iter().map(str::to_string).collect();
    }

    let mut merged: Vec<String> = Vec::with_capacity(pieces.len());
    let mut i = 0usize;
    while i < pieces.len() {
        let piece = pieces[i];

        // Rule 2a: Explicit name suffixes (", Jr.", ", Sr.", ", Inc.", ", Ltd.", ", II", ", The")
        // checked BEFORE Rule 3 so "Sammy Davis, Jr., Frank & Dean" keeps "Jr." attached to
        // "Sammy Davis" rather than starting a band series.
        if !merged.is_empty() && COMMA_SUFFIX_REGEX.is_match(piece) {
            if let Some(last) = merged.last_mut() {
                last.push_str(", ");
                last.push_str(piece);
            }
            i += 1;
            continue;
        }

        // Rule 3: Single-word Oxford '&' / 'and' band series starting at segment index 0
        // (e.g. "Earth, Wind & Fire", "Crosby, Stills, Nash & Young", "Lock, Stock & Barrel").
        // Restricting to `i == 0` prevents mid-list collabs like "Bruno Mars, Adele, Sia & Zayn"
        // from merging, and checking `known_solo_lower` splits "Adele, Sia & Zayn" whenever any
        // constituent is credited solo in the user's library.
        if i == 0 && is_single_word(piece) && !is_known_solo(piece, known_solo_lower) && i + 1 < pieces.len() {
            let mut j = i + 1;
            let mut series_end = None;
            while j < pieces.len() {
                if COMMA_SUFFIX_REGEX.is_match(pieces[j]) {
                    break;
                }
                if let Some((left, right)) = split_single_word_ampersand_tail(pieces[j]) {
                    let tail_has_solo = is_known_solo(&left, known_solo_lower)
                        || is_known_solo(&right, known_solo_lower)
                        || is_known_solo(pieces[j], known_solo_lower);
                    if !tail_has_solo {
                        series_end = Some(j);
                    }
                    break;
                }
                if !is_single_word(pieces[j]) || is_known_solo(pieces[j], known_solo_lower) {
                    break;
                }
                j += 1;
            }
            if let Some(end_idx) = series_end {
                merged.push(pieces[i..=end_idx].join(", "));
                i = end_idx + 1;
                continue;
            }
        }

        // Rule 2b: Single-word subject + leading "The <Epithet>" (e.g. "Tyler, The Creator",
        // "Alex, The Astronaut"). Multi-word subjects ("Bruno Mars, The Weeknd") and collaborations
        // where either side is a known solo artist in the library ("Drake, The Weeknd") still split.
        if let Some(last) = merged.last_mut() {
            if is_single_word(last)
                && is_leading_the_epithet(piece)
                && !is_known_solo(last, known_solo_lower)
                && !is_known_solo(piece, known_solo_lower)
            {
                last.push_str(", ");
                last.push_str(piece);
                i += 1;
                continue;
            }
        }

        // Rule 4: Reduplicated / echo names (e.g. "Now, Now", "Talk, Talk", "Echo, Echo").
        // Skip when the word is a known solo artist so duplicate credits ("Adele, Adele") dedupe.
        if let Some(last) = merged.last_mut() {
            if is_single_word(last)
                && is_single_word(piece)
                && last.as_str() == piece
                && !is_known_solo(piece, known_solo_lower)
            {
                last.push_str(", ");
                last.push_str(piece);
                i += 1;
                continue;
            }
        }

        merged.push(piece.to_string());
        i += 1;
    }
    merged
}

fn emit_token(
    token: &str,
    placeholders: &[String],
    seen_lower: &mut HashSet<String>,
    result: &mut Vec<String>,
) {
    let trim_chars: &[char] = &[
        ',', ';', '|', '/', '&', '-', '\u{3001}', '\u{FF0C}', '\u{FF1B}', '\u{FF0F}',
    ];
    let restored = restore_placeholders(token, placeholders);
    let trimmed = restored.trim().trim_matches(trim_chars).trim();
    let final_s = trim_unbalanced_brackets(trimmed);
    if final_s.is_empty() {
        return;
    }
    if seen_lower.insert(final_s.to_lowercase()) {
        result.push(final_s.to_string());
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn generic_structural_rules_protect_classic_and_unlisted_artists() {
        // Rule 1: tight initialism/acronym slashes (classic + unlisted invented names)
        assert_eq!(split_artists("AC/DC; K/DA", &[], &[]), vec!["AC/DC", "K/DA"]);
        assert_eq!(split_artists("AC/DC/Metallica", &[], &[]), vec!["AC/DC", "Metallica"]);
        assert_eq!(split_artists("AC/DC,Metallica", &[], &[]), vec!["AC/DC", "Metallica"]);
        assert_eq!(
            split_artists("Earth, Wind & Fire/Chicago", &[], &[]),
            vec!["Earth, Wind & Fire", "Chicago"]
        );
        assert_eq!(
            split_artists("Sammy Davis, Jr., Frank & Dean", &[], &[]),
            vec!["Sammy Davis, Jr.", "Frank & Dean"]
        );
        assert_eq!(
            split_artists("Sammy, Jr., Frank & Dean", &[], &[]),
            vec!["Sammy, Jr.", "Frank & Dean"]
        );
        assert_eq!(
            split_artists("Bruno Mars, Adele, Sia & Zayn", &[], &[]),
            vec!["Bruno Mars", "Adele", "Sia & Zayn"]
        );
        // Protected multi-word names (masked as placeholders) must never count as single words
        // for Rules 2b, 3, or 4.
        assert_eq!(
            split_artists(
                "Simon & Garfunkel, Sia & Zayn",
                &["Simon & Garfunkel".to_string()],
                &[]
            ),
            vec!["Simon & Garfunkel", "Sia & Zayn"]
        );
        assert_eq!(
            split_artists(
                "Simon & Garfunkel, The Weeknd",
                &["Simon & Garfunkel".to_string()],
                &[]
            ),
            vec!["Simon & Garfunkel", "The Weeknd"]
        );
        // Known solo artists from library disambiguate Rules 2b, 3, and 4 cleanly.
        assert_eq!(
            split_artists(
                "Drake, The Weeknd",
                &[],
                &["Drake".to_string(), "The Weeknd".to_string()]
            ),
            vec!["Drake", "The Weeknd"]
        );
        assert_eq!(
            split_artists("Adele, Sia & Zayn", &[], &["Adele".to_string()]),
            vec!["Adele", "Sia & Zayn"]
        );
        assert_eq!(
            split_artists("Adele, Adele", &[], &["Adele".to_string()]),
            vec!["Adele"]
        );
        assert_eq!(split_artists("M/A/R/R/S", &[], &[]), vec!["M/A/R/R/S"]);
        assert_eq!(split_artists("KO/DA, X/Y", &[], &[]), vec!["KO/DA", "X/Y"]);
        assert_eq!(split_artists("24/7, N/A", &[], &[]), vec!["24/7", "N/A"]);
        assert_eq!(
            split_artists("Bruno Mars/Lady Gaga", &[], &[]),
            vec!["Bruno Mars", "Lady Gaga"]
        );
        assert_eq!(split_artists("IU/SUGA", &[], &[]), vec!["IU", "SUGA"]);
        assert_eq!(
            split_artists("Aimer / SawanoHiroyuki[nZk]", &[], &[]),
            vec!["Aimer", "SawanoHiroyuki[nZk]"]
        );

        // Rule 2: suffixes and single-word + leading "The " epithets
        assert_eq!(
            split_artists("Tyler, The Creator feat. Kali Uchis", &[], &[]),
            vec!["Tyler, The Creator", "Kali Uchis"]
        );
        assert_eq!(
            split_artists("Tyler, The Creator, Playboi Carti", &[], &[]),
            vec!["Tyler, The Creator", "Playboi Carti"]
        );
        assert_eq!(
            split_artists("Alex, The Astronaut, Guest Star", &[], &[]),
            vec!["Alex, The Astronaut", "Guest Star"]
        );
        assert_eq!(
            split_artists("Sammy Davis, Jr., Frank Sinatra", &[], &[]),
            vec!["Sammy Davis, Jr.", "Frank Sinatra"]
        );
        // Multi-word artists before "The ..." must still split cleanly!
        assert_eq!(
            split_artists("Bruno Mars, The Weeknd", &[], &[]),
            vec!["Bruno Mars", "The Weeknd"]
        );
        assert_eq!(
            split_artists("Daft Punk, The Weeknd", &[], &[]),
            vec!["Daft Punk", "The Weeknd"]
        );

        // Rule 3: single-word Oxford '&' / 'and' band series (classic + unlisted)
        assert_eq!(
            split_artists("Earth, Wind & Fire", &[], &[]),
            vec!["Earth, Wind & Fire"]
        );
        assert_eq!(
            split_artists("Crosby, Stills, Nash & Young", &[], &[]),
            vec!["Crosby, Stills, Nash & Young"]
        );
        assert_eq!(
            split_artists("Lock, Stock & Barrel, Guest", &[], &[]),
            vec!["Lock, Stock & Barrel", "Guest"]
        );
        // Multi-word solo collabs with '&' must still split!
        assert_eq!(
            split_artists("Bruno Mars, Cardi B & Anderson .Paak", &[], &[]),
            vec!["Bruno Mars", "Cardi B & Anderson .Paak"]
        );
        assert_eq!(
            split_artists("Drake, Future & Young Thug", &[], &[]),
            vec!["Drake", "Future & Young Thug"]
        );

        // Rule 4: reduplicated / echo names
        assert_eq!(split_artists("Now, Now", &[], &[]), vec!["Now, Now"]);
        assert_eq!(split_artists("Echo, Echo, Guest", &[], &[]), vec!["Echo, Echo", "Guest"]);
        assert_eq!(split_artists("TWICE; twice", &[], &[]), vec!["TWICE"]);

        // CJK + library-learned names
        assert_eq!(
            split_artists("YOASOBI、Ayase", &[], &[]),
            vec!["YOASOBI", "Ayase"]
        );
        assert_eq!(
            split_artists(
                "Black Country, New Road, Guest",
                &["Black Country, New Road".to_string()],
                &[]
            ),
            vec!["Black Country, New Road", "Guest"]
        );
    }

    #[test]
    fn genre_splitter_preserves_tight_slash_compounds() {
        assert_eq!(
            split_genres("R&B/Soul; Hip-Hop/Rap, Electronic"),
            vec!["R&B/Soul", "Hip-Hop/Rap", "Electronic"]
        );
    }
}
