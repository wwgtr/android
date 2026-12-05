//! Bounded static deobfuscation and constant-decoding primitives shared across
//! Python, JavaScript, DEX, and Python bytecode analyzers. Never executes input code.

use base64::{
    engine::general_purpose::{STANDARD, STANDARD_NO_PAD, URL_SAFE, URL_SAFE_NO_PAD},
    Engine as _,
};
use std::io::Read;

pub(crate) const MAX_DECODE_INPUT: usize = 512 * 1024;
pub(crate) const MAX_DECODE_OUTPUT: usize = 2 * 1024 * 1024;
pub(crate) const MAX_CHAIN_DEPTH: usize = 6;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum CompressionKind {
    Zlib,
    RawDeflate,
    Gzip,
    Bzip2,
    Xz,
}

#[derive(Debug, Clone)]
pub(crate) struct DeobfuscateResult {
    pub bytes: Vec<u8>,
    pub layers: Vec<&'static str>,
    pub hit_budget: bool,
    pub trailing_data: bool,
    pub unverified_opaque: bool,
}

pub(crate) fn decode_base64(input: &[u8]) -> Option<Vec<u8>> {
    if input.len() > MAX_DECODE_INPUT * 2 {
        return None;
    }
    let clean: Vec<u8> = input
        .iter()
        .copied()
        .filter(|b| !b.is_ascii_whitespace())
        .collect();
    if clean.len() < 4
        || clean.len() > MAX_DECODE_INPUT
        || !clean
            .iter()
            .all(|x| x.is_ascii_alphanumeric() || b"+/=_-".contains(x))
    {
        return None;
    }
    [&STANDARD, &STANDARD_NO_PAD, &URL_SAFE, &URL_SAFE_NO_PAD]
        .iter()
        .find_map(|engine| engine.decode(&clean).ok())
        .filter(|out| out.len() <= MAX_DECODE_OUTPUT)
}

pub(crate) fn decode_base32(input: &[u8]) -> Option<Vec<u8>> {
    let clean: Vec<u8> = input
        .iter()
        .copied()
        .filter(|b| !b.is_ascii_whitespace())
        .collect();
    if clean.len() < 8 || clean.len() > MAX_DECODE_INPUT || !clean.len().is_multiple_of(8) {
        return None;
    }
    let mut out = Vec::with_capacity((clean.len() * 5) / 8);
    for chunk in clean.as_chunks::<8>().0 {
        let mut buf = 0u64;
        let mut pad = 0usize;
        for (i, &c) in chunk.iter().enumerate() {
            let v = match c {
                b'A'..=b'Z' => c - b'A',
                b'a'..=b'z' => c - b'a',
                b'2'..=b'7' => c - b'2' + 26,
                b'=' => {
                    pad += 1;
                    0
                }
                _ => return None,
            };
            if pad > 0 && c != b'=' {
                return None;
            }
            if c == b'=' && i < 2 {
                return None;
            }
            buf = (buf << 5) | u64::from(v);
        }
        let valid_bytes = match pad {
            0 => 5,
            1 => 4,
            3 => 3,
            4 => 2,
            6 => 1,
            _ => return None,
        };
        for shift in (0..valid_bytes).rev() {
            out.push(((buf >> (8 * (4 - (valid_bytes - 1 - shift)))) & 0xff) as u8);
        }
    }
    (out.len() <= MAX_DECODE_OUTPUT).then_some(out)
}

const B85_ALPHABET: &[u8; 85] =
    b"0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz!#$%&()*+-;<=>?@^_`{|}~";

pub(crate) fn decode_base85(input: &[u8]) -> Option<Vec<u8>> {
    let clean: Vec<u8> = input
        .iter()
        .copied()
        .filter(|b| !b.is_ascii_whitespace())
        .collect();
    if clean.is_empty() || clean.len() > MAX_DECODE_INPUT {
        return None;
    }
    let mut table = [255u8; 256];
    for (i, &b) in B85_ALPHABET.iter().enumerate() {
        table[b as usize] = i as u8;
    }
    let mut out = Vec::with_capacity((clean.len() * 4) / 5 + 4);
    for chunk in clean.chunks(5) {
        let mut v: u64 = 0;
        for &b in chunk {
            let d = table[b as usize];
            if d == 255 {
                return None;
            }
            v = v * 85 + u64::from(d);
        }
        if chunk.len() == 5 {
            let val = u32::try_from(v).ok()?;
            out.extend_from_slice(&val.to_be_bytes());
        } else {
            let pad = 5 - chunk.len();
            for _ in 0..pad {
                v = v * 85 + 84;
            }
            let val = u32::try_from(v).ok()?;
            let bytes = val.to_be_bytes();
            out.extend_from_slice(&bytes[..chunk.len() - 1]);
        }
        if out.len() > MAX_DECODE_OUTPUT {
            return None;
        }
    }
    Some(out)
}

