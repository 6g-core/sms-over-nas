//! Project framing inside TP-UD, after the 7-byte port UDH.
use crate::Result;
use flate2::{Compress, Compression, Decompress, FlushCompress, FlushDecompress, Status};
use std::{
    collections::HashMap,
    time::{Duration, Instant},
};

const DICT: &[u8] = include_bytes!("../../bridge/sms_v3.dict");
pub const CHUNK: usize = 125;
pub const MAX: usize = CHUNK * 255;

fn compress(src: &[u8], dict: bool) -> Result<Vec<u8>> {
    let mut stream = Compress::new(Compression::best(), true);
    if dict {
        stream
            .set_dictionary(DICT)
            .map_err(|_| "compression dictionary")?;
    }
    let mut out = vec![0; src.len() + 256];
    let status = stream
        .compress(src, &mut out, FlushCompress::Finish)
        .map_err(|_| "compression")?;
    if status != Status::StreamEnd {
        return Err("compression overflow");
    }
    out.truncate(stream.total_out() as usize);
    Ok(out)
}

fn unpack(version: u8, input: Vec<u8>) -> Result<Vec<u8>> {
    if version < 0x80 {
        return Ok(input);
    }
    let mut z = Decompress::new(true);
    let mut out = vec![0; MAX + 1];
    let first = z.decompress(&input, &mut out, FlushDecompress::Finish);
    let status = if version == 0x83 {
        let id = first
            .err()
            .and_then(|e| e.needs_dictionary())
            .ok_or("missing dictionary")?;
        if z.set_dictionary(DICT).map_err(|_| "wrong dictionary")? != id {
            return Err("dictionary ID mismatch");
        }
        z.decompress(
            &input[z.total_in() as usize..],
            &mut out,
            FlushDecompress::Finish,
        )
    } else {
        first
    };
    if status.map_err(|_| "bad zlib")? != Status::StreamEnd
        || z.total_in() != input.len() as u64
        || !(1..=MAX as u64).contains(&z.total_out())
    {
        return Err("truncated, oversized or trailing zlib data");
    }
    out.truncate(z.total_out() as usize);
    Ok(out)
}

/// Choose the least number of SMS fragments supported by the peer.
pub fn fragment(mid: u32, payload: &[u8], peer: u8) -> Result<Vec<Vec<u8>>> {
    if !(1..=MAX).contains(&payload.len()) {
        return Err("payload size");
    }
    let mut version = match peer {
        1 => 1,
        2 | 0x82 => 2,
        3 | 0x83 => 3,
        _ => return Err("version"),
    };
    let mut body = payload.to_vec();
    for (enabled, mode) in [(version >= 2, 0x82), (version == 3, 0x83)] {
        if enabled && body.len() > CHUNK {
            let candidate = compress(payload, mode == 0x83)?;
            if candidate.len().div_ceil(CHUNK) < body.len().div_ceil(CHUNK) {
                body = candidate;
                version = mode;
            }
        }
    }
    let count = body.len().div_ceil(CHUNK) as u8;
    Ok(body
        .chunks(CHUNK)
        .enumerate()
        .map(|(idx, data)| {
            let mut part = vec![0x41, version];
            part.extend(mid.to_be_bytes());
            part.extend([idx as u8, count]);
            part.extend(data);
            part
        })
        .collect())
}

struct Pending {
    started: Instant,
    version: u8,
    pieces: Vec<Option<Vec<u8>>>,
}

#[derive(Debug, PartialEq, Eq)]
pub struct Payload {
    pub mid: u32,
    pub version: u8,
    pub bytes: Vec<u8>,
}

/// Allocate one instance per authenticated peer. The MID alone is not globally unique.
#[derive(Default)]
pub struct Inbox {
    pending: HashMap<u32, Pending>,
    completed: HashMap<u32, Instant>,
}

impl Inbox {
    pub fn expire(&mut self, now: Instant) {
        self.pending
            .retain(|_, p| now.saturating_duration_since(p.started) < Duration::from_secs(180));
        self.completed
            .retain(|_, t| now.saturating_duration_since(*t) < Duration::from_secs(600));
    }

    pub fn feed(&mut self, now: Instant, part: &[u8]) -> Result<Option<Payload>> {
        self.expire(now);
        if !(9..=133).contains(&part.len())
            || part[0] != 0x41
            || !matches!(part[1], 1..=3 | 0x82 | 0x83)
            || part[6] >= part[7]
            || (part[6] + 1 < part[7] && part.len() != 133)
        {
            return Err("invalid fragment");
        }
        let mid = u32::from_be_bytes(part[2..6].try_into().unwrap());
        let (version, idx, count) = (part[1], part[6] as usize, part[7] as usize);
        if self.completed.contains_key(&mid) {
            return Ok(None);
        }
        if !self.pending.contains_key(&mid) && self.pending.len() >= 256 {
            return Err("reassembly busy");
        }
        let pending = self.pending.entry(mid).or_insert_with(|| Pending {
            started: now,
            version,
            pieces: vec![None; count],
        });
        if pending.version != version || pending.pieces.len() != count {
            return Err("inconsistent header");
        }
        let slot = &mut pending.pieces[idx];
        if let Some(prev) = slot {
            if prev != &part[8..] {
                return Err("conflicting fragment");
            }
            return Ok(None);
        }
        *slot = Some(part[8..].to_vec());
        if pending.pieces.iter().any(Option::is_none) {
            return Ok(None);
        }
        let complete = self.pending.remove(&mid).unwrap();
        let wire = complete.pieces.into_iter().flatten().flatten().collect();
        let bytes = unpack(version, wire)?;
        self.completed.insert(mid, now);
        Ok(Some(Payload {
            mid,
            version,
            bytes,
        }))
    }
}
