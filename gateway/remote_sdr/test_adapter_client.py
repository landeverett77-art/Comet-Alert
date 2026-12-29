import struct
import unittest

from adapter_client import IqFrameHeader, SDRI_HEADER_STRUCT, SDRI_MAGIC, SDRI_HEADER_SIZE


class IqFrameHeaderTests(unittest.TestCase):
    def packet(self, payload=b"\x00" * 8, fmt=1, version=1):
        header = SDRI_HEADER_STRUCT.pack(
            SDRI_MAGIC, version, fmt, 0, 7, 123456789,
            144_390_000, 2_048_000, len(payload)
        )
        return header + payload

    def test_valid_cs16_frame(self):
        packet = self.packet()
        parsed = IqFrameHeader.parse(packet)
        self.assertEqual(parsed.sequence, 7)
        self.assertEqual(parsed.center_freq_hz, 144_390_000)

    def test_rejects_truncated_and_wrong_magic(self):
        with self.assertRaises(ValueError):
            IqFrameHeader.parse(b"short")
        packet = bytearray(self.packet())
        packet[0:4] = struct.pack(">I", 0)
        with self.assertRaises(ValueError):
            IqFrameHeader.parse(bytes(packet))

    def test_rejects_payload_size_mismatch_and_unaligned_samples(self):
        with self.assertRaises(ValueError):
            IqFrameHeader.parse(self.packet(payload=b"1234") + b"x")
        with self.assertRaises(ValueError):
            IqFrameHeader.parse(self.packet(payload=b"12345"))

    def test_rejects_unknown_version_or_format(self):
        with self.assertRaises(ValueError):
            IqFrameHeader.parse(self.packet(version=2))
        with self.assertRaises(ValueError):
            IqFrameHeader.parse(self.packet(fmt=9))


if __name__ == "__main__":
    unittest.main()
