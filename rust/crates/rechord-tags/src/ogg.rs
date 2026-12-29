use std::io::{Read, Write};

use crate::flac::{
    encode_flac_picture, encode_vorbis_comments, merge_vorbis_comments, parse_vorbis_comment_map,
    parse_vorbis_comments_preserving,
};
use crate::util::{
    base64_encode, copy_to_end, ogg_crc32, parse_number, parse_replay_gain_db,
    parse_replay_gain_peak, parse_vorbis_release_date, parse_vorbis_year, parse_year,
    read_exact_arr, read_exact_vec, MAX_METADATA_BYTES,
};
use crate::{EditableTags, ExtraTagPayload, FastTags};

const VORBIS_ID: &[u8] = b"\x01vorbis";
const VORBIS_COMMENT: &[u8] = b"\x03vorbis";
const OPUS_HEAD: &[u8] = b"OpusHead";
const OPUS_TAGS: &[u8] = b"OpusTags";

#[derive(Clone)]
struct OggPage {
    header_type: u8,
    granule: i64,
    serial: i32,
    sequence: i32,
    segments: Vec<u8>,
    payload: Vec<u8>,
}

fn read_page_with_first_byte<R: Read>(input: &mut R, first_byte: u8) -> Option<OggPage> {
    let rest: [u8; 26] = read_exact_arr(input)?;
    let mut hdr = [0u8; 27];
    hdr[0] = first_byte;
    hdr[1..].copy_from_slice(&rest);
    if &hdr[0..4] != b"OggS" || hdr[4] != 0 {
        return None;
    }
    let header_type = hdr[5];
    let granule = i64::from_le_bytes(hdr[6..14].try_into().unwrap());
    let serial = i32::from_le_bytes(hdr[14..18].try_into().unwrap());
    let sequence = i32::from_le_bytes(hdr[18..22].try_into().unwrap());
    let seg_count = hdr[26] as usize;
    let segments = read_exact_vec(input, seg_count)?;
    let payload_len: usize = segments.iter().map(|&s| s as usize).sum();
    let payload = read_exact_vec(input, payload_len)?;
    Some(OggPage {
        header_type,
        granule,
        serial,
        sequence,
        segments,
        payload,
    })
}

fn read_page<R: Read>(input: &mut R) -> Option<OggPage> {
    let mut first = [0u8; 1];
    match input.read(&mut first) {
        Ok(1) => read_page_with_first_byte(input, first[0]),
        _ => None,
    }
}

fn write_page<W: Write>(output: &mut W, page: &OggPage) -> bool {
    let mut raw = vec![0u8; 27 + page.segments.len() + page.payload.len()];
    raw[0..4].copy_from_slice(b"OggS");
    raw[4] = 0;
    raw[5] = page.header_type;
    raw[6..14].copy_from_slice(&page.granule.to_le_bytes());
    raw[14..18].copy_from_slice(&page.serial.to_le_bytes());
    raw[18..22].copy_from_slice(&page.sequence.to_le_bytes());
    // CRC bytes 22..26 stay 0 while computing CRC.
    raw[26] = page.segments.len() as u8;
    let seg_end = 27 + page.segments.len();
    raw[27..seg_end].copy_from_slice(&page.segments);
    raw[seg_end..].copy_from_slice(&page.payload);
    let crc = ogg_crc32(&raw);
    raw[22..26].copy_from_slice(&crc.to_le_bytes());
    output.write_all(&raw).is_ok()
}

