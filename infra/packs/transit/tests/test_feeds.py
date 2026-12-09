import io
import json
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

from orbit_transit import feeds
from orbit_transit.__main__ import main, read_region_env

FIXTURES = Path(__file__).resolve().parent.parent / "fixtures"
REGION_FILE = FIXTURES / "transitous-region.json"


class TransitousFeedListTest(unittest.TestCase):
    def test_resolves_static_sources(self):
        out = {s.name: s for s in feeds.parse_region_file(REGION_FILE)}
        self.assertEqual(out["Fixture-Rail"].url, "https://example.org/gtfs/rail.zip")
        self.assertEqual(out["Fixture-Rail"].license, "CC-BY-4.0")
        self.assertEqual(out["Fixture-Bus"].url, "https://files.mobilitydatabase.org/mdb-1234/latest.zip")
        self.assertEqual(out["Fixture-Tram"].url, "https://files.mobilitydatabase.org/mdb-77/latest.zip")
        self.assertEqual(out["Fixture-Metro"].url, "https://mirror.example.org/metro.zip")

    def test_skips_realtime_disabled_and_unresolvable(self):
        out = {s.name: s for s in feeds.parse_region_file(REGION_FILE)}
        self.assertIsNone(out["Fixture-Rail-RT"].url)
        self.assertIn("gtfs-rt", out["Fixture-Rail-RT"].note)
        self.assertIsNone(out["Fixture-Old"].url)
        self.assertIsNone(out["Fixture-Ferry"].url)
        self.assertIn("atlas", out["Fixture-Ferry"].note)

    def test_static_urls_dedupes(self):
        urls = feeds.static_urls(feeds.parse_region_file(REGION_FILE))
        self.assertEqual(urls.count("https://example.org/gtfs/rail.zip"), 1)
        self.assertEqual(len(urls), 4)

    def test_catalogue_and_atlas_lookups(self):
        with tempfile.TemporaryDirectory() as tmp:
            csv_path = Path(tmp) / "feeds_v2.csv"
            csv_path.write_text(
                "id,data_type,provider,urls.direct_download,urls.latest\n"
                "mdb-1234,gtfs,Fixture Bus,https://agency.example.org/bus.zip,https://cdn.example.org/mdb-1234.zip\n",
                encoding="utf-8",
            )
            atlas_dir = Path(tmp) / "atlas" / "feeds"
            atlas_dir.mkdir(parents=True)
            (atlas_dir / "example.org.dmfr.json").write_text(
                json.dumps(
                    {
                        "feeds": [
                            {"id": "f-fixture~ferry", "spec": "gtfs", "urls": {"static_current": "https://ferry.example.org/gtfs.zip"}},
                            {"id": "f-fixture~ferry~rt", "spec": "gtfs-rt", "urls": {"realtime_trip_updates": "https://x"}},
                        ]
                    }
                ),
                encoding="utf-8",
            )
            mdb = feeds.load_mdb_catalog(csv_path)
            atlas = feeds.load_atlas(Path(tmp) / "atlas")
        out = {s.name: s for s in feeds.parse_region_file(REGION_FILE, mdb, atlas)}
        self.assertEqual(out["Fixture-Bus"].url, "https://cdn.example.org/mdb-1234.zip")
        self.assertEqual(out["Fixture-Ferry"].url, "https://ferry.example.org/gtfs.zip")
        self.assertEqual(atlas, {"f-fixture~ferry": "https://ferry.example.org/gtfs.zip"})

    def test_cli_lists_urls(self):
        buf = io.StringIO()
        with redirect_stdout(buf):
            main(["feeds", "--urls-only", str(REGION_FILE)])
        self.assertEqual(buf.getvalue().split(), feeds.static_urls(feeds.parse_region_file(REGION_FILE)))


