//! Plain NAS only. Radio security and binding the input to a UE are caller duties.
use crate::Result;
pub const PORT: u16 = 16002;
const UL: [u8; 4] = [0x7e, 0, 0x67, 2];
const DL: [u8; 4] = [0x7e, 0, 0x68, 2];
const DA: [u8; 4] = [0x98, 0x11, 6, 0x10];

/// SRF routing predicate. Non-SMS traffic must remain with the normal dispatcher.
pub fn is_sms(nas: &[u8]) -> bool {
    nas.starts_with(&UL)
}

pub(crate) fn cp(nas: &[u8]) -> Result<&[u8]> {
    if nas.len() < 6 || !is_sms(nas) {
        return Err("invalid UL NAS");
    }
    let n = u16::from_be_bytes([nas[4], nas[5]]) as usize;
    if !(2..=252).contains(&n) || nas.len() < 6 + n || nas[6] & 15 != 9 {
        return Err("invalid SMS container");
    }
    // UL NAS Transport may carry optional IEs beyond the declared container.
    Ok(&nas[6..6 + n])
}

pub(crate) fn lv(b: &[u8]) -> Result<&[u8]> {
    let (n, body) = b.split_first().ok_or("missing length")?;
    if *n as usize != body.len() {
        return Err("length mismatch");
    }
    Ok(body)
}

pub(crate) fn submit_data(rp: &[u8]) -> Result<&[u8]> {
    if rp.len() < 5 || rp[0] != 0 || rp[2] != 0 {
        return Err("RP-DATA");
    }
    let tp = lv(rp.get(4 + rp[3] as usize..).ok_or("RP address")?)?;
    if tp.len() < 11 || tp[0] & 0x43 != 0x41 || tp[2] != 8 || tp[4..8] != DA || tp[9] != 4 {
        return Err("unsupported SMS-SUBMIT");
    }
    let vp = match tp[0] & 24 {
        0 => 0,
        16 => 1,
        _ => 7,
    };
    let ud = lv(tp.get(10 + vp..).ok_or("invalid validity period")?)?;
    if !(7..=140).contains(&ud.len())
        || !ud.starts_with(&[6, 5, 4])
        || ud[3..5] != PORT.to_be_bytes()
    {
        return Err("UDH or destination port");
    }
    // Android may supply a different source port.
    Ok(&ud[7..])
}

fn wrap(prefix: [u8; 4], cp: &[u8]) -> Vec<u8> {
    let mut out = prefix.to_vec();
    out.extend((cp.len() as u16).to_be_bytes());
    out.extend(cp);
    out
}
fn data(prefix: [u8; 4], ti: u8, rp: &[u8]) -> Vec<u8> {
    let mut cp = vec![ti, 1, rp.len() as u8];
    cp.extend(rp);
    wrap(prefix, &cp)
}
pub(crate) fn cp_ack(ti: u8) -> Vec<u8> {
    wrap(DL, &[ti ^ 0x80, 4])
}
pub(crate) fn rp_result(ti: u8, reference: u8, ok: bool) -> Vec<u8> {
    if ok {
        data(DL, ti ^ 0x80, &[3, reference])
    } else {
        data(DL, ti ^ 0x80, &[5, reference, 1, 95])
    }
}

fn tp_user(tp: &mut Vec<u8>, ud: &[u8]) {
    tp.push(ud.len() as u8);
    tp.extend(ud);
}
fn port_ud(part: &[u8]) -> Vec<u8> {
    let mut ud = vec![6, 5, 4];
    ud.extend(PORT.to_be_bytes());
    ud.extend(PORT.to_be_bytes());
    ud.extend(part);
    ud
}

pub(crate) fn deliver(reference: u8, part: &[u8], scts: [u8; 7]) -> Vec<u8> {
    let mut tp = vec![0x44, 8, 0x81];
    tp.extend(DA);
    tp.extend([0, 4]);
    tp.extend(scts);
    tp_user(&mut tp, &port_ud(part));
    let mut rp = vec![1, reference, 5, 0x81, 0x98, 0x11, 6, 0, 0, tp.len() as u8];
    rp.extend(tp);
    data(DL, 9, &rp)
}

/// Generate test inputs, never transmitted to a radio.
pub mod fixture {
    use super::*;
    pub fn submit_ud(reference: u8, ud: &[u8]) -> Result<Vec<u8>> {
        if ud.len() > 140 {
            return Err("UD too long");
        }
        let mut tp = vec![0x41, 0, 8, 0x81];
        tp.extend(DA);
        tp.extend([0, 4]);
        tp_user(&mut tp, ud);
        let mut rp = vec![0, reference, 0, 5, 0x81, 0x98, 0x11, 6, 0, tp.len() as u8];
        rp.extend(tp);
        Ok(data(UL, 9, &rp))
    }
    pub fn submit(reference: u8, part: &[u8]) -> Result<Vec<u8>> {
        submit_ud(reference, &port_ud(part))
    }
    pub fn receipt(reference: u8, ok: bool) -> Vec<u8> {
        if ok {
            data(UL, 0x89, &[2, reference])
        } else {
            data(UL, 0x89, &[4, reference, 1, 95])
        }
    }
}