pub fn read_ogg_reader<R: Read>(reader: &mut R) -> Option<FastTags> {
    let page0 = read_page(reader)?;
    let is_opus = page0.payload.starts_with(OPUS_HEAD);
    let is_vorbis = !is_opus && page0.payload.starts_with(VORBIS_ID);
    if !is_opus && !is_vorbis {
        return None;
    }

    let mut sample_rate_hz: Option<i32> = None;
    let mut channels: Option<i32> = None;
    if is_opus && page0.payload.len() >= 16 {
        let ch = page0.payload[9] as i32;
        if (1..=16).contains(&ch) {
            channels = Some(ch);
        }
        sample_rate_hz = Some(48_000);
    } else if is_vorbis && page0.payload.len() >= 16 {
        let ch = page0.payload[11] as i32;
        let sr = i32::from_le_bytes(page0.payload[12..16].try_into().unwrap());
        if (1..=16).contains(&ch) {
            channels = Some(ch);
        }
        if (8_000..=768_000).contains(&sr) {
            sample_rate_hz = Some(sr);
        }
    }

    let mut packet: Vec<u8> = Vec::new();
    let mut done = false;
    let mut pages_read = 0usize;
    while !done && pages_read < 512 {
        pages_read += 1;
        let Some(page) = read_page(reader) else {
            break;
        };
        let mut off = 0usize;
        for &s in &page.segments {
            let len = s as usize;
            if off + len > page.payload.len() {
                return None;
            }
            if packet.len() + len > MAX_METADATA_BYTES {
                return None;
            }
            if len > 0 {
                packet.extend_from_slice(&page.payload[off..off + len]);
            }
            off += len;
            if len < 255 {
                done = true;
                break;
            }
        }
    }

    let comment_offset = if is_opus && packet.starts_with(OPUS_TAGS) {
        Some(OPUS_TAGS.len())
    } else if is_vorbis && packet.starts_with(VORBIS_COMMENT) {
        Some(VORBIS_COMMENT.len())
    } else {
        None
    };

    let has_comments = comment_offset.is_some_and(|off| off + 8 <= packet.len());
    let comments = if let Some(off) = comment_offset.filter(|&o| o + 8 <= packet.len()) {
        parse_vorbis_comment_map(&packet[off..])
    } else {
        std::collections::HashMap::new()
    };

    if !has_comments && sample_rate_hz.is_none() {
        return None;
    }

    let r128_track = comments
        .get("R128_TRACK_GAIN")
        .and_then(|v| v.trim().parse::<i32>().ok())
        .map(|v| (v as f32) / 256.0 + 5.0);
    let r128_album = comments
        .get("R128_ALBUM_GAIN")
        .and_then(|v| v.trim().parse::<i32>().ok())
        .map(|v| (v as f32) / 256.0 + 5.0);

    let title = comments.get("TITLE").cloned();
    let artist = comments.get("ARTIST").cloned();
    let album = comments.get("ALBUM").cloned();
    let album_artist = comments
        .get("ALBUMARTIST")
        .or_else(|| comments.get("ALBUM ARTIST"))
        .cloned();
    let title_sort = comments.get("TITLESORT").cloned();
    let artist_sort = comments.get("ARTISTSORT").cloned();
    let album_sort = comments.get("ALBUMSORT").cloned();
    let album_artist_sort = comments
        .get("ALBUMARTISTSORT")
        .or_else(|| comments.get("ALBUM ARTIST SORT"))
        .cloned();
    let track_number = parse_number(
        comments
            .get("TRACKNUMBER")
            .or_else(|| comments.get("TRACK"))
            .map(String::as_str),
    );
    let disc_number = parse_number(
        comments
            .get("DISCNUMBER")
            .or_else(|| comments.get("DISC"))
            .map(String::as_str),
    );
    let genre = comments.get("GENRE").cloned();
    let release_date = parse_vorbis_release_date(&comments);
    let year = parse_vorbis_year(&comments).or_else(|| parse_year(release_date.as_deref()));
    let rg_track = parse_replay_gain_db(comments.get("REPLAYGAIN_TRACK_GAIN").map(String::as_str))
        .or(r128_track);
    let rg_album = parse_replay_gain_db(comments.get("REPLAYGAIN_ALBUM_GAIN").map(String::as_str))
        .or(r128_album);
    let rg_track_peak =
        parse_replay_gain_peak(comments.get("REPLAYGAIN_TRACK_PEAK").map(String::as_str));
    let rg_album_peak =
        parse_replay_gain_peak(comments.get("REPLAYGAIN_ALBUM_PEAK").map(String::as_str));

    let has_parsed_tag = title.is_some()
        || artist.is_some()
        || album.is_some()
        || album_artist.is_some()
        || title_sort.is_some()
        || artist_sort.is_some()
        || album_sort.is_some()
        || album_artist_sort.is_some()
        || track_number.is_some()
        || disc_number.is_some()
        || genre.is_some()
        || year.is_some()
        || rg_track.is_some()
        || rg_album.is_some()
        || rg_track_peak.is_some()
        || rg_album_peak.is_some();

    Some(FastTags {
        title,
        artist,
        album,
        album_artist,
        title_sort,
        artist_sort,
        album_sort,
        album_artist_sort,
        track_number,
        disc_number,
        sample_rate_hz,
        channels,
        genre,
        year,
        release_date,
        replay_gain_track_db: rg_track,
        replay_gain_album_db: rg_album,
        replay_gain_track_peak: rg_track_peak,
        replay_gain_album_peak: rg_album_peak,
        has_metadata_block: has_parsed_tag,
        ..Default::default()
    })
}

