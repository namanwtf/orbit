import shutil
import tempfile
import unittest
import zipfile
from collections import Counter
from datetime import date, datetime, timezone
from pathlib import Path

from orbit_transit.builder import MAX_FREQUENCY_RUNS, NO_CHANGE_SECS, NO_DROPOFF, NO_PICKUP, BuildOptions, PackBuilder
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

    def test_station_entrances(self):
        """GTFS location_type 2 rows of a station in the pack, with their own names and positions."""
        self.assertIn(b"ENTR", read_container(self.data))
        got = sorted((e.name, e.station_id, round(e.lat, 4), round(e.lon, 4)) for e in self.pack.entrances)
        self.assertEqual(
            got,
            [("Central North", "gtfs-mini:CEN", -1.2796, 36.8001), ("Kenyatta Avenue", "gtfs-mini:CEN", -1.2808, 36.8005)],
        )
        self.assertNotIn("CEN-N", self.stop, "an entrance is not a routable stop")
        self.assertEqual(self.builder.stats["entrances"], 2)
        # The platforms' station id is the one the entrances carry, so the app can match them.
        self.assertEqual(self.pack.stops[self.stop["C1"]].station_id, "gtfs-mini:CEN")

    def test_station_entrance_accessibility(self):
        """ENTA carries each entrance's step-free status (location_type 2 wheelchair_boarding)."""
        self.assertIn(b"ENTA", read_container(self.data))
        by_name = {e.name: e.wheelchair for e in self.pack.entrances}
        self.assertEqual(by_name["Central North"], 1, "step-free entrance")
        self.assertEqual(by_name["Kenyatta Avenue"], 2, "not step-free")

    def test_no_entrance_accessibility_section_without_data(self):
        """Entrances without any wheelchair_boarding field write no ENTA; readers treat it as unknown."""
        with tempfile.TemporaryDirectory() as tmp:
            feed = Path(tmp) / "feed"
            shutil.copytree(FIXTURE, feed)
            lines = (feed / "stops.txt").read_text(encoding="utf-8").splitlines()
            # Blank out the wheelchair_boarding column on the entrance (location_type 2) rows.
            (feed / "stops.txt").write_text("\n".join(self._blank_entrance_wheelchair(lines)) + "\n", encoding="utf-8")
            data, _ = build(feed)
        self.assertIn(b"ENTR", read_container(data), "entrances are still carried")
        self.assertNotIn(b"ENTA", read_container(data))
        self.assertTrue(all(e.wheelchair == 0 for e in read_pack(data).entrances))

    @staticmethod
    def _blank_entrance_wheelchair(lines):
        out = [lines[0]]
        for row in lines[1:]:
            cols = row.split(",")
            if cols[4] == "2":  # location_type 2 = entrance/exit: drop its wheelchair_boarding
                cols[-1] = ""
            out.append(",".join(cols))
        return out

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

    def test_entrances_of_stations_without_service_or_outside_the_box_are_left_out(self):
        with tempfile.TemporaryDirectory() as tmp:
            feed = Path(tmp) / "feed"
            shutil.copytree(FIXTURE, feed)
            with open(feed / "stops.txt", "a", encoding="utf-8") as f:
                # A station with no platform in the pack, its entrance, and an entrance without a station.
                f.write("DEP,Depot Station,-1.4000,36.9000,1,,,\nDEP-1,Depot Gate,-1.4001,36.9001,2,DEP,,\nLOOSE,Loose Entrance,-1.2800,36.7801,2,,,\n")
            data, _ = build(feed)
            names = sorted(e.name for e in read_pack(data).entrances)
            self.assertEqual(names, ["Central North", "Kenyatta Avenue"])
            # Clipped to a box that holds the station's platforms but only its southern entrance.
            clipped = read_pack(build(feed, bbox=(36.70, -1.30, 36.90, -1.2800))[0])
            self.assertEqual([e.name for e in clipped.entrances], ["Kenyatta Avenue"])

    def test_no_entrance_section_without_entrances(self):
        with tempfile.TemporaryDirectory() as tmp:
            feed = Path(tmp) / "feed"
            shutil.copytree(FIXTURE, feed)
            rows = (feed / "stops.txt").read_text(encoding="utf-8").splitlines()
            (feed / "stops.txt").write_text("\n".join(r for r in rows if ",2,CEN," not in r) + "\n", encoding="utf-8")
            data, _ = build(feed)
        self.assertNotIn(b"ENTR", read_container(data))
        self.assertEqual(read_pack(data).entrances, [])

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

    def test_same_stop_no_transfer_forbids_changing_there(self):
        with tempfile.TemporaryDirectory() as tmp:
            feed = Path(tmp) / "feed"
            shutil.copytree(FIXTURE, feed)
            with open(feed / "transfers.txt", "a", encoding="utf-8") as f:
                f.write("C1,C1,3,\nF,F,2,30\nF,F,3,\n")
            data, _ = build(feed)
        p = read_pack(data)
        idx = {s.gtfs_id.split(":")[1]: i for i, s in enumerate(p.stops)}
        self.assertEqual(p.stops[idx["C1"]].min_change, NO_CHANGE_SECS)
        self.assertEqual(p.stops[idx["F"]].min_change, NO_CHANGE_SECS, "type 3 wins over a minimum time, in any order")
        self.assertEqual(p.stops[idx["B"]].min_change, 90)
        # Walking to the other platform is still allowed.
        self.assertTrue(any(t.target == idx["C2"] for t in p.transfers[idx["C1"]]))

    def test_a_bad_stop_time_leaves_out_only_its_trip(self):
        with tempfile.TemporaryDirectory() as tmp:
            feed = Path(tmp) / "feed"
            shutil.copytree(FIXTURE, feed)
            text = (feed / "stop_times.txt").read_text(encoding="utf-8").splitlines()
            header = text[0].split(",")
            at = header.index("arrival_time")
            # Break one time of the 08:00 X4 (it would otherwise be in the pack).
            for i, line in enumerate(text):
                cells = line.split(",")
                if cells[0] == "X4-0800" and cells[at]:
                    cells[at] = "8:0x:00"
                    text[i] = ",".join(cells)
                    break
            else:
                self.fail("fixture has no X4-0800 stop time")
            (feed / "stop_times.txt").write_text("\n".join(text) + "\n", encoding="utf-8")
            logs = []
            b = PackBuilder(BuildOptions(region="fixture", name="Fixture City", built_at=BUILT_AT, log=logs.append))
            b.add_feed(feed, feed_id="gtfs-mini")
            p = read_pack(b.build())
        ids = {t.gtfs_id.split(":", 1)[1] for pat in p.patterns for t in pat.trips}
        self.assertNotIn("X4-0800", ids)
        self.assertIn("X4-0830", ids)
        self.assertEqual(b.stats["trips_with_bad_times"], 1)
        self.assertTrue(any("X4-0800" in m and "warning" in m for m in logs), logs)

    def test_frequencies_are_bounded(self):
        with tempfile.TemporaryDirectory() as tmp:
            feed = Path(tmp) / "feed"
            shutil.copytree(FIXTURE, feed)
            (feed / "frequencies.txt").write_text(
                "trip_id,start_time,end_time,headway_secs,exact_times\n"
                "M1E,06:00:00,24:00:00,1,1\n"  # a typo: one train a second
                "M1W,6:0x:00,24:00:00,600,1\n"  # unreadable
                "B22S,06:00:00,07:00:00,900,2\n"  # exact_times must be 0 or 1
                "B22N,00:00:00,47:00:00,60,0\n"  # 2820 runs asked
                "T3S,06:00:00,07:00:00,1200,\n",  # empty exact_times is 0
                encoding="utf-8",
            )
            data, b = build(feed)
        p = read_pack(data)
        runs = Counter(t.gtfs_id.split(":", 1)[1].split("@")[0] for pat in p.patterns for t in pat.trips)
        self.assertNotIn("M1E", runs)
        self.assertNotIn("M1W", runs)
        self.assertNotIn("B22S", runs)
        self.assertEqual(b.stats["frequencies_skipped"], 3)
        # One run per trip id (its service days are bits), stopped at the cap.
        self.assertEqual(runs["B22N"], MAX_FREQUENCY_RUNS)
        self.assertEqual(b.stats["frequency_rows_capped"], 1)
        self.assertEqual(runs["T3S"], 3)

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


