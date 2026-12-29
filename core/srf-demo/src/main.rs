//! Offline echo handler. All network-facing input and output is hex on standard I/O.
use srf_demo::{fixture, fragment, Event, Session};
use std::{
    collections::VecDeque,
    env,
    io::{self, BufRead},
    time::Instant,
};

// Fixed 2026-01-01T00:00:00Z, for reproducible offline fixtures only.
const SCTS: [u8; 7] = [0x62, 0x10, 0x10, 0, 0, 0, 0];

fn process(session: &mut Session, nas: &[u8], auto_ack: bool) -> Result<(), &'static str> {
    let mut events: VecDeque<_> = session.route(Instant::now(), nas)?.into();
    while let Some(event) = events.pop_front() {
        match event {
            Event::Pass => println!("PASS"),
            Event::Message(msg) => {
                println!(
                    "MESSAGE mid={:08x} codec={:02x} bytes={} hex={}",
                    msg.mid,
                    msg.version,
                    msg.bytes.len(),
                    hex::encode(&msg.bytes)
                );
                // Replace this echo with a service handler. The bytes have no required business schema.
                events.push_back(session.reply(Instant::now(), &msg, &msg.bytes, SCTS)?);
            }
            Event::Downlink(pdu) => {
                println!("DL {}", hex::encode(&pdu));
                if auto_ack && pdu.get(7) == Some(&1) && pdu.get(9) == Some(&1) {
                    let ack = fixture::receipt(pdu[10], true);
                    println!("UL RP-ACK {}", hex::encode(&ack));
                    events.extend(session.route(Instant::now(), &ack)?);
                }
            }
            Event::Rejected(e) => println!("REJECT {e}"),
            Event::Delivered => println!("DELIVERED"),
            Event::Failed => println!("FAILED"),
            Event::Timeout => println!("TIMEOUT"),
        }
    }
    Ok(())
}

fn main() -> Result<(), Box<dyn std::error::Error>> {
    let mut session = Session::default();
    let args: Vec<_> = env::args().skip(1).collect();
    if args.is_empty() {
        let body: Vec<_> = (0u8..=255).chain(0..11).collect();
        let parts = fragment(0x11223344, &body, 1)?;
        for (seq, index) in [2, 0, 0, 1].into_iter().enumerate() {
            let ul = fixture::submit(seq as u8, &parts[index])?;
            println!(
                "UL index={index} count={} {}",
                parts.len(),
                hex::encode(&ul)
            );
            process(&mut session, &ul, true)?;
        }
    } else if args == ["--stdin"] {
        for line in io::stdin().lock().lines() {
            let line = line?;
            if line.trim().is_empty() {
                continue;
            }
            match hex::decode(line.trim()) {
                Ok(nas) => {
                    if let Err(e) = process(&mut session, &nas, false) {
                        println!("ERROR {e}");
                    }
                }
                Err(_) => println!("ERROR invalid hex"),
            }
        }
    } else {
        return Err("usage: srf-demo [--stdin]".into());
    }
    Ok(())
}