pub(crate) fn decode_hex(input: &[u8]) -> Option<Vec<u8>> {
    let clean: Vec<u8> = input
        .iter()
        .copied()
        .filter(|c| !c.is_ascii_whitespace())
        .collect();
    if clean.is_empty() || !clean.len().is_multiple_of(2) || clean.len() > MAX_DECODE_INPUT {
        return None;
    }
    clean
        .as_chunks::<2>()
        .0
        .iter()
        .map(|p| Some((p[0] as char).to_digit(16)? as u8 * 16 + (p[1] as char).to_digit(16)? as u8))
        .collect()
}

pub(crate) fn decode_url(input: &str) -> Option<String> {
    if input.len() > MAX_DECODE_INPUT {
        return None;
    }
    let bytes = input.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            let h1 = (bytes[i + 1] as char).to_digit(16)?;
            let h2 = (bytes[i + 2] as char).to_digit(16)?;
            out.push((h1 * 16 + h2) as u8);
            i += 3;
        } else {
            out.push(bytes[i]);
            i += 1;
        }
        if out.len() > MAX_DECODE_OUTPUT {
            return None;
        }
    }
    String::from_utf8(out).ok()
}

pub(crate) fn decode_rot13(input: &str) -> String {
    input
        .chars()
        .map(|c| match c {
            'a'..='m' | 'A'..='M' => ((c as u8) + 13) as char,
            'n'..='z' | 'N'..='Z' => ((c as u8) - 13) as char,
            _ => c,
        })
        .collect()
}

pub(crate) fn reverse_str(input: &str) -> String {
    input.chars().rev().collect()
}

/// Parse a Python or JavaScript string literal (including Python `b`/`r`/`u` prefixes
/// and triple-quoted strings, as well as JS `\u{...}` ES6 escapes and octal escapes).
pub(crate) fn parse_string_literal(raw: &str) -> Option<String> {
    if raw.len() < 2 || raw.len() > MAX_DECODE_OUTPUT {
        return None;
    }
    let mut prefix_len = 0usize;
    let mut is_raw = false;
    let mut is_bytes = false;
    for ch in raw.chars().take(2) {
        if matches!(ch, '\'' | '"') {
            break;
        }
        match ch.to_ascii_lowercase() {
            'r' => is_raw = true,
            'b' => is_bytes = true,
            'u' => {}
            'f' => return None, // f-strings with interpolations are handled by AST walker
            _ => return None,
        }
        prefix_len += ch.len_utf8();
    }
    let body = raw.get(prefix_len..)?;
    let quote = body.chars().next()?;
    if !matches!(quote, '\'' | '"') {
        return None;
    }
    let triple = [quote, quote, quote].iter().collect::<String>();
    let inner = if body.len() >= 6 && body.starts_with(&triple) && body.ends_with(&triple) {
        body.get(3..body.len() - 3)?
    } else if body.len() >= 2 && body.ends_with(quote) {
        body.get(1..body.len() - 1)?
    } else {
        return None;
    };
    if is_raw {
        return Some(inner.to_owned());
    }
    let mut out = String::with_capacity(inner.len());
    let mut it = inner.chars().peekable();
    while let Some(c) = it.next() {
        if c != '\\' {
            if is_bytes && !c.is_ascii() {
                return None;
            }
            out.push(c);
            continue;
        }
        match it.next()? {
            'n' => out.push('\n'),
            'r' => out.push('\r'),
            't' => out.push('\t'),
            '\\' => out.push('\\'),
            '\'' => out.push('\''),
            '"' => out.push('"'),
            'a' => out.push('\x07'),
            'b' => out.push('\x08'),
            'f' => out.push('\x0c'),
            'v' => out.push('\x0b'),
            '\n' => {}
            '\r' => {
                if it.peek() == Some(&'\n') {
                    it.next();
                }
            }
            'x' => {
                let mut n = 0u32;
                for _ in 0..2 {
                    n = n * 16 + it.next()?.to_digit(16)?;
                }
                if is_bytes {
                    out.push(n as u8 as char);
                } else {
                    out.push(char::from_u32(n)?);
                }
            }
            'u' if !is_bytes => {
                if it.peek() == Some(&'{') {
                    it.next();
                    let mut n = 0u32;
                    let mut digits = 0;
                    while let Some(&ch) = it.peek() {
                        if ch == '}' {
                            it.next();
                            break;
                        }
                        if digits >= 6 {
                            return None;
                        }
                        n = n.checked_mul(16)?.checked_add(it.next()?.to_digit(16)?)?;
                        digits += 1;
                    }
                    if digits == 0 {
                        return None;
                    }
                    out.push(char::from_u32(n)?);
                } else {
                    let mut n = 0u32;
                    for _ in 0..4 {
                        n = n * 16 + it.next()?.to_digit(16)?;
                    }
                    out.push(char::from_u32(n)?);
                }
            }
            'U' if !is_bytes => {
                let mut n = 0u32;
                for _ in 0..8 {
                    n = n * 16 + it.next()?.to_digit(16)?;
                }
                out.push(char::from_u32(n)?);
            }
            d @ '0'..='7' => {
                let mut n = d.to_digit(8)?;
                for _ in 0..2 {
                    if let Some(&nx) = it.peek() {
                        if ('0'..='7').contains(&nx) {
                            n = n * 8 + it.next()?.to_digit(8)?;
                            continue;
                        }
                    }
                    break;
                }
                out.push(char::from_u32(n)?);
            }
            other => {
                // Unknown escape in Python behaves as literal `\other`
                out.push('\\');
                out.push(other);
            }
        }
    }
    Some(out)
}

