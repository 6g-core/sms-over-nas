use serde_json::Value;
use srf_demo::{fixture, fragment, Event, Inbox, Payload, Session, MAX};
use std::time::{Duration, Instant};

const SCTS: [u8; 7] = [0x62, 0x10, 0x10, 0, 0, 0, 0];

#[test]
fn protocol_vectors() {
    let doc: Value =
        serde_json::from_str(include_str!("../../../docs/NAS-SMS-vectors.json")).unwrap();
    let rows = doc["vectors"].as_array().unwrap();
    assert_eq!(rows.len(), 7);
    for row in rows {
        let now = Instant::now();
        let mut inbox = Inbox::default();
        let mut session = Session::default();
        let mut received = vec![];
        for idx in row["arrival_indexes"].as_array().unwrap() {
            let ud = hex::decode(
                row["tp_ud_hex"][idx.as_u64().unwrap() as usize]
                    .as_str()
                    .unwrap(),
            )
            .unwrap();
            if row["direction"] == "UL" {
                let ul = fixture::submit_ud(25, &ud).unwrap();
                for e in session.route(now, &ul).unwrap() {
                    match e {
                        Event::Message(m) => received.push(m.bytes),
                        Event::Rejected(e) => panic!("{}: {e}", row["codec"]),
                        _ => {}
                    }
                }
            } else if let Some(m) = inbox.feed(now, &ud[7..]).unwrap() {
                received.push(m.bytes);
            }
        }
        assert_eq!(
            received,
            vec![hex::decode(row["plain_nas_hex"].as_str().unwrap()).unwrap()]
        );
    }
}

#[test]
fn route_and_reject() {
    let mut s = Session::default();
    let now = Instant::now();
    assert_eq!(s.route(now, &[0x7e, 0, 0x67, 0x0e]).unwrap(), [Event::Pass]);
    let mut ul = fixture::submit(33, &fragment(9, b"abc", 1).unwrap()[0]).unwrap();
    for i in 4..ul.len() {
        assert!(s.route(now, &ul[..i]).is_err());
    }
    let wrong_port = ul.len() - 11 - 4;
    ul[wrong_port] ^= 1;
    let e = s.route(now, &ul).unwrap();
    assert_eq!(
        e[0],
        Event::Downlink(hex::decode("7e00680200028904").unwrap())
    );
    assert_eq!(
        e[1],
        Event::Downlink(hex::decode("7e00680200078901040521015f").unwrap())
    );
    assert!(matches!(e[2], Event::Rejected(_)));
}

#[test]
fn isolated_peers_and_duplicate() {
    let now = Instant::now();
    let mut a = Session::default();
    let mut b = Session::default();
    let ul = fixture::submit(4, &fragment(9, b"abc", 1).unwrap()[0]).unwrap();
    for s in [&mut a, &mut b] {
        let e = s.route(now, &ul).unwrap();
        assert_eq!(
            e[1],
            Event::Downlink(hex::decode("7e00680200058901020304").unwrap())
        );
        assert!(matches!(e[2], Event::Message(_)));
        assert_eq!(s.route(now, &ul).unwrap().len(), 2);
        assert_eq!(
            s.route(now + Duration::from_secs(600), &ul).unwrap().len(),
            3
        );
    }
}

#[test]
fn expired_missing_and_conflict() {
    let t = Instant::now();
    let mut i = Inbox::default();
    let parts = fragment(1, &[7; 126], 1).unwrap();
    assert_eq!(i.feed(t, &parts[0]), Ok(None));
    let mut bad = parts[0].clone();
    bad[11] ^= 1;
    assert!(i.feed(t, &bad).is_err());
    let later = t + Duration::from_secs(180);
    assert_eq!(i.feed(later, &parts[1]), Ok(None));
    assert_eq!(i.feed(later, &parts[0]).unwrap().unwrap().bytes, [7; 126]);
}

#[test]
fn bounded_zlib_and_sizes() {
    let t = Instant::now();
    assert!(fragment(1, &[], 1).is_err());
    assert!(fragment(1, &vec![0; MAX + 1], 2).is_err());
    assert_eq!(fragment(1, &vec![0; MAX], 1).unwrap().len(), 255);
    let f = fragment(1, &vec![5; MAX], 2).unwrap();
    assert_eq!(f.len(), 1);
    assert_eq!(f[0][1], 0x82);
    let mut i = Inbox::default();
    let mut bad = f[0].clone();
    bad.push(0);
    assert!(i.feed(t, &bad).is_err());
    bad[1] = 0x83;
    assert!(i.feed(t, &bad).is_err());
    assert_eq!(i.feed(t, &f[0]).unwrap().unwrap().bytes.len(), MAX);
}

#[test]
fn dictionary_round_trip() {
    let dict = include_bytes!("../../bridge/sms_v3.dict");
    let mut parts = fragment(1, dict, 3).unwrap();
    assert_eq!(parts[0][1], 0x83);
    let p = &mut parts[0];
    let mut i = Inbox::default();
    let t = Instant::now();
    p[10] ^= 1;
    assert!(i.feed(t, p).is_err());
    p[10] ^= 1;
    assert_eq!(i.feed(t, p).unwrap().unwrap().bytes, dict);
}

fn request() -> Payload {
    Payload {
        mid: 7,
        version: 1,
        bytes: vec![],
    }
}

#[test]
fn stop_and_wait() {
    let mut s = Session::default();
    let now = Instant::now();
    let data = [42; 126];
    let Event::Downlink(first) = s.reply(now, &request(), &data, SCTS).unwrap() else {
        panic!()
    };
    assert_eq!(first[10], 1);
    assert_eq!(first[35], 140);
    assert_eq!(&first[36..43], &[6, 5, 4, 0x3e, 0x82, 0x3e, 0x82]);
    assert_eq!(&first[43..], fragment(7, &data, 1).unwrap()[0]);
    assert!(s.reply(now, &request(), b"busy", SCTS).is_err());
    assert_eq!(s.route(now, &fixture::receipt(2, true)).unwrap().len(), 1);
    let next = s.route(now, &fixture::receipt(1, true)).unwrap();
    assert!(matches!(&next[1],Event::Downlink(p) if p[10]==2 && p[49]==1));
    assert_eq!(
        s.route(now, &fixture::receipt(2, true)).unwrap()[1],
        Event::Delivered
    );
}

#[test]
fn timeout_and_failure() {
    let mut s = Session::default();
    let now = Instant::now();
    s.reply(now, &request(), b"abc", SCTS).unwrap();
    assert_eq!(
        s.route(now, &fixture::receipt(1, false)).unwrap()[1],
        Event::Failed
    );
    s.reply(now, &request(), b"next", SCTS).unwrap();
    assert!(s.tick(now + Duration::from_secs(11)).is_empty());
    assert_eq!(s.tick(now + Duration::from_secs(12)), [Event::Timeout]);
}
