//! One offline SRF routing context per UE. No gRPC or application-specific decoder.
mod codec;
mod wire;
pub use codec::{fragment, Inbox, Payload, CHUNK, MAX};
use std::collections::VecDeque;
use std::time::{Duration, Instant};
pub use wire::{fixture, is_sms, PORT};
pub type Result<T> = std::result::Result<T, &'static str>;

#[derive(Debug, PartialEq, Eq)]
pub enum Event {
    Pass,
    Downlink(Vec<u8>),
    Message(Payload),
    Rejected(&'static str),
    Delivered,
    Failed,
    Timeout,
}

struct Transfer {
    sent: Instant,
    parts: VecDeque<Vec<u8>>,
    scts: [u8; 7],
}

/// Separate Session instances isolate simultaneous UEs that reuse a MID.
#[derive(Default)]
pub struct Session {
    inbox: Inbox,
    sending: Option<Transfer>,
    reference: u8,
}

impl Session {
    /// Caller drives the clock. Call periodically even when no input arrives.
    pub fn tick(&mut self, now: Instant) -> Vec<Event> {
        self.inbox.expire(now);
        if self
            .sending
            .as_ref()
            .is_some_and(|t| now.saturating_duration_since(t.sent) >= Duration::from_secs(12))
        {
            self.sending = None;
            return vec![Event::Timeout];
        }
        vec![]
    }

    /// Start one application response. SCTS is a seven-octet SMS service-centre timestamp.
    pub fn reply(
        &mut self,
        now: Instant,
        request: &Payload,
        body: &[u8],
        scts: [u8; 7],
    ) -> Result<Event> {
        if self.sending.is_some() {
            return Err("downlink busy");
        }
        let parts = fragment(request.mid, body, request.version)?;
        self.sending = Some(Transfer {
            sent: now,
            parts: parts.into(),
            scts,
        });
        Ok(self.advance(now))
    }

    fn advance(&mut self, now: Instant) -> Event {
        let tx = self.sending.as_mut().expect("active transfer");
        if let Some(part) = tx.parts.pop_front() {
            self.reference = self.reference.wrapping_add(1);
            tx.sent = now;
            Event::Downlink(wire::deliver(self.reference, &part, tx.scts))
        } else {
            self.sending = None;
            Event::Delivered
        }
    }

    pub fn route(&mut self, now: Instant, nas: &[u8]) -> Result<Vec<Event>> {
        if !is_sms(nas) {
            return Ok(vec![Event::Pass]);
        }
        let cp = wire::cp(nas)?;
        let ti = cp[0];
        if cp[1] == 4 && cp.len() == 2 {
            return Ok(self.tick(now));
        }
        if cp[1] != 1 {
            return Err("expected CP-DATA or CP-ACK");
        }
        let rp = wire::lv(&cp[2..])?;
        if rp.len() < 2 {
            return Err("short RP");
        }
        let mut events = self.tick(now);
        events.push(Event::Downlink(wire::cp_ack(ti)));
        match (ti, rp[0]) {
            (0..=127, 0) => {
                let result = wire::submit_data(rp).and_then(|p| self.inbox.feed(now, p));
                events.push(Event::Downlink(wire::rp_result(ti, rp[1], result.is_ok())));
                match result {
                    Ok(Some(msg)) => events.push(Event::Message(msg)),
                    Err(e) => events.push(Event::Rejected(e)),
                    Ok(None) => {}
                }
            }
            (0x89, 2 | 4) => {
                if self.sending.is_some() && rp[1] == self.reference {
                    if rp[0] == 2 {
                        events.push(self.advance(now));
                    } else {
                        self.sending = None;
                        events.push(Event::Failed);
                    }
                }
            }
            _ => events.push(Event::Rejected("unsupported RP or transaction")),
        }
        Ok(events)
    }
}
