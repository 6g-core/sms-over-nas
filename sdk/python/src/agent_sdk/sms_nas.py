"""ACN control transport on the dedicated lab network."""

import asyncio
import base64
import fcntl
import json
import os
import re
import secrets
import select
import struct
import subprocess
import time
import zlib
from pathlib import Path


PORT = 16002
# Frozen templates shared with the bridge in sms_v3.dict.
SMS_DICT = b'{"agent_id":"did:udid:agent.@6gc.local","reason":"user_request","timestamp":"2026-01-01T00:00:00.000Z"}\n{"agent_id":"did:udid:agent.@6gc.local","discovery_scope":"intra_plmn","max_results":10,"proof":\n,"required_skills":["patrol"],"task_description":"Find agents for patrol","timestamp":"2026-\n{"agent_id":"did:udid:agent.@6gc.local","group_config":{"dnn":"internet","group_name":"C6-","max_members":2,"scope":"private"},"proof":\n,"target_agents":["did:udid:agent.@6gc.local"],"timestamp":"2026-\n{"agent_id":"did:udid:agent.@6gc.local","intent":"Issue Network Ability Credential","proof":\n{"agent_id":"did:udid:agent.@6gc.local","priority":1,"proof":\n,"service_endpoints":"http://10.60.0.:18791/A2A/message","timestamp":"2026-\n,"vc_list":[{"claims":{"network_abilities":["agent_discovery"]},"credential_subject":"did:udid:agent.@6gc.local","expiration_date":"2026-","id":"urn:uuid:","issuance_date":"2026-","issuer":"did:udid:core@6gc.local","proof":\n{"vc1":{"claims":{"agent_id":"did:udid:agent.@6gc.local","agent_name":"c6-agent","network_abilities":["agent_discovery"]},"credentialSubject":{"id":"did:udid:agent.@6gc.local"},"type":["VerifiableCredential","BindingSIMCredential"]}}\n{"result":[{"agent_card":{"agent_id":"did:udid:agent.@6gc.local","agent_name":"","priority":1,"service_endpoints":"http://127.0.0.1:18791/A2A/message","skills":["patrol"]},"score":1}]}\n{"group_administrator":{"agent_id":"did:udid:agent.@6gc.local"},"group_info":{"group_id":"group-","group_name":"C6-","target_agent_id":"did:udid:agent.@6gc.local"}}\n{"group_id":"group-","group_version":1,"members":{"did:udid:agent.@6gc.local":{"agent_id":"did:udid:agent.@6gc.local","agent_name":"c6-agent","supi":"imsi-","service_endpoints":"http://10.60.0.:18791/A2A/message","agent_ip":"10.60.0.","skills":[]},\n":18791/A2A/message","agent_ip":"10.60.0.","skills":["patrol"]}},"notification_type":"acf_group_config","proof":\n{"group_id":"group-","group_version":1,"notification_type":"acf_group_invalidated","proof":\n,"reason":"owner_dissolved","target_agent_id":"did:udid:agent.@6gc.local","timestamp":"2026-01-01T00:00:00.000Z","version":"1.0.0"}\n{"created":"2026-01-01T00:00:00.000Z","jws":"eyJhbGciOiJFUzI1NiIsImI2NCI6ZmFsc2UsImNyaXQiOlsiYjY0Il19..","proof_purpose":"assertionMethod","type":"JsonWebSignature2020","verification_method":"did:udid:core@6gc.local#keys-1"}\n","proof_purpose":"authentication","type":"JsonWebSignature2020","verification_method":"did:key:zDna#zDna"}'


def frame(tx, kind, p):
    b = bytes((1, kind, tx)) + p
    return bytes.fromhex("7e00670e") + struct.pack("!H", len(b)) + b


def lp(b):
    return struct.pack("!H", len(b)) + b


MAX = 255 * 125


