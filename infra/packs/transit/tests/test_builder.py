import shutil
import tempfile
import unittest
import zipfile
from datetime import date, datetime, timezone
from pathlib import Path

from orbit_transit.builder import NO_DROPOFF, NO_PICKUP, BuildOptions, PackBuilder
from orbit_transit.geo import haversine_m
from orbit_transit.packfile import read_container
from orbit_transit.reader import read_pack

FIXTURE = Path(__file__).resolve().parent.parent / "fixtures" / "gtfs-mini"
BUILT_AT = datetime(2026, 1, 1, tzinfo=timezone.utc)


def build(*sources, feed_ids=None, **opts):
    b = PackBuilder(BuildOptions(region="fixture", name="Fixture City", built_at=BUILT_AT, **opts))
    for i, s in enumerate(sources or [FIXTURE]):
        b.add_feed(s, feed_id=(feed_ids[i] if feed_ids else "gtfs-mini"))
    return b.build(), b


def hms(text):
    h, m, s = (int(x) for x in text.split(":"))
    return h * 3600 + m * 60 + s


class FixtureTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        data, cls.builder = build()
        cls.data = data
        cls.pack = read_pack(data)
        cls.stop = {s.gtfs_id.split(":", 1)[1]: i for i, s in enumerate(cls.pack.stops)}
        cls.route = {r.gtfs_id.split(":", 1)[1]: i for i, r in enumerate(cls.pack.routes)}

    def patterns(self, route_id):
        return [p for p in self.pack.patterns if p.route == self.route[route_id]]

    def test_meta(self):
        m = self.pack.meta
        self.assertEqual(m["format"], "orbit-transit")
        self.assertEqual(m["region"], "fixture")
        self.assertEqual(m["timezone"], "Africa/Nairobi")
        self.assertEqual(m["start_date"], "2026-01-01")
        self.assertEqual(m["end_date"], "2026-12-31")
        self.assertEqual(m["attribution"], "Fixture Transit Open Data")
        self.assertEqual(m["built"], "2026-01-01T00:00:00Z")
        self.assertEqual(self.pack.num_days, 365)

    def test_small(self):
        self.assertLess(len(self.data), 8 * 1024)

    def test_stops(self):
        self.assertNotIn("Z", self.stop, "stops without service are dropped")
        self.assertNotIn("CEN", self.stop, "stations are not routable stops")
        self.assertEqual(len(self.pack.stops), 9)
        c1 = self.pack.stops[self.stop["C1"]]
        self.assertEqual((c1.name, c1.platform, c1.station_name, c1.station_id), ("Central", "1", "Central", "gtfs-mini:CEN"))
        self.assertEqual(c1.wheelchair, 1, "inherits the station's wheelchair_boarding")
        self.assertEqual(self.pack.stops[self.stop["B"]].wheelchair, 2)
        self.assertAlmostEqual(c1.lat, -1.28, places=6)
        self.assertAlmostEqual(c1.lon, 36.80, places=6)
        self.assertEqual(self.pack.stops[self.stop["B"]].min_change, 90)

    def test_routes(self):
        m1 = self.pack.routes[self.route["M1"]]
        self.assertEqual((m1.short_name, m1.long_name, m1.route_type), ("M1", "Metro Line 1", 1))
        self.assertEqual((m1.color, m1.text_color), (0xE3001B, 0xFFFFFF))
        x4 = self.pack.routes[self.route["X4"]]
        self.assertIsNone(x4.color)
        self.assertEqual(self.pack.agencies[x4.agency][0], "Fixture Transit")

    def test_frequencies_expanded(self):
        (east,) = [p for p in self.patterns("M1") if p.headsign == "Delta"]
        starts = [t.start for t in east.trips]
        # weekdays 06:00..24:20 every 10 min, weekends 07:00..22:30 every 30 min
        self.assertEqual(len(starts), 111 + 32)
        self.assertEqual(starts[0], hms("06:00:00"))
        self.assertEqual(max(starts), hms("24:20:00"))
        self.assertEqual([east.arrival(0, i) for i in range(4)], [hms("06:00:00"), hms("06:03:00"), hms("06:06:30"), hms("06:10:00")])
        self.assertEqual(east.departure(0, 1), hms("06:03:30"))
        self.assertEqual(len(east.profiles), 1, "all M1 trips share one time profile")

    def test_overtaking_trip_split(self):
        south = [p for p in self.patterns("B22") if p.headsign == "Foxtrot"]
        self.assertEqual(len(south), 2)
        express = min(south, key=lambda p: len(p.trips))
        self.assertEqual(len(express.trips), 1)
        self.assertEqual(express.trips[0].gtfs_id, "gtfs-mini:B22X")

    def test_trip_wheelchair_accessible(self):
        by_id = {t.gtfs_id.split(":", 1)[1].split("@")[0]: t.wheelchair for p in self.pack.patterns for t in p.trips}
        self.assertEqual(by_id["B22X"], 2, "the express is marked not accessible")
        self.assertEqual(by_id["B22S"], 1)
        self.assertEqual(by_id["M1E"], 1)
        self.assertEqual(by_id["X4-0700"], 0, "an empty field means unknown")
        self.assertIn(b"TACC", read_container(self.data))

    def test_no_trip_accessibility_section_without_data(self):
        with tempfile.TemporaryDirectory() as tmp:
            feed = Path(tmp) / "feed"
            shutil.copytree(FIXTURE, feed)
            rows = (feed / "trips.txt").read_text(encoding="utf-8").splitlines()
            (feed / "trips.txt").write_text("\n".join(r.rsplit(",", 1)[0] for r in rows) + "\n", encoding="utf-8")
            data, _ = build(feed)
        self.assertNotIn(b"TACC", read_container(data))
        self.assertTrue(all(t.wheelchair == 0 for p in read_pack(data).patterns for t in p.trips))

    def test_every_pattern_is_fifo(self):
        for p in self.pack.patterns:
            for t in range(1, len(p.trips)):
                for i in range(len(p.stops)):
                    self.assertLessEqual(p.arrival(t - 1, i), p.arrival(t, i))
                    self.assertLessEqual(p.departure(t - 1, i), p.departure(t, i))
                    self.assertLessEqual(p.arrival(t, i), p.departure(t, i))

    def test_headsign_fallback_is_last_stop(self):
        north = [p for p in self.patterns("B22") if p.stops[0] == self.stop["F"]]
        self.assertEqual(north[0].headsign, "Central")

    def test_interpolated_non_timepoint(self):
        (x4,) = self.patterns("X4")
        a, b, f = (self.pack.stops[i] for i in x4.stops)
        ab = haversine_m(a.lat, a.lon, b.lat, b.lon)
        bf = haversine_m(b.lat, b.lon, f.lat, f.lon)
        t_b = x4.arrival(0, 1) - x4.arrival(0, 0)
        self.assertAlmostEqual(t_b, 35 * 60 * ab / (ab + bf), delta=1.0)
        self.assertEqual(x4.flags, [NO_DROPOFF, NO_DROPOFF, NO_PICKUP])  # B is pick-up only

    def test_calendar(self):
        p = self.pack
        (x4,) = self.patterns("X4")
        wk = x4.trips[0].service
        sp = next(t.service for t in x4.trips if t.gtfs_id.endswith("X4-SP"))
        self.assertTrue(p.service_active(wk, date(2026, 3, 2)))  # Monday
        self.assertFalse(p.service_active(wk, date(2026, 3, 7)))  # Saturday
        self.assertFalse(p.service_active(wk, date(2026, 5, 1)))  # removed holiday
        self.assertTrue(p.service_active(sp, date(2026, 7, 4)))
        self.assertFalse(p.service_active(sp, date(2026, 7, 5)))
        self.assertFalse(p.service_active(wk, date(2027, 1, 4)))  # outside window
        (east,) = [x for x in self.patterns("M1") if x.headsign == "Delta"]
        we = next(t.service for t in east.trips if not p.service_active(t.service, date(2026, 3, 2)))
        self.assertTrue(p.service_active(we, date(2026, 5, 1)))  # holiday runs the weekend timetable

    def test_transfers(self):
        def xfer(a, b):
            return next((t for t in self.pack.transfers[self.stop[a]] if t.target == self.stop[b]), None)

        bb2 = xfer("B", "B2")
        self.assertIsNotNone(bb2)
        self.assertAlmostEqual(bb2.meters, 144, delta=3)
        self.assertEqual(bb2.min_seconds, 0)
        self.assertIsNotNone(xfer("B2", "B"))
        c = xfer("C1", "C2")
        self.assertEqual(c.min_seconds, 120)
        self.assertAlmostEqual(c.meters, 55, delta=3)
        self.assertIsNone(xfer("A", "B"), "1.1 km is beyond the 300 m transfer radius")
        self.assertEqual(sum(len(t) for t in self.pack.transfers), 4)

    def test_deterministic(self):
        again, _ = build()
        self.assertEqual(again, self.data)

    def test_kotlin_fixture_is_up_to_date(self):
        """packages/transit-core tests read a committed copy of this pack."""
        committed = FIXTURE.parents[4] / "packages" / "transit-core" / "src" / "test" / "resources" / "fixture-transit.bin"
        if not committed.exists():
            self.skipTest("packages/transit-core not checked out")
        # Compare decoded sections: zlib builds may compress differently.
        self.assertEqual(
            read_container(committed.read_bytes()),
            read_container(self.data),
            "rebuild it: python -m orbit_transit build -o ../../../packages/transit-core/src/test/resources/fixture-transit.bin "
            '--region fixture --name "Fixture City" --built-at 2026-01-01T00:00:00Z --strict fixtures/gtfs-mini',
        )

    def test_zip_input_matches_directory(self):
        with tempfile.TemporaryDirectory() as tmp:
            z = Path(tmp) / "feed.zip"
            with zipfile.ZipFile(z, "w") as zf:
                for f in FIXTURE.iterdir():
                    zf.write(f, f"nested/{f.name}")
            data, _ = build(z)
        self.assertEqual(data, self.data)