fn merge_ogg_cover_comments(
    comments: Vec<(String, String)>,
    extras: &ExtraTagPayload,
) -> Vec<(String, String)> {
    let cover = extras.cover_art.as_ref().filter(|c| !c.bytes.is_empty());
    if !extras.replace_cover && cover.is_none() {
        return comments;
    }
    let mut filtered: Vec<(String, String)> = comments
        .into_iter()
        .filter(|(k, _)| !k.eq_ignore_ascii_case("METADATA_BLOCK_PICTURE"))
        .collect();
    if let Some(c) = cover {
        let b64 = base64_encode(&encode_flac_picture(c));
        filtered.push(("METADATA_BLOCK_PICTURE".to_string(), b64));
    }
    filtered
}

fn emit_packet_pages<W: Write>(
    output: &mut W,
    packet: &[u8],
    serial: i32,
    start_seq: i32,
    granule: i64,
    is_eos: bool,
) -> Option<i32> {
    let full_segs = packet.len() / 255;
    let rem = (packet.len() % 255) as u8;
    let mut all_segs = vec![255u8; full_segs + 1];
    all_segs[full_segs] = rem;

    let mut seq = start_seq;
    let mut seg_idx = 0usize;
    let mut byte_off = 0usize;
    while seg_idx < all_segs.len() {
        let count = 255.min(all_segs.len() - seg_idx);
        let is_first = seg_idx == 0;
        let is_last = seg_idx + count == all_segs.len();
        let page_segs = all_segs[seg_idx..seg_idx + count].to_vec();
        let page_len: usize = page_segs.iter().map(|&b| b as usize).sum();
        let page_payload = packet[byte_off..byte_off + page_len].to_vec();
        let mut flags = if is_first { 0x00u8 } else { 0x01u8 };
        if is_last && is_eos {
            flags |= 0x04;
        }
        let page_granule = if is_last { granule } else { -1i64 };
        let page = OggPage {
            header_type: flags,
            granule: page_granule,
            serial,
            sequence: seq,
            segments: page_segs,
            payload: page_payload,
        };
        if !write_page(output, &page) {
            return None;
        }
        seq = seq.wrapping_add(1);
        seg_idx += count;
        byte_off += page_len;
    }
    Some(seq)
}

