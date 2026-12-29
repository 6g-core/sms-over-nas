from agent_sdk.sms_nas import split, pdu, deliver, frame
import unittest


class CodecTests(unittest.TestCase):
    def test_edge(self):
        for count in [1, 124, 125, 126, 255 * 125]:
            payload = bytes([123]) * count
            chunks = split(1, payload)
            self.assertEqual(b"".join(c[8:] for c in chunks), payload)
            for c in chunks:
                size, wire = pdu(16002, c)
                self.assertEqual(size, len(bytes.fromhex(wire)) - 6)
                self.assertLessEqual(len(c) + 7, 140)
        with self.assertRaises(ValueError):
            split(1, b"a" * (255 * 125 + 1))

    def test_header(self):
        self.assertEqual(frame(7, 1, b"ab"), bytes.fromhex("7e00670e00050101076162"))
        self.assertIsNone(deliver(b""))
        self.assertIsNone(deliver(bytes(100)))


class Compress(unittest.TestCase):
    def test_v2(self):
        from agent_sdk.sms_nas import unpack, MAX
        import zlib

        for n in (1, 125, 126, 1800, MAX):
            p = b"a" * n
            f = split(4, p, True)
            self.assertEqual(unpack(f[0][1], b"".join(x[8:] for x in f)), p)
            self.assertEqual(len(f), 1)
        for bad in (zlib.compress(b"x" * (MAX + 1)), zlib.compress(b"a") + b"0", b""):
            with self.assertRaises(ValueError):
                unpack(130, bad)


class TemplateCodec(unittest.TestCase):
    def test_v3(self):
        import zlib
        from agent_sdk.sms_nas import SMS_DICT, unpack

        self.assertEqual(zlib.adler32(SMS_DICT), 0x6B8332A3)
        for source in [b"test", SMS_DICT, SMS_DICT * 10]:
            f = split(13, source, True, True)
            self.assertEqual(f[0][1], 3 if len(source) <= 125 else 131)
            self.assertEqual(unpack(f[0][1], b"".join(x[8:] for x in f)), source)
        self.assertNotEqual(split(13, SMS_DICT, True)[0][1], 131)
        with self.assertRaises(ValueError):
            unpack(131, zlib.compress(b"missing"))
