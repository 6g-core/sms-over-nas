"""Check Python SMS-SUBMIT -> Rust echo -> Python SMS-DELIVER without radio access."""

import subprocess
import sys
from pathlib import Path
import unittest

HERE = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(HERE.parents[1] / "sdk/python/src"))
from agent_sdk.sms_nas import PORT, SMS_DICT, deliver, pdu, split, unpack


def ul(cp):
    return bytes.fromhex("7e006702") + len(cp).to_bytes(2, "big") + cp


def submit(part, ref):
    size, wire = pdu(PORT, part)
    sms = bytes.fromhex(wire)
    rp = bytes([0, ref, 0]) + sms[:-size] + bytes([size]) + sms[-size:]
    return ul(bytes([9, 1, len(rp)]) + rp)


class Interop(unittest.TestCase):
    def test_echo(self):
        for data, version, arrivals, replies in (
            (bytes(range(256)) + b"hello world", 1, [2, 0, 0, 1], 3),
            (b"a" * 1800, 0x82, [0], 1),
            (SMS_DICT, 0x83, [0], 1),
        ):
            with self.subTest(codec=hex(version)):
                mid = 0x11223344
                parts = split(mid, data, v2=version != 1, v3=version == 0x83)
                self.assertEqual(parts[0][1], version)
                frames = [submit(parts[i], n) for n, i in enumerate(arrivals)]
                # Each new Session starts its MT RP references at one.
                frames.extend(ul(bytes([0x89, 1, 2, 2, ref])) for ref in range(1, replies + 1))
                run = subprocess.run(
                    ["cargo", "run", "--locked", "--quiet", "--", "--stdin"],
                    cwd=HERE, input="".join(p.hex() + "\n" for p in frames),
                    text=True, stdout=subprocess.PIPE, check=True, timeout=120,
                )
                lines = run.stdout.splitlines()
                self.assertEqual(lines[-1], "DELIVERED")
                self.assertEqual(sum(l.startswith("MESSAGE ") for l in lines), 1)
                down = []
                for line in lines:
                    if not line.startswith("DL "):
                        continue
                    nas = bytes.fromhex(line[3:])
                    self.assertEqual(nas[:4], bytes.fromhex("7e006802"))
                    self.assertEqual(int.from_bytes(nas[4:6], "big"), len(nas) - 6)
                    if nas[7] != 1 or nas[9] != 1:
                        continue
                    rp = nas[9:]
                    self.assertEqual(rp[1], len(down) + 1)
                    self.assertEqual(rp[9], len(rp) - 10)
                    port, part = deliver(rp[2:8] + rp[10:])
                    self.assertEqual(port, PORT)
                    self.assertEqual(int.from_bytes(part[2:6], "big"), mid)
                    self.assertEqual(part[6:8], bytes([len(down), replies]))
                    down.append(part)
                self.assertEqual(len(down), replies)
                self.assertEqual(unpack(down[0][1], b"".join(p[8:] for p in down)), data)


if __name__ == "__main__":
    unittest.main()