def split(mid, p, v2=False, v3=False):
    if not 1 <= len(p) <= MAX:
        raise ValueError("ACN wire length")
    source = p
    v = 2 if v2 else 1
    if v2 and len(p) > 125:
        z = zlib.compress(p, 9)
        if (len(z) + 124) // 125 < (len(p) + 124) // 125:
            v, p = 130, z
    if v2 and v3:
        if v == 2:
            v = 3
        if len(source) > 125:
            writer = zlib.compressobj(9, zdict=SMS_DICT)
            packed = writer.compress(source) + writer.flush()
            if (len(packed) + 124) // 125 < (len(source) + 124) // 125 and (
                len(packed) + 124
            ) // 125 <= (len(p) + 124) // 125:
                v, p = 131, packed
    n = (len(p) + 124) // 125
    return [
        struct.pack(">BBIBB", 65, v, mid, i, n) + p[125 * i : 125 * i + 125]
        for i in range(n)
    ]


def unpack(v, p):
    if v in (130, 131):
        if v == 131 and (len(p) < 6 or not p[1] & 32):
            raise ValueError("missing dictionary")
        z = zlib.decompressobj(zdict=SMS_DICT) if v == 131 else zlib.decompressobj()
        p = z.decompress(p, MAX + 1)
        if not z.eof or z.unused_data:
            raise ValueError("zlib stream")
    elif v not in (1, 2, 3):
        raise ValueError("SMS version")
    if not 1 <= len(p) <= MAX:
        raise ValueError("size")
    return p


class Inbox:
    def __init__(self):
        self.partial = {}

    def add(self, f):
        if not 9 <= len(f) <= 133:
            raise ValueError("fragment size")
        a, v, mid, i, n = struct.unpack(">BBIBB", f[:8])
        if (
            a != 65
            or v not in (1, 2, 3, 130, 131)
            or i >= n
            or (i < n - 1 and len(f) != 133)
        ):
            raise ValueError("fragment")
        now = time.monotonic()
        self.partial = {k: t for k, t in self.partial.items() if now - t[0] < 180}
        _, version, total, x = self.partial.setdefault(mid, (now, v, n, {}))
        if (v, n) != (version, total) or x.get(i, f[8:]) != f[8:]:
            raise ValueError("fragment conflict")
        x[i] = f[8:]
        if len(x) != n:
            return
        del self.partial[mid]
        raw = b"".join(x[j] for j in range(n))
        w = unpack(v, raw)
        if (
            len(w) < 9
            or w[:4] != bytes.fromhex("7e00680e")
            or int.from_bytes(w[4:6], "big") != len(w) - 6
            or w[6] != 1
            or not w[8]
        ):
            raise ValueError("invalid reply")
        print(f"DL N-{w[7]:02X} {len(w)} -> {len(raw)} B / {n} SMS", flush=True)
        return mid, w


def pdu(port, b):
    if len(b) > 133:
        raise ValueError("overlength")
    ud = struct.pack(">BBBHH", 6, 5, 4, port, port) + b
    tp = bytes.fromhex("41000881981106100004") + bytes([len(ud)]) + ud
    return len(tp), (bytes.fromhex("058198110600") + tp).hex().upper()


def deliver(b):
    if len(b) < 2:
        return
    t = b[1 + b[0] :]
    if (
        len(t) < 25
        or t[0] & 0x43 != 0x40
        or t[1] != 8
        or t[3:7] != bytes.fromhex("98110610")
        or t[8] != 4
        or t[16] != len(t) - 17
        or t[17:20] != b"\x06\x05\x04"
    ):
        return
    return int.from_bytes(t[20:22], "big"), t[24:]


def lab_plmn(value=None):
    network = value or os.getenv("ACN_PLMN", "00102")
    if network not in ("00101", "00102"):
        raise ValueError("unsupported PLMN")
    return network


def lab_imsi(network, name="ACN_LAB_IMSI"):
    value = os.environ[name]
    if not re.fullmatch(lab_plmn(network) + r"[0-9]{10}", value):
        raise ValueError(f"invalid {name} for lab PLMN")
    return value


def cell_config():
    nci, pci, arfcn = (int(os.environ[key]) for key in
                       ("SMS_NCI", "SMS_PCI", "SMS_ARFCN"))
    if not (0 <= nci < 2**36 and 0 <= pci <= 1007 and 0 < arfcn <= 3279165):
        raise ValueError("invalid serving cell configuration")
    return nci, pci, arfcn


