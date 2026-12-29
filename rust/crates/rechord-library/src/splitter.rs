use std::collections::HashSet;
use std::sync::LazyLock;

use regex::Regex;

const BUILT_IN_ATOMIC_ARTISTS: &[&str] = &[
    "Crosby, Stills, Nash & Young",
    "Crosby, Stills & Nash",
    "Tyler, The Creator",
    "Earth, Wind & Fire",
    "Blood, Sweat & Tears",
    "Emerson, Lake & Palmer",
    "Peter, Paul & Mary",
    "Black Country, New Road",
    "Daryl Hall & John Oates",
    "Booker T. & the M.G.'s",
    "Sly & the Family Stone",
    "Tom Petty and the Heartbreakers",
    "Huey Lewis & the News",
    "Gladys Knight & the Pips",
    "Bob Marley & the Wailers",
    "King Gizzard & the Lizard Wizard",
    "Nick Cave & the Bad Seeds",
    "Me First and the Gimme Gimmes",
    "KC and the Sunshine Band",
    "Florence + The Machine",
    "Florence and the Machine",
    "The Mamas & the Papas",
    "Hootie & the Blowfish",
    "Siouxsie and the Banshees",
    "Echo & the Bunnymen",
    "Simon & Garfunkel",
    "Kool & The Gang",
    "Mike + The Mechanics",
    "Tears for Fears",
    "Mumford & Sons",
    "Belle and Sebastian",
    "Above & Beyond",
    "Chase & Status",
    "Hall & Oates",
    "Iron & Wine",
    "Tegan and Sara",
    "Portugal. The Man",
    "Now, Now",
    "Yoko Shimomura, ACE",
    "M/A/R/R/S",
    "AC/DC",
    "D/A/D",
    "K/DA",
    "B/W",
    "P/A",
    "24/7",
    "9/11",
    "N/A",
];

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

pub fn split_artists(raw: &str, library_protected: &[String]) -> Vec<String> {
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

    let mut placeholders: Vec<String> = Vec::new();
    let mut masked = trimmed.to_string();

    let mut candidates: Vec<&str> = Vec::new();
    for &name in BUILT_IN_ATOMIC_ARTISTS {
        if contains_ignore_case(&masked, name) {
            candidates.push(name);
        }
    }
    for name in library_protected {
        if !name.is_empty() && contains_ignore_case(&masked, name) {
            candidates.push(name.as_str());
        }
    }
    candidates.sort_by_key(|a| std::cmp::Reverse(a.len()));

    for atomic in candidates {
        masked = mask_atomic_at_boundary(&masked, atomic, &mut placeholders);
    }

    let mut result = Vec::new();
    let mut seen_lower = HashSet::new();

    for raw_part in HARD_DELIM_REGEX.split(&masked) {
        let cleaned_part = trim_unbalanced_brackets(raw_part);
        if cleaned_part.is_empty() {
            continue;
        }
        for slash_part in cleaned_part.split('/') {
            let seg = slash_part.trim();
            if seg.is_empty() {
                continue;
            }
            if !seg.contains(',') {
                emit_token(seg, &placeholders, &mut seen_lower, &mut result);
            } else {
                for tok in split_comma_respecting_suffixes(seg) {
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

fn split_comma_respecting_suffixes(segment: &str) -> Vec<String> {
    let mut merged: Vec<String> = Vec::new();
    for piece in segment.split(',') {
        let t = piece.trim();
        if t.is_empty() {
            continue;
        }
        if !merged.is_empty() && COMMA_SUFFIX_REGEX.is_match(t) {
            if let Some(last) = merged.last_mut() {
                last.push_str(", ");
                last.push_str(t);
            }
        } else {
            merged.push(t.to_string());
        }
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
    fn protects_atomic_artists_and_splits_collaborations() {
        assert_eq!(
            split_artists("Tyler, The Creator feat. Kali Uchis", &[]),
            vec!["Tyler, The Creator", "Kali Uchis"]
        );
        assert_eq!(split_artists("AC/DC; K/DA", &[]), vec!["AC/DC", "K/DA"]);
        assert_eq!(
            split_artists("Sammy Davis, Jr., Frank Sinatra", &[]),
            vec!["Sammy Davis, Jr.", "Frank Sinatra"]
        );
        assert_eq!(
            split_artists("YOASOBI、Ayase", &[]),
            vec!["YOASOBI", "Ayase"]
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