pub(crate) fn is_zlib_header(b: &[u8]) -> bool {
    b.len() > 2
        && b[0] & 15 == 8
        && b[0] >> 4 <= 7
        && u16::from_be_bytes([b[0], b[1]]).is_multiple_of(31)
}

pub(crate) fn zlib_stream(b: &[u8], limit: usize) -> Result<(Vec<u8>, usize), &'static str> {
    deflate_stream(b, limit, true)
}

pub(crate) fn deflate_stream(
    b: &[u8],
    limit: usize,
    zlib_header: bool,
) -> Result<(Vec<u8>, usize), &'static str> {
    use flate2::{Decompress, FlushDecompress, Status};
    let mut decoder = Decompress::new(zlib_header);
    let mut out = Vec::new();
    let mut chunk = [0u8; 8192];
    loop {
        let input = decoder.total_in() as usize;
        let before = decoder.total_out() as usize;
        let available = (limit.saturating_sub(out.len()) + 1).min(chunk.len());
        let status = decoder
            .decompress(&b[input..], &mut chunk[..available], FlushDecompress::None)
            .map_err(|_| "invalid_zlib_stream")?;
        let used = decoder.total_out() as usize - before;
        if out.len().saturating_add(used) > limit {
            return Err("zlib_output_limit");
        }
        out.extend_from_slice(&chunk[..used]);
        let consumed = decoder.total_in() as usize;
        if status == Status::StreamEnd {
            return Ok((out, consumed));
        }
        if consumed == input && used == 0 {
            return Err("invalid_zlib_stream");
        }
    }
}

fn read_limited(r: impl Read, limit: usize) -> Option<Vec<u8>> {
    let mut v = Vec::new();
    r.take((limit + 1) as u64).read_to_end(&mut v).ok()?;
    (v.len() <= limit).then_some(v)
}

pub(crate) fn decompress_bounded(
    kind: CompressionKind,
    b: &[u8],
    limit: usize,
) -> Result<(Vec<u8>, usize), &'static str> {
    let cap = limit.min(MAX_DECODE_OUTPUT);
    match kind {
        CompressionKind::Zlib => zlib_stream(b, cap),
        CompressionKind::RawDeflate => deflate_stream(b, cap, false),
        CompressionKind::Gzip => read_limited(flate2::read::MultiGzDecoder::new(b), cap)
            .map(|v| (v, b.len()))
            .ok_or("decompression_failed_or_limit"),
        CompressionKind::Bzip2 => read_limited(bzip2::read::MultiBzDecoder::new(b), cap)
            .map(|v| (v, b.len()))
            .ok_or("decompression_failed_or_limit"),
        CompressionKind::Xz => {
            xz2::stream::Stream::new_stream_decoder(32 * 1024 * 1024, xz2::stream::CONCATENATED)
                .ok()
                .and_then(|stream| read_limited(xz2::read::XzDecoder::new_stream(b, stream), cap))
                .map(|v| (v, b.len()))
                .ok_or("decompression_failed_or_limit")
        }
    }
}

pub(crate) fn shannon_entropy(data: &[u8]) -> f64 {
    if data.is_empty() {
        return 0.0;
    }
    let mut counts = [0usize; 256];
    for &b in data {
        counts[b as usize] += 1;
    }
    let len = data.len() as f64;
    let mut entropy = 0.0f64;
    for &c in &counts {
        if c > 0 {
            let p = (c as f64) / len;
            entropy -= p * p.log2();
        }
    }
    entropy
}