class RM520:
    def __init__(self, plmn=None, *, listener=False):
        self.listener = listener
        self.new_sms = False
        self.plmn = lab_plmn(plmn)
        self.adb = [
            os.getenv("ACN_ADB", "adb"),
            "-s",
            os.environ["ACN_ADB_SERIAL"],
        ]

    def foreground_waiting(self):
        with (Path.home() / ".acn-sms.wait").open("a") as gate:
            try:
                fcntl.flock(gate, fcntl.LOCK_EX | fcntl.LOCK_NB)
            except BlockingIOError:
                return True
            return False

    def __enter__(self):
        # Foreground calls announce contention so the persistent reader can yield.
        self.lock = (Path.home() / ".acn-sms.lock").open("a")
        try:
            with (Path.home() / ".acn-sms.wait").open("a") as gate:
                if not self.listener:
                    fcntl.flock(gate, fcntl.LOCK_SH)
                elif self.foreground_waiting():
                    raise BlockingIOError("foreground SDK queued")
                deadline = time.monotonic() + 6
                while True:
                    try:
                        fcntl.flock(self.lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
                        break
                    except BlockingIOError:
                        if self.listener or time.monotonic() > deadline:
                            raise
                        time.sleep(0.04)
        except BaseException:
            self.lock.close()
            raise
        cmd = r"""test ! -e /run/qmanager_at/at.lock || exit 4
exec 7<>/dev/smd11
cat <&7 & pid=$!
trap 'kill "$pid"' EXIT
echo ACN_AT_READY
while IFS= read -r s; do [ "$s" = ACN_AT_CLOSE ] && break; printf '%b' "$s" >&7; done"""
        self.p = subprocess.Popen(
            self.adb + ["shell", "stty -echo; " + cmd],
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
        )
        try:
            greeting = b""
            deadline = time.monotonic() + 5
            while b"ACN_AT_READY" not in greeting:
                remaining = deadline - time.monotonic()
                if (
                    remaining <= 0
                    or not select.select([self.p.stdout], [], [], remaining)[0]
                ):
                    raise TimeoutError("AT channel not ready")
                chunk = os.read(self.p.stdout.fileno(), 4096)
                if not chunk:
                    raise ConnectionError("AT channel closed")
                greeting += chunk
            if lab_imsi(self.plmn) not in self.at("AT+CIMI").splitlines():
                raise RuntimeError("unexpected SIM")
            self.check()
            if "+CMGF: 0" not in self.at("AT+CMGF?"):
                raise RuntimeError("PDU mode required")
            return self
        except BaseException:
            self.__exit__()
            raise

    def __exit__(self, *args):
        try:
            self.p.stdin.write(b"ACN_AT_CLOSE\n")
            self.p.stdin.close()
        except (BrokenPipeError, OSError):
            pass
        try:
            self.p.wait(2)
        except subprocess.TimeoutExpired:
            self.p.kill()
            self.p.wait()
        self.p.stdout.close()
        self.lock.close()

    def exchange(self, cmd, timeout=5, prompt=False):
        self.p.stdin.write(cmd.encode("ascii") + b"\n")
        self.p.stdin.flush()
        end = time.monotonic() + timeout
        out = b""
        while time.monotonic() < end:
            if not select.select(
                [self.p.stdout], [], [], max(0, end - time.monotonic())
            )[0]:
                break
            data = os.read(self.p.stdout.fileno(), 65536)
            if not data:
                raise ConnectionError("ADB disconnected")
            out += data
            s = out.decode("ascii", "ignore").replace("\r", "")
            if "+CMTI:" in s:
                self.new_sms = True
            err = re.search(r"(?m)^(?:ERROR|\+CM[ES] ERROR: [^\n]+)\n", s)
            if err:
                raise RuntimeError(err.group().strip())
            if "\n>" in s if prompt else "\nOK\n" in s:
                return s
        raise TimeoutError("RM520 response timeout")

    def wait_sms(self, timeout):
        if self.new_sms:
            self.new_sms = False
            return True
        if not select.select([self.p.stdout], [], [], timeout)[0]:
            return False
        data = os.read(self.p.stdout.fileno(), 65536)
        if not data:
            raise ConnectionError("ADB disconnected")
        return b"+CMTI" in data or b"+CMT" in data

    def at(self, s):
        return self.exchange(s + r"\r")

    def check(self):
        nci, pci, arfcn = cell_config()
        if not re.search(r"\+C5GREG: \d,1\b", self.at("AT+C5GREG?")) or not re.search(
            rf'"NR5G-SA","TDD",001,{self.plmn[3:]},0*{nci:X},{pci},1,{arfcn},',
            self.at('AT+QENG="servingcell"'),
            re.IGNORECASE,
        ):
            raise ConnectionError(f"requires home {self.plmn} / NCI {nci}")

    def send(self, port, b):
        if lab_imsi(self.plmn) not in self.at("AT+CIMI").splitlines():
            raise RuntimeError("unexpected SIM")
        self.check()
        size, wire = pdu(port, b)
        self.exchange("AT+CMGS=" + str(size) + r"\r", prompt=True)
        response = self.exchange(wire + r"\032", 75)
        if "+CMGS:" not in response:
            raise RuntimeError("no SMS-SUBMIT result")

    def receive(self, port, match, timeout):
        end = time.monotonic() + timeout
        while time.monotonic() < end:
            for idx, p in re.findall(
                r"(?m)^\+CMGL: (\d+),[^\n]+\n([\da-fA-F]+)", self.at("AT+CMGL=4,1")
            ):
                pkt = deliver(bytes.fromhex(p))
                if pkt and pkt[0] == port and match(pkt[1]):
                    self.at("AT+CMGD=" + idx + ",0")
                    yield pkt[1]
            self.wait_sms(0.12)
        raise TimeoutError("no complete reply over SMS")

    def intent(self, op):
        if op not in ("sendIntent", "deleteIntent"):
            raise ValueError(op)
        mid = secrets.token_hex(4)
        self.send(
            16001,
            json.dumps(
                {"uc": "UC1", "op": op, "id": mid}, separators=(",", ":")
            ).encode(),
        )
        return json.loads(next(self.receive(16001, lambda b: mid.encode() in b, 45)))

    def request(self, wire):
        if (
            wire[:4] != bytes.fromhex("7e00670e")
            or len(wire) < 9
            or int.from_bytes(wire[4:6], "big") != len(wire) - 6
            or wire[6] != 1
            or not wire[8]
        ):
            raise ValueError("ACN uplink")
        mid = self.submit(wire)
        box = Inbox()
        for f in self.receive(
            PORT,
            lambda b: (
                len(b) > 8
                and b[0] == 65
                and (int.from_bytes(b[2:6], "big") == mid or b[1] in (2, 3, 130, 131))
            ),
            125,
        ):
            item = box.add(f)
            if not item:
                continue
            ident, p = item
            if p[7] in (16, 18):
                self.auto_reply(p)
                continue
            if ident == mid and p[8] == wire[8]:
                return p

    def submit(self, wire):
        mid = secrets.randbits(32)
        fs = split(
            mid,
            wire,
            self.plmn == "00102" and os.getenv("ACN_SMS_V1") != "1",
            v3=os.getenv("ACN_SMS_V2") != "1",
        )
        print(
            f"UL N-{wire[7]:02X} {len(wire)} -> {sum(len(i) - 8 for i in fs)} B / {len(fs)} SMS",
            flush=True,
        )
        for f in fs:
            self.send(PORT, f)
        return mid

    def auto_reply(self, w):
        from .sms_group import handle

        if (
            self.plmn != "00102"
            or len(w) < 12
            or w[7] not in (16, 18)
            or int.from_bytes(w[9:11], "big") != len(w) - 11
        ):
            raise ValueError("group message")
        doc = json.loads(w[11:])
        gid = handle(w[7], doc)
        if not 1 <= len(gid.encode()) <= 128:
            raise ValueError("group id")
        self.submit(frame(w[8], w[7] + 1, bytes([0]) + lp(gid.encode())))
        print("accepted", gid, flush=True)

    def drain(self, box):
        self.new_sms = False
        received = False

        for idx, p in re.findall(
            r"(?m)^\+CMGL: (\d+),[^\n]+\n([\da-fA-F]+)", self.at("AT+CMGL=4,1")
        ):
            pkt = deliver(bytes.fromhex(p))
            if (
                not pkt
                or pkt[0] != PORT
                or len(pkt[1]) < 2
                or pkt[1][0] != 65
                or pkt[1][1] not in (2, 3, 130, 131)
            ):
                continue
            if lab_imsi(self.plmn) not in self.at("AT+CIMI").splitlines():
                raise RuntimeError("unexpected SIM")
            self.check()
            self.at("AT+CMGD=" + idx + ",0")
            received = True
            item = box.add(pkt[1])
            if item and item[1][7] in (16, 18):
                self.auto_reply(item[1])
        return received


class SmsRuntimeTransport:
    def __init__(self, plmn=None):
        self.plmn = lab_plmn(plmn)
        self.state_host = f"rm520-{self.plmn}-{lab_imsi(self.plmn)[-4:]}"

    def exchange(self, wire):
        with RM520(self.plmn) as modem:
            return modem.request(wire)

    async def request(self, method, path, body):
        routes = {
            "/idm/v1/network-ability": 0x14,
            "/acf/v1/agents-grouping": 13,
            "/arf/v1/agent-cards": 0x17,
            "/arf/v1/agent-cards-update": 6,
            "/arf/v1/agent-discoveries": 9,
        }
        if path == "/acn-agent/v1/agent-deletions":
            from datetime import datetime

            reason = {
                "normal": 0,
                "uninstalled": 1,
                "replaced": 2,
                "user_request": 3,
                "security_event": 4,
                "retired": 5,
                "other": 255,
            }[body["reason"]]
            stamp = round(
                datetime.fromisoformat(
                    body["timestamp"].replace("Z", "+00:00")
                ).timestamp()
                * 1000
            )
            payload = (
                lp(body["agent_id"].encode())
                + struct.pack(">BQ", reason, stamp)
                + lp(json.dumps(body["proof"], separators=(",", ":")).encode())
            )
            p = await asyncio.to_thread(
                self.exchange, frame(secrets.randbelow(255) + 1, 4, payload)
            )
            if p[7] != 5:
                raise RuntimeError("ACN N-%02X reject %s" % (p[7], p[9:14].hex()))
            return dict(success=True, operation_id=body["request_id"])
        if path in routes:
            kind = routes[path]
            payload = json.dumps(
                {k: v for k, v in body.items() if k != "request_id"},
                ensure_ascii=False,
                separators=(",", ":"),
                allow_nan=False,
            ).encode()
            wire = frame(secrets.randbelow(255) + 1, kind, lp(payload))
            p = await asyncio.to_thread(self.exchange, wire)
            if p[7] != kind + 1:
                raise RuntimeError("ACN N-%02X reject %s" % (p[7], p[9:14].hex()))
            if kind == 13:
                if int.from_bytes(p[9:11], "big") != len(p) - 11:
                    raise ValueError("group id")
                return {"status": "grouped", "group_id": p[11:].decode()}
            if kind in (6, 23):
                return dict(success=True, operation_id=body["request_id"])
            if int.from_bytes(p[9:11], "big") != len(p) - 11:
                raise ValueError("invalid ACN result length")
            return json.loads(p[11:])
        if (method, path) != ("POST", "/idm/v1/identity-applications"):
            raise NotImplementedError("Unsupported NAS operation: " + path)
        sig = base64.b64decode(body["signature"], validate=True)
        from .security import identity_application_signing_bytes
        fields = identity_application_signing_bytes(body)[len(b"ACN-H-ID-v1\0") :]
        at = 0
        for _ in range(4):
            at += 2 + int.from_bytes(fields[at : at + 2], "big")
        at += 8
        wire = frame(secrets.randbelow(255) + 1, 1, fields[:at] + lp(sig) + fields[at:])
        p = await asyncio.to_thread(self.exchange, wire)
        if p[7] != 2:
            raise RuntimeError("ACN N-%02X reject %s" % (p[7], p[9:14].hex()))
        j = 11 + int.from_bytes(p[9:11], "big")
        if j + 2 > len(p) or int.from_bytes(p[j : j + 2], "big") != len(p) - j - 2:
            raise ValueError("invalid N-02")
        return dict(
            result="success", agent_id=p[11:j].decode(), vc0=json.loads(p[j + 2 :])
        )

    async def close(self):
        pass