def write_feed(d: Path, zone: str, times: list[tuple[str, str]], start="20260301", end="20260405") -> Path:
    """A one-route GTFS feed in `zone`: a daily trip per (first, second) stop time pair."""
    d.mkdir(parents=True, exist_ok=True)
    files = {
        "agency.txt": f"agency_id,agency_name,agency_url,agency_timezone\nA,Agency,https://example.org,{zone}\n",
        "stops.txt": "stop_id,stop_name,stop_lat,stop_lon\nS1,One,51.50,-0.10\nS2,Two,51.51,-0.11\n",
        "routes.txt": "route_id,agency_id,route_short_name,route_long_name,route_type\nR,A,1,One - Two,3\n",
        "calendar.txt": f"service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\nD,1,1,1,1,1,1,1,{start},{end}\n",
        "trips.txt": "route_id,service_id,trip_id\n" + "".join(f"R,D,T{i}\n" for i in range(len(times))),
        "stop_times.txt": "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n"
        + "".join(f"T{i},{a},{a},S1,1\nT{i},{b},{b},S2,2\n" for i, (a, b) in enumerate(times)),
    }
    for name, text in files.items():
        (d / name).write_text(text, encoding="utf-8")
    return d


def departures(p) -> dict[str, list[datetime]]:
    """trip id -> every departure from its first stop, as UTC instants, decoded the way the
    app does: the pack's day start (local noon minus 12 h in META timezone) plus the time."""
    from datetime import timedelta
    from zoneinfo import ZoneInfo

    tz = ZoneInfo(p.meta["timezone"])
    out: dict[str, list[datetime]] = {}
    for pat in p.patterns:
        for k, t in enumerate(pat.trips):
            for n in range(p.num_days):
                day = p.first_day + timedelta(days=n)
                if p.service_active(t.service, day):
                    start = datetime(day.year, day.month, day.day, 12, tzinfo=tz) - timedelta(hours=12)
                    out.setdefault(t.gtfs_id.split(":", 1)[1], []).append(
                        (start + timedelta(seconds=pat.departure(k, 0))).astimezone(timezone.utc))
    return {k: sorted(v) for k, v in out.items()}