pub fn rewrite_ogg_stream<R: Read, W: Write>(
    input: &mut R,
    output: &mut W,
    tags: Option<&EditableTags>,
    extras: &ExtraTagPayload,
) -> bool {
    let Some(page0) = read_page(input) else {
        return false;
    };
    if (page0.header_type & 0x02) == 0 {
        return false;
    }
    let is_opus = page0.payload.starts_with(OPUS_HEAD);
    let is_vorbis = !is_opus && page0.payload.starts_with(VORBIS_ID);
    if !is_opus && !is_vorbis {
        return false;
    }
    let serial = page0.serial;

    let mut header_pages: Vec<OggPage> = Vec::new();
    let mut packets: Vec<Vec<u8>> = Vec::new();
    let mut current_packet: Vec<u8> = Vec::new();
    let mut total_header_bytes = 0usize;
    let mut comment_finished = false;

    loop {
        let Some(page) = read_page(input) else {
            return false;
        };
        if page.serial != serial {
            return false;
        }
        total_header_bytes = total_header_bytes.saturating_add(page.payload.len());
        if total_header_bytes > MAX_METADATA_BYTES {
            return false;
        }
        let mut off = 0usize;
        for &seg_byte in &page.segments {
            let seg_len = seg_byte as usize;
            if off + seg_len > page.payload.len() {
                return false;
            }
            if seg_len > 0 {
                current_packet.extend_from_slice(&page.payload[off..off + seg_len]);
            }
            off += seg_len;
            if seg_len < 255 {
                packets.push(std::mem::take(&mut current_packet));
                if !comment_finished {
                    comment_finished = true;
                }
            }
        }
        header_pages.push(page);
        if comment_finished && current_packet.is_empty() {
            break;
        }
    }
    if packets.is_empty() {
        return false;
    }

    let comment_packet = &packets[0];
    let new_comment_packet = if is_opus {
        if !comment_packet.starts_with(OPUS_TAGS) {
            return false;
        }
        let mut existing = Vec::new();
        let vendor =
            parse_vorbis_comments_preserving(&comment_packet[OPUS_TAGS.len()..], &mut existing)
                .unwrap_or_else(|| "ReChord".to_string());
        let merged =
            merge_ogg_cover_comments(merge_vorbis_comments(&existing, tags, extras), extras);
        let encoded = encode_vorbis_comments(&vendor, &merged);
        let mut pkt = Vec::with_capacity(OPUS_TAGS.len() + encoded.len());
        pkt.extend_from_slice(OPUS_TAGS);
        pkt.extend_from_slice(&encoded);
        pkt
    } else {
        if !comment_packet.starts_with(VORBIS_COMMENT) {
            return false;
        }
        let mut existing = Vec::new();
        let vendor = parse_vorbis_comments_preserving(
            &comment_packet[VORBIS_COMMENT.len()..],
            &mut existing,
        )
        .unwrap_or_else(|| "ReChord".to_string());
        let merged =
            merge_ogg_cover_comments(merge_vorbis_comments(&existing, tags, extras), extras);
        let encoded = encode_vorbis_comments(&vendor, &merged);
        let mut pkt = Vec::with_capacity(VORBIS_COMMENT.len() + encoded.len() + 1);
        pkt.extend_from_slice(VORBIS_COMMENT);
        pkt.extend_from_slice(&encoded);
        pkt.push(0x01); // Vorbis framing bit
        pkt
    };

    if !write_page(output, &page0) {
        return false;
    }

    let last_header = header_pages.last().unwrap();
    let last_header_granule = last_header.granule;
    let last_header_eos = (last_header.header_type & 0x04) != 0;
    let trailing_packets = &packets[1..];

    let Some(mut next_seq) = emit_packet_pages(
        output,
        &new_comment_packet,
        serial,
        1,
        if trailing_packets.is_empty() {
            last_header_granule
        } else {
            0
        },
        trailing_packets.is_empty() && last_header_eos,
    ) else {
        return false;
    };

    for (i, pkt) in trailing_packets.iter().enumerate() {
        let is_last = i + 1 == trailing_packets.len();
        let Some(seq) = emit_packet_pages(
            output,
            pkt,
            serial,
            next_seq,
            if is_last { last_header_granule } else { 0 },
            is_last && last_header_eos,
        ) else {
            return false;
        };
        next_seq = seq;
    }

    let old_next_seq = last_header.sequence.wrapping_add(1);
    let seq_delta = next_seq.wrapping_sub(old_next_seq);

    if seq_delta == 0 {
        if !copy_to_end(input, output) {
            return false;
        }
    } else {
        loop {
            let mut first = [0u8; 1];
            match input.read(&mut first) {
                Ok(0) => break,
                Ok(1) => {
                    let Some(mut page) = read_page_with_first_byte(input, first[0]) else {
                        return false;
                    };
                    if page.serial == serial {
                        page.sequence = page.sequence.wrapping_add(seq_delta);
                    }
                    if !write_page(output, &page) {
                        return false;
                    }
                }
                _ => return false,
            }
        }
    }
    output.flush().is_ok()
}

