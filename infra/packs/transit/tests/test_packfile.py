import unittest

from orbit_transit import packfile
from orbit_transit.packfile import PackError, Reader, Section, Writer, read_container, write_container


class VarintTest(unittest.TestCase):
    def test_roundtrip(self):
        values = [0, 1, 127, 128, 255, 300, 16383, 16384, 2**31 - 1, 2**32, 2**40 + 5]
        w = Writer()
        for v in values:
            w.u(v)
        signed = [0, -1, 1, -64, 64, -65, 2**30, -(2**30)]
        for v in signed:
            w.z(v)
        w.string("Gare du Nord · 北京 · दिल्ली")
        r = Reader(w.bytes())
        self.assertEqual([r.u() for _ in values], values)
        self.assertEqual([r.z() for _ in signed], signed)
        self.assertEqual(r.string(), "Gare du Nord · 北京 · दिल्ली")
        self.assertTrue(r.at_end())

    def test_encoding_is_leb128(self):
        w = Writer()
        w.u(300)
        self.assertEqual(w.bytes(), bytes([0xAC, 0x02]))
        w = Writer()
        w.z(-1)
        w.z(1)
        self.assertEqual(w.bytes(), bytes([1, 2]))

    def test_negative_unsigned_rejected(self):
        with self.assertRaises(ValueError):
            Writer().u(-1)


class ContainerTest(unittest.TestCase):
    def test_roundtrip_and_compression(self):
        big = b"abc" * 1000
        data = write_container([Section(b"AAAA", big), Section(b"BBBB", b"\x01\x02"), Section(b"EMPT", b"")])
        self.assertLess(len(data), len(big))
        out = read_container(data)
        self.assertEqual(out[b"AAAA"], big)
        self.assertEqual(out[b"BBBB"], b"\x01\x02")
        self.assertEqual(out[b"EMPT"], b"")
        self.assertEqual(data[:4], packfile.MAGIC)

    def test_corruption_detected(self):
        data = bytearray(write_container([Section(b"AAAA", bytes(range(200)))], compress=False))
        data[-5] ^= 0xFF
        with self.assertRaises(PackError):
            read_container(bytes(data))

    def test_bad_magic_and_version(self):
        data = bytearray(write_container([Section(b"AAAA", b"x")]))
        with self.assertRaises(PackError):
            read_container(b"NOPE" + bytes(data[4:]))
        data[4] = 9
        with self.assertRaises(PackError):
            read_container(bytes(data))


if __name__ == "__main__":
    unittest.main()