class OptionsTest(unittest.TestCase):
    def test_bbox_clip(self):
        data, _ = build(bbox=(36.70, -1.285, 36.90, -1.20))
        p = read_pack(data)
        names = sorted(s.gtfs_id.split(":")[1] for s in p.stops)
        # C2 and B2 are inside but lose their only lines, so they are dropped too.
        self.assertEqual(names, ["A", "B", "C1", "D"])
        # B22 (C2-E-F) and T3 (B2-G-F) have fewer than two stops left; X4 keeps A-B.
        routes = sorted(r.short_name for r in p.routes)
        self.assertEqual(routes, ["M1", "X4"])

    def test_window(self):
        data, _ = build(start=date(2026, 3, 2), max_days=7)
        p = read_pack(data)
        self.assertEqual((p.meta["start_date"], p.meta["end_date"], p.num_days), ("2026-03-02", "2026-03-08", 7))
        # the July special trip is outside the window
        self.assertFalse(any(t.gtfs_id.endswith("X4-SP") for pat in p.patterns for t in pat.trips))

    def test_window_defaults_to_not_before_yesterday(self):
        b = PackBuilder(BuildOptions(built_at=datetime(2026, 6, 15, 12, tzinfo=timezone.utc)))
        b.add_feed(FIXTURE)
        p = read_pack(b.build())
        self.assertEqual(p.meta["start_date"], "2026-06-14")

    def test_forbidden_transfer(self):
        with tempfile.TemporaryDirectory() as tmp:
            feed = Path(tmp) / "feed"
            shutil.copytree(FIXTURE, feed)
            with open(feed / "transfers.txt", "a", encoding="utf-8") as f:
                f.write("B,B2,3,\n")
            data, _ = build(feed)
        p = read_pack(data)
        idx = {s.gtfs_id.split(":")[1]: i for i, s in enumerate(p.stops)}
        self.assertFalse(any(t.target == idx["B2"] for t in p.transfers[idx["B"]]))
        self.assertTrue(any(t.target == idx["B"] for t in p.transfers[idx["B2"]]))

    def test_two_feeds_are_namespaced(self):
        data, _ = build(FIXTURE, FIXTURE, feed_ids=["one", "two"])
        p = read_pack(data)
        self.assertEqual(len(p.stops), 18)
        self.assertEqual({s.gtfs_id.split(":")[0] for s in p.stops}, {"one", "two"})
        # identical stops of the two feeds are 0 m apart and get a walking transfer
        a1 = next(i for i, s in enumerate(p.stops) if s.gtfs_id == "one:A")
        a2 = next(i for i, s in enumerate(p.stops) if s.gtfs_id == "two:A")
        self.assertTrue(any(t.target == a2 and t.meters == 0 for t in p.transfers[a1]))
        self.assertEqual(p.meta["feeds"], "2")

    def test_no_trip_ids(self):
        data, _ = build(include_trip_ids=False)
        p = read_pack(data)
        self.assertTrue(all(t.gtfs_id == "" for pat in p.patterns for t in pat.trips))
        full, _ = build()
        self.assertLess(len(data), len(full))

    def test_trips_outside_the_window_are_not_loaded(self):
        # A Saturday: weekday-only trips never reach the pack, so their stop
        # times are skipped while reading (national feeds are mostly such rows).
        data, b = build(start=date(2026, 3, 7), max_days=1)
        self.assertGreater(b.stats["trips_outside_window"], 0)
        p = read_pack(data)
        self.assertFalse(any(":M1E@" in t.gtfs_id for pat in p.patterns for t in pat.trips))
        self.assertTrue(any(":M1E-WE@" in t.gtfs_id for pat in p.patterns for t in pat.trips))
        # The same pack as when they are loaded and dropped at build time.
        wide = PackBuilder(BuildOptions(region="fixture", name="Fixture City", built_at=BUILT_AT, start=date(2026, 3, 7), max_days=400))
        wide.add_feed(FIXTURE, feed_id="gtfs-mini")
        wide.opt.max_days = 1
        self.assertEqual(read_container(wide.build()), read_container(data))

    def test_build_again_with_a_smaller_window(self):
        # build() is repeatable: the size budget in the CLI shrinks the window and
        # drops trip ids on feeds loaded once.
        b = PackBuilder(BuildOptions(region="fixture", name="Fixture City", built_at=BUILT_AT, start=date(2026, 3, 2), max_days=28))
        b.add_feed(FIXTURE, feed_id="gtfs-mini")
        first = b.build()
        self.assertEqual(b.stats["days"], 28)
        b.opt.max_days, b.opt.include_trip_ids = 7, False
        smaller = b.build()
        fresh, _ = build(start=date(2026, 3, 2), max_days=7, include_trip_ids=False)
        self.assertEqual(read_container(smaller), read_container(fresh))
        self.assertEqual(b.stats["days"], 7)
        b.opt.max_days, b.opt.include_trip_ids = 28, True
        self.assertEqual(read_container(b.build()), read_container(first))


if __name__ == "__main__":
    unittest.main()