class TimeZoneTest(unittest.TestCase):
    """Every time in a pack is local to its META timezone (the app reads them so): feeds whose
    agencies use another zone are converted, day by day."""

    def build_feed(self, zone, times, pack_zone, **opts):
        with tempfile.TemporaryDirectory() as tmp:
            feed = write_feed(Path(tmp) / "feed", zone, times)
            b = PackBuilder(BuildOptions(region="r", built_at=BUILT_AT, start=date(2026, 3, 1), max_days=36, timezone=pack_zone, **opts))
            b.add_feed(feed, feed_id="f")
            return read_pack(b.build()), b

    def test_fixture_in_the_region_zone_is_unchanged(self):
        data, b = build(timezone="Africa/Nairobi")
        self.assertEqual(read_container(data), read_container(build()[0]))
        self.assertEqual(b.stats["converted_trips"], 0)
        self.assertNotIn("feed.0.timezone", read_pack(data).meta)

    def test_a_utc_feed_in_an_india_pack(self):
        # FlixBus India's feed says agency_timezone UTC: 03:00 UTC is 08:30 in Delhi.
        p, b = self.build_feed("UTC", [("03:00:00", "04:00:00")], "Asia/Kolkata")
        self.assertEqual(p.meta["timezone"], "Asia/Kolkata")
        self.assertEqual(p.meta["feed.0.timezone"], "UTC")
        self.assertEqual({a[2] for a in p.agencies}, {"Asia/Kolkata"})
        pat = p.patterns[0]
        self.assertEqual((pat.departure(0, 0), pat.arrival(0, 1)), (8 * 3600 + 1800, 9 * 3600 + 1800))
        self.assertEqual(departures(p)["T0"][0], datetime(2026, 3, 1, 3, 0, tzinfo=timezone.utc))
        self.assertEqual(b.stats["converted_trips"], 1)

    def test_a_trip_that_starts_before_the_pack_day_moves_to_the_day_before(self):
        # 01:30 in Nairobi (UTC+3) is 22:30 UTC the evening before; 25:10 is 22:10 UTC the same day.
        p, _ = self.build_feed("Africa/Nairobi", [("01:30:00", "02:00:00"), ("25:10:00", "25:40:00")], "UTC")
        dep = departures(p)
        # The pack starts on 1 March, so the 1 March 01:30 run (28 February 22:30 UTC) falls
        # before it; its first run in the pack is 2 March 01:30 Nairobi = 1 March 22:30 UTC.
        self.assertEqual(dep["T0"][0], datetime(2026, 3, 1, 22, 30, tzinfo=timezone.utc))
        self.assertEqual(len(dep["T0"]), 35)
        self.assertEqual(dep["T1"][0], datetime(2026, 3, 1, 22, 10, tzinfo=timezone.utc))
        self.assertEqual(len(dep["T1"]), 36)
        times = sorted(pat.departure(k, 0) for pat in p.patterns for k in range(len(pat.trips)))
        self.assertEqual(times, [22 * 3600 + 600, 22 * 3600 + 1800])
        self.assertTrue(all(t >= 0 for pat in p.patterns for prof in pat.profiles for t in prof))

    def test_dst_is_converted_per_service_day(self):
        # London (GMT, BST from 29 March 2026) into New York (EST, EDT from 8 March 2026):
        # 10:00 in London is 05:00 in New York, but 06:00 from 8 to 28 March.
        p, _ = self.build_feed("Europe/London", [("10:00:00", "11:00:00")], "America/New_York")
        from datetime import timedelta
        from zoneinfo import ZoneInfo

        dep = departures(p)["T0"]
        expected = [datetime(2026, 3, 1, 10, tzinfo=ZoneInfo("Europe/London")) + timedelta(days=n) for n in range(36)]
        self.assertEqual(dep, [e.astimezone(timezone.utc) for e in expected])
        self.assertEqual(sorted({pat.departure(k, 0) for pat in p.patterns for k in range(len(pat.trips))}), [5 * 3600, 6 * 3600])

    def test_two_feeds_in_different_zones(self):
        with tempfile.TemporaryDirectory() as tmp:
            utc = write_feed(Path(tmp) / "utc", "UTC", [("03:00:00", "04:00:00")])
            ist = write_feed(Path(tmp) / "ist", "Asia/Kolkata", [("08:30:00", "09:30:00")])
            b = PackBuilder(BuildOptions(region="r", built_at=BUILT_AT, start=date(2026, 3, 1), max_days=36, timezone="Asia/Kolkata"))
            b.add_feed(utc, feed_id="bus")
            b.add_feed(ist, feed_id="rail")
            p = read_pack(b.build())
        firsts = {pat.trips[0].gtfs_id.split(":")[0]: pat.departure(0, 0) for pat in p.patterns}
        self.assertEqual(firsts, {"bus": 8 * 3600 + 1800, "rail": 8 * 3600 + 1800})
        self.assertEqual((p.meta.get("feed.0.timezone"), p.meta.get("feed.1.timezone")), ("UTC", None))

    def test_unknown_agency_zone_leaves_the_feed_out(self):
        from orbit_transit.gtfs import GtfsError

        with tempfile.TemporaryDirectory() as tmp:
            bad = write_feed(Path(tmp) / "bad", "Mars/Olympus", [("03:00:00", "04:00:00")])
            good = write_feed(Path(tmp) / "good", "Europe/London", [("10:00:00", "11:00:00")])
            b = PackBuilder(BuildOptions(region="r", built_at=BUILT_AT, start=date(2026, 3, 1), max_days=36, timezone="Europe/London"))
            with self.assertRaisesRegex(GtfsError, "not a known time zone"):
                b.add_feed(bad, feed_id="bad")
            self.assertEqual((b.stops, b.routes, b.trips, b.agencies), ({}, {}, [], []))
            b.add_feed(good, feed_id="good")
            p = read_pack(b.build())
        self.assertEqual({s.gtfs_id.split(":")[0] for s in p.stops}, {"good"})

    def test_unknown_pack_zone_is_refused(self):
        from orbit_transit.gtfs import GtfsError

        with self.assertRaises(GtfsError):
            PackBuilder(BuildOptions(timezone="Asia/Delhi"))


if __name__ == "__main__":
    unittest.main()