pub(crate) fn is_textlike(b: &[u8]) -> bool {
    !b.is_empty()
        && std::str::from_utf8(b).is_ok_and(|s| {
            !s.chars()
                .any(|c| c.is_control() && !matches!(c, '\n' | '\r' | '\t'))
        })
}

/// Iteratively unwrap statically recognizable encoding/compression layers within strict
/// memory, depth, and size budgets. Marks high-entropy unresolvable blobs as opaque.
pub(crate) fn unwrap_layers(input: &[u8]) -> DeobfuscateResult {
    let mut current = input.to_vec();
    let mut layers = Vec::new();
    let mut hit_budget = false;
    let mut trailing_data = false;

    for _ in 0..MAX_CHAIN_DEPTH {
        if current.len() > MAX_DECODE_OUTPUT {
            hit_budget = true;
            break;
        }
        if current.starts_with(b"\x1f\x8b") {
            match decompress_bounded(CompressionKind::Gzip, &current, MAX_DECODE_OUTPUT) {
                Ok((next, _)) => {
                    layers.push("gzip");
                    current = next;
                    continue;
                }
                Err("zlib_output_limit") => {
                    hit_budget = true;
                    break;
                }
                Err(_) => break,
            }
        }
        if is_zlib_header(&current) && !is_textlike(&current) {
            match decompress_bounded(CompressionKind::Zlib, &current, MAX_DECODE_OUTPUT) {
                Ok((next, consumed)) => {
                    if consumed != current.len() {
                        trailing_data = true;
                    }
                    layers.push("zlib");
                    current = next;
                    continue;
                }
                Err("zlib_output_limit") => {
                    hit_budget = true;
                    break;
                }
                Err(_) => break,
            }
        }
        if current.starts_with(b"BZh") {
            if let Ok((next, _)) =
                decompress_bounded(CompressionKind::Bzip2, &current, MAX_DECODE_OUTPUT)
            {
                layers.push("bzip2");
                current = next;
                continue;
            }
            break;
        }
        if current.starts_with(b"\xfd7zXZ\0") {
            if let Ok((next, _)) =
                decompress_bounded(CompressionKind::Xz, &current, MAX_DECODE_OUTPUT)
            {
                layers.push("xz");
                current = next;
                continue;
            }
            break;
        }
        // Only peel textual encodings if the result is a known container or clean text
        if is_textlike(&current) && current.len() >= 16 {
            if let Some(decoded) = decode_hex(&current) {
                if decoded.starts_with(b"\x1f\x8b")
                    || decoded.starts_with(b"BZh")
                    || decoded.starts_with(b"\xfd7zXZ\0")
                    || decoded.starts_with(b"dex\n")
                    || decoded.starts_with(b"\x7fELF")
                    || decoded.starts_with(b"PK\x03\x04")
                    || is_zlib_header(&decoded)
                    || is_textlike(&decoded)
                {
                    layers.push("hex");
                    current = decoded;
                    continue;
                }
            }
            if let Some(decoded) = decode_base64(&current) {
                if decoded.starts_with(b"\x1f\x8b")
                    || decoded.starts_with(b"BZh")
                    || decoded.starts_with(b"\xfd7zXZ\0")
                    || decoded.starts_with(b"dex\n")
                    || decoded.starts_with(b"\x7fELF")
                    || decoded.starts_with(b"PK\x03\x04")
                    || is_zlib_header(&decoded)
                    || is_textlike(&decoded)
                {
                    layers.push("base64");
                    current = decoded;
                    continue;
                }
            }
        }
        break;
    }

    let unverified_opaque = current.len() >= 64
        && !is_textlike(&current)
        && !crate::artifacts::known(&current)
        && shannon_entropy(&current) > 5.8;

    DeobfuscateResult {
        bytes: current,
        layers,
        hit_budget,
        trailing_data,
        unverified_opaque,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    // entiny: expected values are computed with an independent encoder, never read off the decoder

    #[test]
    fn base64_decodes_every_accepted_alphabet() {
        assert_eq!(decode_base64(b"aGVsbG8gd29ybGQ=").unwrap(), b"hello world");
        assert_eq!(decode_base64(b"aGVsbG8gd29ybGQ").unwrap(), b"hello world");
        assert_eq!(decode_base64(b"aGVsbG8g\n d29ybGQ=").unwrap(), b"hello world");
    }

    #[test]
    fn base64_rejects_what_it_must() {
        assert!(decode_base64(b"").is_none(), "empty");
        assert!(decode_base64(b"aGV").is_none(), "shorter than four");
        assert!(decode_base64(b"aGVsbG8!").is_none(), "character outside the alphabet");
        let oversized = vec![b'A'; MAX_DECODE_INPUT * 2 + 1];
        assert!(decode_base64(&oversized).is_none(), "over the input cap");
    }

    #[test]
    fn base32_decodes_padded_input() {
        assert_eq!(decode_base32(b"NBSWY3DPEB3W64TMMQ======").unwrap(), b"hello world");
    }

    #[test]
    fn base85_uses_the_rfc1924_alphabet() {
        assert_eq!(decode_base85(b"bY*jN").unwrap(), b"test");
        assert_eq!(decode_base85(b"VPa!sWoBn+").unwrap(), b"abcdefgh");
        assert!(decode_base85(b"bY*j\"").is_none(), "quote is not in the alphabet");
    }

    #[test]
    fn hex_round_trip_and_rejections() {
        assert_eq!(decode_hex(b"68656c6c6f20776f726c64").unwrap(), b"hello world");
        assert_eq!(decode_hex(b"68 65 6c").unwrap(), b"hel");
        assert!(decode_hex(b"").is_none(), "empty");
        assert!(decode_hex(b"abc").is_none(), "odd length");
        assert!(decode_hex(b"zz").is_none(), "not hex digits");
    }

    #[test]
    fn url_decoding_handles_trailing_escapes() {
        assert_eq!(decode_url("hello%20world").unwrap(), "hello world");
        assert_eq!(decode_url("%41").unwrap(), "A");
        assert_eq!(decode_url("plain").unwrap(), "plain");
        assert!(decode_url("%zz").is_none(), "not hex after the percent");
    }

    #[test]
    fn rot13_is_its_own_inverse() {
        assert_eq!(decode_rot13("Hello, World!"), "Uryyb, Jbeyq!");
        assert_eq!(decode_rot13(&decode_rot13("Hello, World!")), "Hello, World!");
        assert_eq!(decode_rot13("1234 \u{0627}\u{0644}\u{0633}\u{0644}\u{0627}\u{0645}"), "1234 \u{0627}\u{0644}\u{0633}\u{0644}\u{0627}\u{0645}");
    }

    #[test]
    fn reverse_counts_characters_not_bytes() {
        assert_eq!(reverse_str("abc"), "cba");
        assert_eq!(reverse_str("\u{0627}\u{0628}"), "\u{0628}\u{0627}");
        assert_eq!(reverse_str(&reverse_str("mixed \u{0623}\u{0628}c")), "mixed \u{0623}\u{0628}c");
    }

    #[test]
    fn entropy_matches_the_definition() {
        assert!(shannon_entropy(b"aaaaaaaa").abs() < 1e-9, "one symbol is zero entropy");
        assert!((shannon_entropy(b"abcd") - 2.0).abs() < 1e-9, "four equal symbols is two bits");
        let all: Vec<u8> = (0..=255u8).collect();
        assert!((shannon_entropy(&all) - 8.0).abs() < 1e-9, "every byte once is eight bits");
        assert_eq!(shannon_entropy(b""), 0.0);
    }

    #[test]
    fn zlib_header_detection() {
        // the check needs more than two bytes, so every case carries a third
        assert!(is_zlib_header(&[0x78, 0x9c, 0x00]), "default compression");
        assert!(is_zlib_header(&[0x78, 0x01, 0x00]), "fastest");
        assert!(is_zlib_header(&[0x78, 0xda, 0x00]), "best");
        assert!(!is_zlib_header(&[0x1f, 0x8b, 0x08]), "gzip is not zlib");
        assert!(!is_zlib_header(&[0x78, 0x9d, 0x00]), "checksum not divisible by 31");
        assert!(!is_zlib_header(&[0x78, 0x9c]), "two bytes is too short for this check");
        assert!(!is_zlib_header(&[]), "empty");
    }

    #[test]
    fn textlike_separates_text_from_binary() {
        assert!(is_textlike(b"plain ascii text"));
        assert!(!is_textlike(&[0u8, 1, 2, 3, 0xff, 0xfe]), "control bytes are not textlike");
    }

    #[test]
    fn string_literal_parsing() {
        assert_eq!(parse_string_literal("\"abc\"").unwrap(), "abc");
        assert_eq!(parse_string_literal("'abc'").unwrap(), "abc");
        assert_eq!(parse_string_literal("b'abc'").unwrap(), "abc");
        assert_eq!(parse_string_literal("\"a\\nb\"").unwrap(), "a\nb");
        assert!(parse_string_literal("not a literal").is_none());
    }
}