class CliTest(unittest.TestCase):
    def test_build_and_info(self):
        with tempfile.TemporaryDirectory() as tmp:
            env = Path(tmp) / "fixture-city.env"
            env.write_text('# test\nREGION_NAME="Fixture City"\nBBOX="36.70,-1.35,36.90,-1.20"\n', encoding="utf-8")
            out = Path(tmp) / "out" / "fixture-transit.bin"
            buf = io.StringIO()
            with redirect_stdout(buf):
                rc = main(["build", "-o", str(out), "--region-env", str(env), "--built-at", "2026-01-01T00:00:00Z", str(FIXTURES / "gtfs-mini")])
                self.assertEqual(rc, 0)
                main(["info", str(out)])
            text = buf.getvalue()
        self.assertIn("region: fixture-city", text)
        self.assertIn("name: Fixture City", text)
        self.assertIn("stops: 9", text)

    def test_build_from_feed_list(self):
        from orbit_transit.reader import read_pack

        with tempfile.TemporaryDirectory() as tmp:
            region_file = Path(tmp) / "xx.json"
            region_file.write_text(
                json.dumps(
                    {
                        "sources": [
                            {"name": "Fixture", "type": "http", "url": str(FIXTURES / "gtfs-mini"), "license": {"spdx-identifier": "CC0-1.0"}},
                            {"name": "Fixture-RT", "type": "url", "spec": "gtfs-rt", "url": "https://example.org/rt"},
                        ]
                    }
                ),
                encoding="utf-8",
            )
            out = Path(tmp) / "p.bin"
            with redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
                self.assertEqual(main(["build", "-o", str(out), "--feed-list", str(region_file), "--built-at", "2026-01-01T00:00:00Z"]), 0)
            p = read_pack(out.read_bytes())
        self.assertEqual(p.meta["feed.0.id"], "xx-Fixture")
        self.assertEqual(p.meta["feed.0.license"], "CC0-1.0")
        self.assertEqual(p.meta["feed.0.attribution"], "Fixture")
        self.assertTrue(p.stops[0].gtfs_id.startswith("xx-Fixture:"))

    def test_region_command(self):
        from orbit_transit.reader import read_pack

        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            (t / "feeds").mkdir()
            (t / "feeds" / "fx.json").write_text(json.dumps({"sources": [{"name": "Mini", "type": "http", "url": str(FIXTURES / "gtfs-mini"), "license": {"spdx-identifier": "CC0-1.0"}}]}), encoding="utf-8")
            (t / "regions").mkdir()
            (t / "regions" / "fixture-city.env").write_text('REGION_NAME="Fixture City"\nBBOX="36.0,-2.0,37.0,-1.0"\nTIMEZONE="Africa/Nairobi"\n', encoding="utf-8")
            (t / "regions.json").write_text(json.dumps({"fixture-city": {"transitous": ["fx"]}, "empty": {"transitous": []}}), encoding="utf-8")
            common = ["--regions-json", str(t / "regions.json"), "--regions-dir", str(t / "regions"), "--feeds-dir", str(t / "feeds"), "--cache", str(t / "cache")]
            with redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
                self.assertEqual(main(["region", "fixture-city", "-o", str(t / "out.bin")] + common), 0)
                self.assertEqual(main(["region", "nowhere", "-o", str(t / "x.bin")] + common), 2)
            p = read_pack((t / "out.bin").read_bytes())
            self.assertFalse((t / "x.bin").exists())
        self.assertEqual((p.meta["region"], p.meta["name"], p.meta["feed.0.id"]), ("fixture-city", "Fixture City", "fx-Mini"))

    def test_region_without_service_exits_3_and_writes_nothing(self):
        # A region the open feeds do not cover yet (e.g. no open GTFS for its city):
        # exit status 3, no pack, so CI and the packs pipeline can tell it from a failure.
        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            (t / "feeds").mkdir()
            (t / "feeds" / "fx.json").write_text(json.dumps({"sources": [{"name": "Mini", "type": "http", "url": str(FIXTURES / "gtfs-mini"), "license": {"spdx-identifier": "CC0-1.0"}}]}), encoding="utf-8")
            (t / "regions").mkdir()
            (t / "regions" / "elsewhere.env").write_text('REGION_NAME="Elsewhere"\nBBOX="10.0,10.0,10.1,10.1"\nTIMEZONE="Africa/Lagos"\n', encoding="utf-8")
            (t / "regions.json").write_text(json.dumps({"elsewhere": {"transitous": ["fx"]}, "unprofiled": {"transitous": ["fx"]}}), encoding="utf-8")
            common = ["--regions-json", str(t / "regions.json"), "--regions-dir", str(t / "regions"), "--feeds-dir", str(t / "feeds"), "--cache", str(t / "cache")]
            err = io.StringIO()
            with redirect_stdout(io.StringIO()), redirect_stderr(err):
                self.assertEqual(main(["region", "elsewhere", "-o", str(t / "e.bin")] + common), 3)
                self.assertEqual(main(["region", "unprofiled", "-o", str(t / "u.bin")] + common), 2)
            self.assertFalse((t / "e.bin").exists())
            self.assertFalse((t / "u.bin").exists())
        self.assertIn("no pack written", err.getvalue())
        self.assertIn("missing region profile", err.getvalue())

    def test_unloadable_feeds_exit_4_not_3(self):
        # Feeds that cannot be read must not pass for "no service in the region".
        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            out = t / "p.bin"
            with redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
                self.assertEqual(main(["build", "-o", str(out), str(t / "missing-feed.zip")]), 4)
                # the feed list file itself is missing
                (t / "regions").mkdir()
                (t / "regions" / "r.env").write_text('BBOX="0,0,1,1"\nTIMEZONE="UTC"\n', encoding="utf-8")
                (t / "regions.json").write_text(json.dumps({"r": {"transitous": ["zz"]}}), encoding="utf-8")
                common = ["--regions-json", str(t / "regions.json"), "--regions-dir", str(t / "regions"), "--feeds-dir", str(t / "feeds"), "--cache", str(t / "cache")]
                self.assertEqual(main(["region", "r", "-o", str(out)] + common), 4)
            self.assertFalse(out.exists())

    def _region_dir(self, t: Path, conf: dict) -> list[str]:
        (t / "regions").mkdir()
        (t / "regions" / "fixture-city.env").write_text('REGION_NAME="Fixture City"\nBBOX="36.0,-2.0,37.0,-1.0"\nTIMEZONE="Africa/Nairobi"\n', encoding="utf-8")
        (t / "regions.json").write_text(json.dumps(conf), encoding="utf-8")
        return ["--regions-json", str(t / "regions.json"), "--regions-dir", str(t / "regions"), "--cache", str(t / "cache"),
                "--built-at", "2026-03-03T10:00:00Z"]

    def test_region_with_direct_feeds_and_mirrors(self):
        # regions.json "feeds": the first mirror is down, the second (a local copy) is used.
        from orbit_transit.reader import read_pack

        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            feed = {"name": "Mini", "tag": "xx-Mini", "license": "CC0-1.0", "attribution": "Mini Transit",
                    "urls": ["http://127.0.0.1:9/gtfs.zip", str(FIXTURES / "gtfs-mini")]}
            common = self._region_dir(t, {"fixture-city": {"feeds": [feed]}})
            err = io.StringIO()
            with redirect_stdout(io.StringIO()), redirect_stderr(err):
                rc = main(["region", "fixture-city", "-o", str(t / "out.bin"), "--start", "yesterday", "--days", "28"] + common)
            self.assertEqual(rc, 0, err.getvalue())
            p = read_pack((t / "out.bin").read_bytes())
        self.assertEqual((p.meta["feed.0.id"], p.meta["feed.0.license"], p.meta["attribution"]), ("xx-Mini", "CC0-1.0", "Mini Transit"))
        self.assertEqual((p.meta["start_date"], p.meta["end_date"], p.num_days), ("2026-03-02", "2026-03-29", 28))
        self.assertTrue(p.stops[0].gtfs_id.startswith("xx-Mini:"))

    def test_region_with_local_gtfs_instead_of_its_feeds(self):
        # --gtfs replaces the configured feeds (offline tests); the region need not be in regions.json.
        from orbit_transit.reader import read_pack

        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            common = self._region_dir(t, {"fixture-city": {"feeds": [{"name": "Down", "url": "http://127.0.0.1:9/x.zip"}]}})
            (t / "regions" / "elsewhere.env").write_text('REGION_NAME="Elsewhere"\nBBOX="10.0,10.0,10.1,10.1"\nTIMEZONE="Africa/Lagos"\n', encoding="utf-8")
            with redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
                self.assertEqual(main(["region", "fixture-city", "-o", str(t / "a.bin"), "--gtfs", str(FIXTURES / "gtfs-mini")] + common), 0)
                # outside the fixture's area: no service, no file
                self.assertEqual(main(["region", "elsewhere", "-o", str(t / "e.bin"), "--gtfs", str(FIXTURES / "gtfs-mini")] + common), 3)
            p = read_pack((t / "a.bin").read_bytes())
            self.assertFalse((t / "e.bin").exists())
        self.assertEqual((p.meta["region"], p.meta["feed.0.id"]), ("fixture-city", "gtfs-mini"))

    def test_size_budget_shrinks_the_window_or_writes_nothing(self):
        from orbit_transit.reader import read_pack

        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            args = ["build", str(FIXTURES / "gtfs-mini"), "--start", "2026-03-02", "--built-at", "2026-03-03T00:00:00Z"]
            with redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
                self.assertEqual(main(args + ["-o", str(t / "week.bin"), "--days", "7"]), 0)
                week = (t / "week.bin").stat().st_size
                err = io.StringIO()
                with redirect_stderr(err):
                    self.assertEqual(main(args + ["-o", str(t / "fit.bin"), "--days", "112", "--max-bytes", str(week)]), 0)
                self.assertIn("over the", err.getvalue())
                self.assertEqual(main(args + ["-o", str(t / "none.bin"), "--days", "28", "--max-bytes", "100"]), 5)
            p = read_pack((t / "fit.bin").read_bytes())
            self.assertLessEqual((t / "fit.bin").stat().st_size, week)
            self.assertFalse((t / "none.bin").exists())
        self.assertLess(p.num_days, 112)

    def _feeds_dir(self, t: Path, sources: list[dict]) -> None:
        (t / "feeds").mkdir()
        (t / "feeds" / "fx.json").write_text(json.dumps({"sources": sources}), encoding="utf-8")

    def test_only_feeds_with_an_open_licence_go_into_the_pack(self):
        from orbit_transit.reader import read_pack

        mini = str(FIXTURES / "gtfs-mini")
        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            self._feeds_dir(t, [
                {"name": "Open", "type": "http", "url": mini, "license": {"spdx-identifier": "CC-BY-4.0"}},
                {"name": "ByUrl", "type": "http", "url": mini + "/.", "license": {"url": "https://creativecommons.org/publicdomain/zero/1.0/"}},
                {"name": "None", "type": "http", "url": mini + "/./."},
                {"name": "NonCommercial", "type": "http", "url": mini + "/././.", "license": {"spdx-identifier": "CC-BY-NC-4.0"}},
            ])
            common = self._region_dir(t, {"fixture-city": {"transitous": ["fx"]}}) + ["--feeds-dir", str(t / "feeds")]
            err = io.StringIO()
            out = io.StringIO()
            with redirect_stdout(out), redirect_stderr(err):
                self.assertEqual(main(["region", "fixture-city", "-o", str(t / "out.bin")] + common), 0)
            p = read_pack((t / "out.bin").read_bytes())
        ids = [(p.meta[f"feed.{i}.id"], p.meta[f"feed.{i}.license"]) for i in range(int(p.meta["feeds"]))]
        self.assertEqual(ids, [("fx-Open", "CC-BY-4.0"), ("fx-ByUrl", "CC0-1.0")])
        self.assertIn("feed fx-None: left out: no licence is on the open-licence list", err.getvalue())
        self.assertIn("feed fx-NonCommercial: left out: licence 'CC-BY-NC-4.0' is not on the open-licence list", err.getvalue())
        self.assertIn("2 feed(s) left out for their licence", out.getvalue())

    def test_no_feed_with_an_open_licence_writes_no_pack(self):
        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            self._feeds_dir(t, [{"name": "None", "type": "http", "url": str(FIXTURES / "gtfs-mini")}])
            common = self._region_dir(t, {"fixture-city": {"transitous": ["fx"]}}) + ["--feeds-dir", str(t / "feeds")]
            err = io.StringIO()
            with redirect_stdout(io.StringIO()), redirect_stderr(err):
                self.assertEqual(main(["region", "fixture-city", "-o", str(t / "out.bin")] + common), 3)
            self.assertFalse((t / "out.bin").exists())
        self.assertIn("none of the 1 feed(s) has an open licence", err.getvalue())

    def test_feed_licenses_records_a_licence_the_catalogue_lacks(self):
        from orbit_transit.reader import read_pack

        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            self._feeds_dir(t, [{"name": "Mini", "type": "http", "url": str(FIXTURES / "gtfs-mini")}])
            conf = {"fixture-city": {"transitous": ["fx"], "feed_licenses": {
                "fx-Mini": {"license": "CC-BY-4.0", "license_url": "https://example.org/terms"}}}}
            common = self._region_dir(t, conf) + ["--feeds-dir", str(t / "feeds")]
            with redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
                self.assertEqual(main(["region", "fixture-city", "-o", str(t / "out.bin")] + common), 0)
            p = read_pack((t / "out.bin").read_bytes())
            self.assertEqual(p.meta["feed.0.license"], "CC-BY-4.0")
            # Without the URL it was read from, the record does not count.
            conf["fixture-city"]["feed_licenses"]["fx-Mini"].pop("license_url")
            (t / "regions.json").write_text(json.dumps(conf), encoding="utf-8")
            err = io.StringIO()
            with redirect_stdout(io.StringIO()), redirect_stderr(err):
                self.assertEqual(main(["region", "fixture-city", "-o", str(t / "x.bin")] + common), 3)
        self.assertIn("needs a license and the license_url", err.getvalue())

    def test_require_all_feeds(self):
        # CI, for a region already published with transit: one feed that cannot be loaded
        # writes no pack (exit 4), so the published one stays; without the flag the rest is used.
        mini = str(FIXTURES / "gtfs-mini")
        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            self._feeds_dir(t, [
                {"name": "Mini", "type": "http", "url": mini, "license": {"spdx-identifier": "CC0-1.0"}},
                {"name": "Gone", "type": "http", "url": str(t / "gone.zip"), "license": {"spdx-identifier": "CC0-1.0"}},
            ])
            common = self._region_dir(t, {"fixture-city": {"transitous": ["fx", "missing-list"]}}) + ["--feeds-dir", str(t / "feeds")]
            err = io.StringIO()
            with redirect_stdout(io.StringIO()), redirect_stderr(err):
                self.assertEqual(main(["region", "fixture-city", "-o", str(t / "a.bin")] + common), 0)
                self.assertEqual(main(["region", "fixture-city", "-o", str(t / "b.bin"), "--require-all-feeds"] + common), 4)
            self.assertTrue((t / "a.bin").exists())
            self.assertFalse((t / "b.bin").exists())
        self.assertIn("2 feed(s) or feed list(s) could not be loaded", err.getvalue())

    def test_region_needs_its_time_zone_and_converts_feeds_into_it(self):
        from orbit_transit.reader import read_pack

        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            self._feeds_dir(t, [{"name": "Mini", "type": "http", "url": str(FIXTURES / "gtfs-mini"), "license": {"spdx-identifier": "CC0-1.0"}}])
            common = self._region_dir(t, {"fixture-city": {"transitous": ["fx"]}}) + ["--feeds-dir", str(t / "feeds")]
            env = t / "regions" / "fixture-city.env"
            env.write_text('REGION_NAME="Fixture City"\nBBOX="36.0,-2.0,37.0,-1.0"\n', encoding="utf-8")
            err = io.StringIO()
            with redirect_stdout(io.StringIO()), redirect_stderr(err):
                self.assertEqual(main(["region", "fixture-city", "-o", str(t / "a.bin")] + common), 2)
                env.write_text('BBOX="36.0,-2.0,37.0,-1.0"\nTIMEZONE="Africa/Nairobbi"\n', encoding="utf-8")
                self.assertEqual(main(["region", "fixture-city", "-o", str(t / "a.bin")] + common), 2)
                env.write_text('BBOX="36.0,-2.0,37.0,-1.0"\nTIMEZONE="Asia/Kolkata"\n', encoding="utf-8")
                self.assertEqual(main(["region", "fixture-city", "-o", str(t / "a.bin")] + common), 0)
            p = read_pack((t / "a.bin").read_bytes())
            # The release check (infra/scripts/packs_manifest.py) accepts the converted pack.
            script = FIXTURES.parents[2] / "scripts" / "packs_manifest.py"
            if script.exists():
                import importlib.util

                spec = importlib.util.spec_from_file_location("packs_manifest", script)
                pm = importlib.util.module_from_spec(spec)
                spec.loader.exec_module(pm)
                self.assertEqual(pm.check_transit(str(t / "a.bin"), "fixture-city"), [])
        self.assertIn("the region needs its IANA time zone", err.getvalue())
        self.assertEqual((p.meta["timezone"], p.meta["feed.0.timezone"]), ("Asia/Kolkata", "Africa/Nairobi"))
        self.assertEqual({a[2] for a in p.agencies}, {"Asia/Kolkata"})

    def test_every_transit_region_names_its_time_zone(self):
        from zoneinfo import ZoneInfo

        root = FIXTURES.parent
        regions = json.loads((root / "regions.json").read_text(encoding="utf-8"))
        for rid in (r for r in regions if not r.startswith("_")):
            env = root.parent.parent / "regions" / f"{rid}.env"
            tz = read_region_env(env).get("TIMEZONE", "")
            self.assertTrue(tz, f"{env} has no TIMEZONE")
            ZoneInfo(tz)

    def test_open_licence_list(self):
        ok = {"CC0-1.0": "CC0-1.0", "cc-by-4.0": "CC-BY-4.0", "ODbL-1.0": "ODbL-1.0", "OGL-UK-3.0": "OGL-UK-3.0",
              "https://creativecommons.org/licenses/by-sa/4.0/deed.en": "CC-BY-SA-4.0",
              "http://www.opendatacommons.org/licenses/odbl/1.0/": "ODbL-1.0", "MIT": "MIT"}
        for text, spdx in ok.items():
            self.assertEqual(feeds.open_license(text), spdx, text)
        for text in ("", " ", "CC-BY-NC-4.0", "CC-BY-ND-4.0", "proprietary", "https://example.org/terms", "See website"):
            self.assertEqual(feeds.open_license(text), "", text)
        self.assertTrue(all(url.startswith("https://") for url in feeds.OPEN_LICENSES.values()))

    def test_region_env_parser(self):
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp) / "x.env"
            p.write_text('REGION_NAME="São Paulo"\nBBOX="-46.9,-23.8,-46.3,-23.4"\nEMPTY=""\nBARE=value\n', encoding="utf-8")
            env = read_region_env(p)
        self.assertEqual(env, {"REGION_NAME": "São Paulo", "BBOX": "-46.9,-23.8,-46.3,-23.4", "EMPTY": "", "BARE": "value"})


