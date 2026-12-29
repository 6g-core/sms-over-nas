import unittest
from agent_sdk.sms_nas import Inbox, frame, split


class Reassembly(unittest.TestCase):
    @staticmethod
    def downlink(data):
        return b"\x7e\x00\x68" + frame(1, 2, data)[3:]

    def test_interleaved_duplicate_out_of_order(self):
        box = Inbox()
        a, b = (self.downlink(c * 250) for c in (b"a", b"b"))
        x, y = split(1, a), split(2, b)
        for part in [x[2], y[1], x[2], y[0], x[0]]:
            self.assertIsNone(box.add(part))
        self.assertEqual(box.add(y[2]), (2, b))
        self.assertEqual(box.add(x[1]), (1, a))

    def test_conflicting_duplicate(self):
        box = Inbox()
        part = split(1, self.downlink(b"a" * 126))[0]
        box.add(part)
        with self.assertRaises(ValueError):
            box.add(part[:-1] + b"b")