TOEI_CREDIT = "Bureau of Transportation, Tokyo Metropolitan Government / Association for Open Data of Public Transportation"
TOEI_FEEDS = [
    ("jp-Toei-Train", ["https://api-public.odpt.org/api/v4/files/Toei/data/Toei-Train-GTFS.zip"]),
    ("jp-Toei-Bus", ["https://api-public.odpt.org/api/v4/files/Toei/data/ToeiBus-GTFS.zip"]),
]


class TokyoFeedsTest(unittest.TestCase):
    """Tokyo: Toei's own CC BY 4.0 feeds only; tokyo-rail (and every unlicensed jp feed) stays out."""

    JP_LIST = FIXTURES / "transitous" / "jp.json"

    def _conf(self) -> dict:
        regions = json.loads((FIXTURES.parent / "regions.json").read_text(encoding="utf-8"))
        return regions["tokyo"]

    def _resolve(self, conf: dict, feed_list: Path | None = None) -> tuple[list, list, str]:
        from orbit_transit.__main__ import licensed, region_jobs

        err = io.StringIO()
        with redirect_stderr(err):
            keep, skipped = licensed(region_jobs("tokyo", conf, [str(feed_list or self.JP_LIST)]))
        return keep, skipped, err.getvalue()

    def test_tokyo_resolves_to_exactly_the_toei_feeds(self):
        conf = self._conf()
        self.assertEqual(conf["transitous"], ["jp"])
        keep, skipped, _ = self._resolve(conf)
        self.assertEqual([(j.feed_id, j.sources) for j in keep], TOEI_FEEDS)
        self.assertEqual({j.feed_id for j in skipped}, {"jp-japan-rail", "jp-jbda-fixture-community-bus"})

    def test_tokyo_rail_is_excluded(self):
        conf = self._conf()
        self.assertTrue(conf["exclude_feeds"]["jp-tokyo-rail"].strip())
        # It would pass on its list's MIT label alone, so it must be the exclusion that keeps it out.
        self.assertEqual(feeds.open_license("MIT"), "MIT")
        keep, skipped, err = self._resolve(conf)
        self.assertNotIn("jp-tokyo-rail", {j.feed_id for j in keep + skipped})
        self.assertFalse(any("mkuran.pl" in s for j in keep for s in j.sources))
        self.assertIn("feed jp-tokyo-rail: left out: excluded in regions.json (Its MIT label", err)
        # Every exclusion in regions.json says why.
        regions = json.loads((FIXTURES.parent / "regions.json").read_text(encoding="utf-8"))
        for rid, rc in regions.items():
            for tag, why in (rc.get("exclude_feeds") or {}).items() if isinstance(rc, dict) else ():
                self.assertTrue(str(why).strip(), f"{rid}: exclude_feeds {tag} has no reason")

    def test_toei_licence_is_accepted(self):
        conf = self._conf()
        for f in conf["feeds"]:
            self.assertEqual(f["license"], "CC-BY-4.0")
            self.assertTrue(f["license_url"].startswith("https://ckan.odpt.org/dataset/"), f["license_url"])
            self.assertTrue(f["urls"][0].startswith("https://api-public.odpt.org/"))
        keep, _, _ = self._resolve(conf)
        self.assertEqual({j.license for j in keep}, {"CC-BY-4.0"})

    def test_toei_feeds_replace_the_lists_entries_even_once_labelled(self):
        # Should Transitous label its Toei entries later, the regions.json downloads stay the only copies.
        doc = json.loads(self.JP_LIST.read_text(encoding="utf-8"))
        for src in doc["sources"]:
            if src["name"].startswith("Toei-"):
                src["license"] = {"spdx-identifier": "CC-BY-4.0"}
        with tempfile.TemporaryDirectory() as tmp:
            jp = Path(tmp) / "jp.json"
            jp.write_text(json.dumps(doc), encoding="utf-8")
            keep, _, err = self._resolve(self._conf(), jp)
        self.assertEqual([(j.feed_id, j.sources) for j in keep], TOEI_FEEDS)
        self.assertIn("Toei-Bus: replaced by the regions.json feed jp-Toei-Bus", err)

    def test_attribution_reaches_the_pack(self):
        from orbit_transit.reader import read_pack

        conf = self._conf()
        keep, _, _ = self._resolve(conf)
        self.assertEqual({j.label for j in keep}, {TOEI_CREDIT})
        # Tokyo's own feed entries, with the downloads swapped for the fixture GTFS.
        mini = str(FIXTURES / "gtfs-mini")
        local = [dict(f, urls=[mini + "/." * i]) for i, f in enumerate(conf["feeds"])]
        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            common = CliTest._region_dir(self, t, {"fixture-city": dict(conf, feeds=local, transitous=[])})
            err = io.StringIO()
            with redirect_stdout(io.StringIO()), redirect_stderr(err):
                rc = main(["region", "fixture-city", "-o", str(t / "out.bin")] + common)
            self.assertEqual(rc, 0, err.getvalue())
            p = read_pack((t / "out.bin").read_bytes())
        got = [(p.meta[f"feed.{i}.id"], p.meta[f"feed.{i}.license"], p.meta[f"feed.{i}.attribution"]) for i in range(int(p.meta["feeds"]))]
        self.assertEqual(got, [("jp-Toei-Train", "CC-BY-4.0", TOEI_CREDIT), ("jp-Toei-Bus", "CC-BY-4.0", TOEI_CREDIT)])
        # The pack-wide line the app shows under every transit result.
        self.assertEqual(p.meta["attribution"], TOEI_CREDIT)


if __name__ == "__main__":
    unittest.main()
