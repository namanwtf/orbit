#!/usr/bin/env python3
"""Tests for the download retries (config.sh `download`) and the fallbacks of
download-osm.sh, with a stand-in curl on PATH: no network. Standard library
only; needs bash.

    python3 -I infra/scripts/test_download_osm.py
"""
import os
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
INFRA = os.path.dirname(HERE)
CONFIG = os.path.join(HERE, "config.sh")

# A stand-in for curl. Per host (geofabrik, otherwise openstreetmap.fr) the
# variable STUB_GEOFABRIK / STUB_OSMFR lists what each request does, comma-
# separated, the last one repeating: "ok" (write the file, HTTP 200), an HTTP
# status (curl exit 22) or a curl exit status (e.g. 7: failed to connect).
# Checksum requests (.md5) always fail: no checksum published. HEAD requests
# (-I) answer with Content-Length $STUB_SIZE when set. openstreetmap.fr
# polygons (.poly) come from $STUB_DIR/polys/<path with _ for />.poly (HTTP
# 404 when there is none), or all do what STUB_OSMFR_POLY says.
CURL = r"""#!/usr/bin/env bash
out="" hdr="" url="" head=0
while [[ $# -gt 0 ]]; do
  case "$1" in
    -o) out="$2"; shift 2 ;;
    -D) hdr="$2"; shift 2 ;;
    -w | -C | --connect-timeout | --speed-limit | --speed-time | --max-time) shift 2 ;;
    -I | -[a-zA-Z]*I*) head=1; shift ;;
    -*) shift ;;
    *) url="$1"; shift ;;
  esac
done
if [[ "$head" == 1 ]]; then
  echo "HEAD $url" >> "$STUB_DIR/calls"
  printf 'HTTP/1.1 200 OK\r\n'
  if [[ -n "${STUB_SIZE:-}" ]]; then printf 'Content-Length: %s\r\n' "$STUB_SIZE"; fi
  printf '\r\n'
  exit 0
fi
echo "$url" >> "$STUB_DIR/calls"
case "$url" in *.md5) exit 22 ;; esac
case "$url" in
  */polygons/*.poly)
    if [[ -n "${STUB_OSMFR_POLY:-}" ]]; then printf 000; exit "$STUB_OSMFR_POLY"; fi
    p="${url#*/polygons/}"
    f="$STUB_DIR/polys/${p//\//_}"
    if [[ -f "$f" ]]; then cp "$f" "$out"; printf 200; exit 0; fi
    printf 404
    exit 22 ;;
esac
case "$url" in *geofabrik*) key=GEOFABRIK ;; *) key=OSMFR ;; esac
var="STUB_$key"
IFS=, read -ra plan <<< "${!var:-ok}"
n="$(cat "$STUB_DIR/n_$key" 2>/dev/null || echo 0)"
echo $((n + 1)) > "$STUB_DIR/n_$key"
if [[ "$n" -ge "${#plan[@]}" ]]; then n=$((${#plan[@]} - 1)); fi
act="${plan[$n]}"
case "$act" in
  ok)
    printf 'osm data from %s\n' "$url" > "$out"
    if [[ -n "$hdr" ]]; then printf 'HTTP/1.1 200 OK\r\n\r\n' > "$hdr"; fi
    printf 200 ;;
  [1-9][0-9][0-9])
    if [[ -n "$hdr" ]]; then printf 'HTTP/1.1 %s X\r\nRetry-After: %s\r\n\r\n' "$act" "${STUB_RETRY_AFTER:-0}" > "$hdr"; fi
    printf %s "$act"
    exit 22 ;;
  *)
    printf 000
    exit "$act" ;;
esac
"""


# `osmium fileinfo -e -j` of a clip, for the clip check (region_checks.py clip):
# STUB_FILEINFO when set, else a clip with data all over the region.
FILEINFO = r"""if [[ "$1" == fileinfo && " $* " == *" -j "* ]]; then
  if [[ -n "${STUB_FILEINFO:-}" ]]; then printf '%s\n' "$STUB_FILEINFO"; exit 0; fi
  echo '{"data": {"bbox": [-180, -90, 180, 90], "count": {"nodes": 9, "ways": 3}}}'
  exit 0
fi
"""


class StubTest(unittest.TestCase):
    """Stand-in curl (and osmium) on PATH, a scratch data directory."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.d = self.tmp.name
        self.bin = os.path.join(self.d, "bin")
        os.makedirs(self.bin)
        with open(os.path.join(self.bin, "curl"), "w", encoding="utf-8") as f:
            f.write(CURL)
        # No osmium here: download-osm.sh only reads a timestamp with it (clip-region.sh
        # checks the clip with fileinfo).
        with open(os.path.join(self.bin, "osmium"), "w", encoding="utf-8") as f:
            f.write("#!/usr/bin/env bash\n" + FILEINFO + "exit 1\n")
        for name in ("curl", "osmium"):
            os.chmod(os.path.join(self.bin, name), 0o755)
        self.data = os.path.join(self.d, "data")
        self.env = {"PATH": self.bin + os.pathsep + os.environ.get("PATH", "/usr/bin:/bin"), "STUB_DIR": self.d,
                    "DATA_DIR": self.data, "CATALOG_DIR": os.path.join(self.d, "catalog"),
                    "DOWNLOAD_BACKOFF_SECONDS": "0", "HOME": self.d}

    def tearDown(self):
        self.tmp.cleanup()

    def calls(self):
        path = os.path.join(self.d, "calls")
        if not os.path.exists(path):
            return []
        with open(path, encoding="utf-8") as f:
            return [line.strip() for line in f if not line.strip().endswith(".md5") and not line.startswith("HEAD ")]

    def bash(self, script, **env):
        e = dict(self.env, REGION="test", BBOX="0,0,1,1", OSM_EXTRACT_URL="https://download.geofabrik.de/x-latest.osm.pbf")
        e.update(env)
        return subprocess.run(["bash", "-c", f'source "{CONFIG}"; {script}'], capture_output=True, text=True, env=e)

    def osm(self, region, **env):
        e = dict(self.env, REGION=region, DOWNLOAD_ATTEMPTS="2")
        e.update(env)
        return subprocess.run(["bash", os.path.join(HERE, "download-osm.sh")], capture_output=True, text=True, env=e)


class DownloadTest(StubTest):
    def test_retries_connection_errors_then_succeeds(self):
        url = "https://download.geofabrik.de/africa/kenya-latest.osm.pbf"
        dest = os.path.join(self.d, "kenya.osm.pbf")
        p = self.bash(f'download "{url}" "{dest}"', STUB_GEOFABRIK="7,7,503,ok")
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertEqual(self.calls(), [url] * 4)
        with open(dest, encoding="utf-8") as f:
            self.assertIn("kenya", f.read())
        self.assertIn("curl exit 7", p.stderr)
        self.assertIn("HTTP 503", p.stderr)
        self.assertIn("try 4 of 6", p.stderr)
        self.assertFalse(os.path.exists(dest + ".headers"))

    def test_gives_up_after_the_last_try(self):
        dest = os.path.join(self.d, "kenya.osm.pbf")
        p = self.bash(f'download "https://download.geofabrik.de/africa/kenya-latest.osm.pbf" "{dest}"',
                      STUB_GEOFABRIK="7")
        self.assertNotEqual(p.returncode, 0)
        self.assertEqual(len(self.calls()), 6)
        self.assertIn("after 6 tries", p.stderr)
        self.assertFalse(os.path.exists(dest))
        p = self.bash(f'download "https://download.geofabrik.de/x-latest.osm.pbf" "{dest}"', STUB_GEOFABRIK="429",
                      DOWNLOAD_ATTEMPTS="3")
        self.assertNotEqual(p.returncode, 0)
        self.assertIn("HTTP 429) after 3 tries", p.stderr)

    def test_source_checksums_are_checked_or_recorded(self):
        import hashlib
        f = os.path.join(self.d, "water_polygons.parquet")
        with open(f, "wb") as out:
            out.write(b"water")
        sha = hashlib.sha256(b"water").hexdigest()
        # No expected checksum: printed and kept next to the file.
        p = self.bash(f'source_sha256 "{f}" ""')
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertIn(f"water_polygons.parquet sha256 {sha}", p.stderr)
        with open(f + ".sha256", encoding="utf-8") as rec:
            self.assertEqual(rec.read().strip(), sha)
        p = self.bash(f'source_sha256 "{f}" "{sha.upper()}"')
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertIn("(as expected)", p.stderr)
        p = self.bash(f'source_sha256 "{f}" "1234"')
        self.assertNotEqual(p.returncode, 0)
        self.assertIn("not 64 hex digits", p.stderr)
        self.assertTrue(os.path.exists(f))
        # A different file is deleted and the build stops.
        p = self.bash(f'source_sha256 "{f}" "{"0" * 64}"')
        self.assertNotEqual(p.returncode, 0)
        self.assertIn(f"has sha256 {sha}, expected {'0' * 64}", p.stderr)
        self.assertFalse(os.path.exists(f))
        self.assertFalse(os.path.exists(f + ".sha256"))

    def test_planetiler_is_pinned(self):
        p = self.bash('echo "$PLANETILER_IMAGE"')
        self.assertRegex(p.stdout.strip(), r"^ghcr\.io/onthegomap/planetiler:\d+\.\d+\.\d+@sha256:[0-9a-f]{64}$")

    def test_other_http_errors_are_not_retried(self):
        dest = os.path.join(self.d, "nowhere.osm.pbf")
        p = self.bash(f'download "https://download.geofabrik.de/nowhere-latest.osm.pbf" "{dest}"', STUB_GEOFABRIK="404")
        self.assertNotEqual(p.returncode, 0)
        self.assertEqual(len(self.calls()), 1)
        self.assertIn("HTTP 404; not retried", p.stderr)

    def test_backoff(self):
        # Defaults: 6 tries, waits of 15, 30, 60, 120, 240 s plus up to half
        # again: ~8-12 minutes in all, each wait at most 300 s plus jitter.
        script = ('total=0; for n in 1 2 3 4 5; do w="$(download_wait "$n")"; echo "$w"; total=$((total + w)); done; '
                  'echo "$total"; echo "$DOWNLOAD_ATTEMPTS"; download_wait 1 120; download_wait 1 9999; download_wait 1 x')
        for _ in range(20):
            p = self.bash(script, DOWNLOAD_BACKOFF_SECONDS="15")
            self.assertEqual(p.returncode, 0, p.stderr)
            out = [int(v) for v in p.stdout.split()[:7]]
            waits, total, attempts = out[:5], out[5], out[6]
            for base, w in zip((15, 30, 60, 120, 240), waits):
                self.assertTrue(base <= w <= base * 3 // 2, (base, w))
            self.assertTrue(465 <= total <= 700, total)
            self.assertEqual(attempts, 6)
            after = p.stdout.split()[7:]
            self.assertEqual(after[0], "120")    # Retry-After longer than the backoff
            self.assertEqual(after[1], "300")    # … but never more than the maximum
            self.assertTrue(15 <= int(after[2]) <= 22)
        # Retry-After from the response headers is honoured.
        hdr = os.path.join(self.d, "h")
        with open(hdr, "w", encoding="utf-8") as f:
            f.write("HTTP/1.1 302 Found\r\nLocation: x\r\n\r\nHTTP/1.1 429 Too Many\r\nRetry-After: 42\r\n\r\n")
        p = self.bash(f'retry_after "{hdr}"; retry_after "{hdr}.missing"; echo end')
        self.assertEqual(p.stdout.split(), ["42", "end"])

    def write_catalog_profile(self, rid, url, parent):
        regions = os.path.join(self.d, "catalog", "regions")
        os.makedirs(regions, exist_ok=True)
        with open(os.path.join(regions, rid + ".env"), "w", encoding="utf-8") as f:
            f.write(f'REGION_NAME="{rid}"\nBBOX="33.9,-4.7,41.9,5.0"\nOSM_EXTRACT_URL="{url}"\nOSMFR_PATHS=""\n'
                    f'OSM_FALLBACK="parent"\nOSM_PARENT_EXTRACT_URL="{parent}"\nCLIP="0"\n')

    def test_catalog_region_without_cached_parent_fails_clearly(self):
        self.write_catalog_profile("kenya", "https://download.geofabrik.de/africa/kenya-latest.osm.pbf",
                                   "https://download.geofabrik.de/africa-latest.osm.pbf")
        p = self.osm("kenya", STUB_GEOFABRIK="7")
        self.assertNotEqual(p.returncode, 0)
        self.assertIn("could not download https://download.geofabrik.de/africa/kenya-latest.osm.pbf, and its parent "
                      "extract (https://download.geofabrik.de/africa-latest.osm.pbf) is not on disk", p.stderr)
        self.assertIn("no openstreetmap.fr fallback", p.stderr)
        self.assertNotIn("no OSMFR_PATHS", p.stderr)
        # Only the region's extract was tried: the parent is never downloaded.
        self.assertEqual(set(self.calls()), {"https://download.geofabrik.de/africa/kenya-latest.osm.pbf"})

    def test_catalog_region_uses_a_verified_cached_parent(self):
        self.write_catalog_profile("india-southern-zone",
                                   "https://download.geofabrik.de/asia/india/southern-zone-latest.osm.pbf",
                                   "https://download.geofabrik.de/asia/india-latest.osm.pbf")
        sources = os.path.join(self.data, "sources")
        os.makedirs(sources)
        parent = os.path.join(sources, "osm-download.geofabrik.de_asia_india-latest.osm.pbf")
        with open(parent, "w", encoding="utf-8") as f:
            f.write("india\n")
        # No checksum recorded: not used.
        p = self.osm("india-southern-zone", STUB_GEOFABRIK="7")
        self.assertNotEqual(p.returncode, 0)
        self.assertIn("has no matching checksum", p.stderr)
        subprocess.run(["bash", "-c", f'md5sum "{parent}" > "{parent}.md5"'], check=True)
        p = self.osm("india-southern-zone", STUB_GEOFABRIK="7")
        self.assertEqual(p.returncode, 0, p.stderr)
        src = os.path.join(sources, "india-southern-zone-source.osm.pbf")
        self.assertEqual(os.readlink(src), os.path.basename(parent))
        with open(src + ".txt", encoding="utf-8") as f:
            self.assertEqual(f.read().strip(), "parent")
        self.assertIn("using the parent extract", p.stderr)
        # Too old for OSM_MAX_AGE_DAYS: not used.
        os.utime(parent, (0, 0))
        p = self.osm("india-southern-zone", STUB_GEOFABRIK="7", OSM_MAX_AGE_DAYS="7")
        self.assertNotEqual(p.returncode, 0)
        self.assertIn("older than 7 days", p.stderr)

    def test_hand_written_profile_still_falls_back_to_openstreetmap_fr(self):
        p = self.osm("nairobi", STUB_GEOFABRIK="7", STUB_OSMFR="ok")
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertIn("Geofabrik unreachable, falling back to openstreetmap.fr", p.stderr)
        self.assertEqual(self.calls(), ["https://download.geofabrik.de/africa/kenya-latest.osm.pbf"] * 2 +
                         ["https://download.openstreetmap.fr/extracts/africa/kenya.osm.pbf"])
        src = os.path.join(self.data, "sources", "nairobi-source.osm.pbf")
        self.assertEqual(os.readlink(src), "osmfr-africa_kenya.osm.pbf")

    def test_clip_uses_the_box_for_a_parent_source(self):
        # clip-region.sh switches a CLIP=0 region to a box clip when the source
        # is the parent extract (osmium is the stand-in here, so the clip
        # itself fails; the log shows the decision).
        self.write_catalog_profile("kenya", "https://download.geofabrik.de/africa/kenya-latest.osm.pbf", "")
        sources = os.path.join(self.data, "sources")
        os.makedirs(sources)
        with open(os.path.join(sources, "parent.osm.pbf"), "w", encoding="utf-8") as f:
            f.write("x\n")
        os.symlink("parent.osm.pbf", os.path.join(sources, "kenya-source.osm.pbf"))
        with open(os.path.join(sources, "kenya-source.osm.pbf.txt"), "w", encoding="utf-8") as f:
            f.write("parent\n")
        e = dict(self.env, REGION="kenya")
        p = subprocess.run(["bash", os.path.join(HERE, "clip-region.sh")], capture_output=True, text=True, env=e)
        self.assertIn("clipping to BBOX", p.stderr)
        with open(os.path.join(sources, "kenya-source.osm.pbf.txt"), "w", encoding="utf-8") as f:
            f.write("geofabrik\n")
        p = subprocess.run(["bash", os.path.join(HERE, "clip-region.sh")], capture_output=True, text=True, env=e)
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertIn("CLIP=0: the source extract is the region", p.stderr)
        with open(os.path.join(self.data, "osm", "kenya.source"), encoding="utf-8") as f:
            self.assertEqual(f.read().split(), ["fallback=0", "clip=none"])


# A stand-in for osmium: logs each call's arguments (one line per call) and
# writes the -o file; `fileinfo` fails (no timestamp).
OSMIUM = r"""#!/usr/bin/env bash
echo "$*" >> "$STUB_DIR/osmium"
""" + FILEINFO + r"""
[[ "$1" == fileinfo ]] && exit 1
while [[ $# -gt 0 ]]; do
  if [[ "$1" == -o ]]; then printf 'osmium %s\n' "$2" > "$2"; fi
  shift
done
exit 0
"""


def rect_poly(name, w, s, e, n):
    return f"{name}\n1\n\t{w}\t{s}\n\t{e}\t{s}\n\t{e}\t{n}\n\t{w}\t{n}\n\t{w}\t{s}\nEND\nEND\n"


class CatalogFallbackTest(StubTest):
    """World-catalog regions: Geofabrik, then the smallest openstreetmap.fr
    extract whose polygon contains the region's, cut along the region's
    polygon; stand-ins for curl and osmium."""

    JP = "https://download.geofabrik.de/asia/japan/chugoku-latest.osm.pbf"
    OSMFR_JP = "https://download.openstreetmap.fr/extracts/asia/japan.osm.pbf"

    def setUp(self):
        super().setUp()
        with open(os.path.join(self.bin, "osmium"), "w", encoding="utf-8") as f:
            f.write(OSMIUM)
        os.makedirs(os.path.join(self.d, "polys"))
        # openstreetmap.fr's polygons: Chugoku lacks the region's west end
        # (~65 km), Japan holds all of it; Brazil's Nordeste is not there.
        self.osmfr_poly("asia/japan/chugoku", 131.5, 33.9, 134.4, 35.7)
        self.osmfr_poly("asia/japan", 122.0, 24.0, 146.0, 46.0)
        self.osmfr_poly("south-america/brazil", -74.0, -34.0, -34.6, 5.3)

    def osmfr_poly(self, path, *box):
        with open(os.path.join(self.d, "polys", path.replace("/", "_") + ".poly"), "w", encoding="utf-8") as f:
            f.write(rect_poly(path, *box))

    def catalog_region(self, rid, url, candidates, box, country=""):
        cat = os.path.join(self.d, "catalog")
        os.makedirs(os.path.join(cat, "regions"), exist_ok=True)
        os.makedirs(os.path.join(cat, "polys"), exist_ok=True)
        with open(os.path.join(cat, "polys", rid + ".poly"), "w", encoding="utf-8") as f:
            f.write(rect_poly(rid, *box))
        w, s, e, n = box
        with open(os.path.join(cat, "regions", rid + ".env"), "w", encoding="utf-8") as f:
            f.write(f'REGION_NAME="{rid}"\nBBOX="{w},{s},{e},{n}"\nOSM_EXTRACT_URL="{url}"\nOSMFR_PATHS=""\n'
                    f'OSMFR_CANDIDATES="{candidates}"\nOSMFR_COUNTRY_CANDIDATE="{country}"\nOSM_FALLBACK="parent osmfr"\n'
                    f'OSM_PARENT_EXTRACT_URL="{url.rsplit("/", 1)[0]}-latest.osm.pbf"\n'
                    f'OSM_CLIP_POLY="../polys/{rid}.poly"\nCLIP="0"\n')

    def chugoku(self):
        self.catalog_region("japan-chugoku", self.JP, "asia/japan/chugoku|asia/japan", (130.8, 33.7, 134.5, 35.8))

    def clip(self, region):
        e = dict(self.env, REGION=region)
        return subprocess.run(["bash", os.path.join(HERE, "clip-region.sh")], capture_output=True, text=True, env=e)

    def test_geofabrik_refused_then_osmfr_cut_to_the_polygon(self):
        self.chugoku()
        p = self.osm("japan-chugoku", STUB_GEOFABRIK="7", STUB_OSMFR="ok", STUB_SIZE="2000000000")
        self.assertEqual(p.returncode, 0, p.stderr)
        polys = "https://download.openstreetmap.fr/polygons/"
        # Geofabrik with its retries, then the candidates' polygons smallest
        # first; only the extract that contains the region is downloaded.
        self.assertEqual(self.calls(), [self.JP] * 2 + [polys + "asia/japan/chugoku.poly", polys + "asia/japan.poly",
                                                         self.OSMFR_JP])
        self.assertIn("asia/japan/chugoku does not contain the region; trying the next candidate", p.stderr)
        self.assertIn("openstreetmap.fr: using asia/japan", p.stderr)
        self.assertIn("2000 MB", p.stderr)  # the size from the HEAD request
        sources = os.path.join(self.data, "sources")
        src = os.path.join(sources, "japan-chugoku-source.osm.pbf")
        self.assertEqual(os.readlink(src), "osmfr-asia_japan.osm.pbf")
        with open(src + ".txt", encoding="utf-8") as f:
            self.assertEqual(f.read().strip(), "osmfr")
        with open(src + ".urls", encoding="utf-8") as f:
            self.assertEqual(f.read().split(), [self.OSMFR_JP])
        self.assertTrue(os.path.exists(os.path.join(sources, "osmfr-asia_japan.osm.pbf.md5")))
        # The clip: along the region's polygon, not its box, from the Japan extract.
        p = self.clip("japan-chugoku")
        self.assertEqual(p.returncode, 0, p.stderr)
        with open(os.path.join(self.d, "osmium"), encoding="utf-8") as f:
            extract = next(line for line in f if line.startswith("extract "))
        osm = os.path.join(self.data, "osm")
        self.assertIn(f"--polygon {osm}/japan-chugoku.poly", extract)
        self.assertNotIn("--bbox", extract)
        self.assertIn("--strategy smart", extract)
        self.assertTrue(extract.strip().endswith(os.path.join(sources, "osmfr-asia_japan.osm.pbf")), extract)
        with open(os.path.join(osm, "japan-chugoku.poly"), encoding="utf-8") as f:
            self.assertIn("130.8\t33.7", f.read())
        with open(os.path.join(osm, "japan-chugoku.source"), encoding="utf-8") as f:
            self.assertEqual(f.read().split(), ["fallback=1", "clip=polygon", "url=" + self.OSMFR_JP])

    def test_a_sub_region_osmfr_lacks_falls_through_to_the_country(self):
        url = "https://download.geofabrik.de/south-america/brazil/nordeste-latest.osm.pbf"
        self.catalog_region("brazil-nordeste", url, "south-america/brazil/northeast|south-america/brazil",
                            (-48.8, -18.4, -34.7, -1.0))
        p = self.osm("brazil-nordeste", STUB_GEOFABRIK="7")
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertIn("no polygon for south-america/brazil/northeast", p.stderr)
        self.assertEqual(self.calls()[-1], "https://download.openstreetmap.fr/extracts/south-america/brazil.osm.pbf")
        self.assertEqual(os.readlink(os.path.join(self.data, "sources", "brazil-nordeste-source.osm.pbf")),
                         "osmfr-south-america_brazil.osm.pbf")

    def test_osm_source_osmfr_skips_geofabrik(self):
        self.chugoku()
        p = self.osm("japan-chugoku", OSM_SOURCE="osmfr")
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertFalse([c for c in self.calls() if "geofabrik" in c], self.calls())
        self.assertEqual(self.calls()[-1], self.OSMFR_JP)
        # Hand-written profiles too.
        os.remove(os.path.join(self.d, "calls"))
        p = self.osm("nairobi", OSM_SOURCE="osmfr")
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertEqual(self.calls(), ["https://download.openstreetmap.fr/extracts/africa/kenya.osm.pbf"])

    def test_delhi_ncr_is_built_from_the_state_extracts(self):
        # Northern-zone has no Uttar Pradesh (Noida, Ghaziabad), so "auto" goes to the merged states.
        p = self.osm("delhi-ncr")
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertFalse([c for c in self.calls() if "geofabrik" in c], self.calls())
        for path in ("national_capital_territory_of_delhi", "haryana", "uttar_pradesh"):
            self.assertIn(f"https://download.openstreetmap.fr/extracts/asia/india/{path}.osm.pbf", self.calls())
        # An explicit source still wins.
        os.remove(os.path.join(self.d, "calls"))
        p = self.osm("delhi-ncr", OSM_SOURCE="geofabrik")
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertEqual(self.calls(), ["https://download.geofabrik.de/asia/india/northern-zone-latest.osm.pbf"])

    def test_delhi_ncr_from_its_own_source_is_not_a_fallback(self):
        # The profile makes openstreetmap.fr's state extracts its source (OSM_PRIMARY=osmfr):
        # no "fallback" flag, no warning. Geofabrik's northern-zone, asked for explicitly, is not
        # the region's own source (it lacks Noida) and keeps the flag.
        self.assertEqual(self.osm("delhi-ncr").returncode, 0)
        p = self.clip("delhi-ncr")
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertNotIn("fallback", p.stderr)
        with open(os.path.join(self.data, "osm", "delhi-ncr.source"), encoding="utf-8") as f:
            self.assertEqual(f.read().split()[:2], ["fallback=0", "clip=bbox"])
        for name in os.listdir(os.path.join(self.data, "sources")):
            if name.startswith("delhi-ncr-source"):
                os.remove(os.path.join(self.data, "sources", name))
        self.assertEqual(self.osm("delhi-ncr", OSM_SOURCE="geofabrik").returncode, 0)
        p = self.clip("delhi-ncr")
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertIn("built from a fallback source", p.stderr)
        with open(os.path.join(self.data, "osm", "delhi-ncr.source"), encoding="utf-8") as f:
            self.assertEqual(f.read().split()[:2], ["fallback=1", "clip=bbox"])

    def test_a_clip_that_misses_the_region_fails_and_is_deleted(self):
        self.chugoku()
        self.assertEqual(self.osm("japan-chugoku", STUB_GEOFABRIK="7", STUB_OSMFR="ok", STUB_SIZE="2000000000").returncode, 0)
        osm = os.path.join(self.data, "osm")
        for info, why in (('{"data": {"bbox": [0, 0, 0, 0], "count": {"nodes": 0, "ways": 0}}}', "0 nodes and 0 ways"),
                          ('{"data": {"bbox": [130.8, 33.7, 131.0, 35.8], "count": {"nodes": 9, "ways": 3}}}',
                           "spans only 5% of the region's box from west to east")):
            p = self.clip_with("japan-chugoku", STUB_FILEINFO=info)
            self.assertNotEqual(p.returncode, 0)
            self.assertIn(why, p.stderr)
            self.assertIn("the clip of japan-chugoku does not hold the region", p.stderr)
            self.assertFalse(os.path.exists(os.path.join(osm, "japan-chugoku.osm.pbf")))
            self.assertFalse(os.path.exists(os.path.join(osm, "japan-chugoku.source")))

    def clip_with(self, region, **env):
        e = dict(self.env, REGION=region, **env)
        return subprocess.run(["bash", os.path.join(HERE, "clip-region.sh")], capture_output=True, text=True, env=e)

    # Nauru (Packs run 49001220407, 2026-12-12): the catalog box is Geofabrik's polygon, the
    # island's sea area; Geofabrik's own extract (md5 ok) holds the island and its 12-mile
    # territorial sea, 9 % of the box west to east and 7 % south to north.
    NR = "https://download.geofabrik.de/australia-oceania/nauru/nauru-latest.osm.pbf"
    NR_BOX = (163.7, -3.78, 168.56, 2.7)
    NR_DATA = '{"data": {"bbox": [166.7106737, -0.7526654, 167.1600334, -0.3033259], ' \
              '"count": {"nodes": 37533, "ways": 4106, "relations": 104}}}'

    def nauru(self):
        self.catalog_region("nauru", self.NR, "oceania/nauru", self.NR_BOX)

    def test_an_island_countrys_own_extract_passes_the_clip_check(self):
        self.nauru()
        self.assertEqual(self.osm("nauru").returncode, 0)
        self.assertEqual(self.calls(), [self.NR])
        p = self.clip_with("nauru", STUB_FILEINFO=self.NR_DATA)
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertIn("CLIP=0: the source extract is the region", p.stderr)
        self.assertIn("own extract spans 9% of the box from west to east and 7% from south to north", p.stderr)
        osm = os.path.join(self.data, "osm")
        self.assertTrue(os.path.exists(os.path.join(osm, "nauru.osm.pbf")))
        with open(os.path.join(osm, "nauru.source"), encoding="utf-8") as f:
            self.assertEqual(f.read().split(), ["fallback=0", "clip=none", "url=" + self.NR])

    def test_an_own_extract_that_misses_the_region_still_fails(self):
        # Used as it is, the region's own extract must still hold data inside its box: an
        # empty file, or another place's extract under the region's name, is refused.
        self.nauru()
        self.assertEqual(self.osm("nauru").returncode, 0)
        osm = os.path.join(self.data, "osm")
        for info, why in (('{"data": {"bbox": [0, 0, 0, 0], "count": {"nodes": 0, "ways": 0}}}', "0 nodes and 0 ways"),
                          ('{"data": {"bbox": [172.9, 1.3, 173.2, 1.5], "count": {"nodes": 9, "ways": 3}}}',
                           "lies outside the region's box"),
                          ('{"data": {"count": {"nodes": 9, "ways": 3}}}', "no data bounding box")):
            p = self.clip_with("nauru", STUB_FILEINFO=info)
            self.assertNotEqual(p.returncode, 0, info)
            self.assertIn(why, p.stderr)
            self.assertIn("CLIP=0: the source extract is the region", p.stderr)
            self.assertIn("the clip of nauru does not hold the region", p.stderr)
            self.assertFalse(os.path.exists(os.path.join(osm, "nauru.osm.pbf")))
            self.assertFalse(os.path.exists(os.path.join(osm, "nauru.source")))

    def test_a_cut_from_another_extract_keeps_the_span_rule(self):
        # The exemption is for the region's own extract only: cut out of a fallback extract
        # along the region's polygon, data in a corner of the box still fails, as it may be a
        # source that misses the rest of the region.
        self.nauru()
        self.osmfr_poly("oceania/nauru", 163.0, -4.5, 169.0, 3.5)
        p = self.osm("nauru", STUB_GEOFABRIK="7", STUB_OSMFR="ok", STUB_SIZE="20000000")
        self.assertEqual(p.returncode, 0, p.stderr)
        p = self.clip_with("nauru", STUB_FILEINFO=self.NR_DATA)
        self.assertNotEqual(p.returncode, 0)
        self.assertIn("clipping to the region's polygon", p.stderr)
        self.assertIn("spans only 9% of the region's box from west to east and 7% from south to north", p.stderr)
        self.assertFalse(os.path.exists(os.path.join(self.data, "osm", "nauru.osm.pbf")))

    def test_both_sources_fail_with_a_clear_error(self):
        self.chugoku()
        p = self.osm("japan-chugoku", STUB_GEOFABRIK="7", STUB_OSMFR="7", STUB_OSMFR_POLY="7")
        self.assertNotEqual(p.returncode, 0)
        self.assertIn(f"could not download {self.JP}, its parent extract "
                      "(https://download.geofabrik.de/asia/japan-latest.osm.pbf) is not on disk, and the "
                      "openstreetmap.fr fallback (asia/japan/chugoku|asia/japan) failed too", p.stderr)
        self.assertIn("OSM_SOURCE=osmfr", p.stderr)
        self.assertIn("openstreetmap.fr cannot be reached either", p.stderr)
        # Unreachable: the larger candidate is not tried, nothing is downloaded.
        self.assertEqual(self.calls(), [self.JP] * 2 + ["https://download.openstreetmap.fr/polygons/asia/japan/chugoku.poly"] * 2)
        self.assertFalse(os.path.exists(os.path.join(self.data, "sources", "japan-chugoku-source.osm.pbf")))
        # The polygons are there but the extract cannot be downloaded.
        os.remove(os.path.join(self.d, "calls"))
        p = self.osm("japan-chugoku", STUB_GEOFABRIK="7", STUB_OSMFR="7")
        self.assertNotEqual(p.returncode, 0)
        self.assertIn("failed too", p.stderr)
        self.assertEqual(self.calls()[-2:], [self.OSMFR_JP] * 2)
        # OSM_SOURCE=osmfr: one clear message as well.
        p = self.osm("japan-chugoku", OSM_SOURCE="osmfr", STUB_OSMFR="7")
        self.assertNotEqual(p.returncode, 0)
        self.assertIn("could not get japan-chugoku from openstreetmap.fr (OSM_SOURCE=osmfr", p.stderr)

    def test_no_candidate_contains_the_region(self):
        # A region reaching 3° past openstreetmap.fr's Japan: no extract is used.
        self.catalog_region("japan-chugoku", self.JP, "asia/japan/chugoku|asia/japan", (119.0, 33.7, 134.5, 35.8))
        p = self.osm("japan-chugoku", STUB_GEOFABRIK="7")
        self.assertNotEqual(p.returncode, 0)
        self.assertIn("none of the openstreetmap.fr candidates (asia/japan/chugoku|asia/japan) contains the region",
                      p.stderr)
        self.assertIn("does not contain japan-chugoku.poly", p.stderr)
        self.assertNotIn(self.OSMFR_JP, self.calls())

    def test_the_country_extract_may_leave_part_of_a_region_over_water_outside(self):
        # The same region reaching 3° past openstreetmap.fr's Japan (about 23 % of its boundary
        # outside): refused as a sub-region candidate, but the country-level extract is accepted,
        # since by Geofabrik's tree the region lies inside its country and its polygon may run
        # out over the sea (India's Western Zone: 27 % of the boundary in the Arabian Sea).
        self.catalog_region("japan-chugoku", self.JP, "asia/japan/chugoku|asia/japan", (119.0, 33.7, 134.5, 35.8),
                            country="asia/japan")
        p = self.osm("japan-chugoku", STUB_GEOFABRIK="7", STUB_OSMFR="ok", STUB_SIZE="2000000000")
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertIn("openstreetmap.fr: using asia/japan", p.stderr)
        self.assertIn(self.OSMFR_JP, self.calls())

    def test_a_wrongly_mapped_country_is_still_refused(self):
        # A region entirely outside the extract's polygon (a wrong country in the table): even the
        # loose country check refuses it.
        self.catalog_region("japan-chugoku", self.JP, "asia/japan/chugoku|asia/japan", (100.0, 33.7, 118.0, 35.8),
                            country="asia/japan")
        p = self.osm("japan-chugoku", STUB_GEOFABRIK="7")
        self.assertNotEqual(p.returncode, 0)
        self.assertIn("none of the openstreetmap.fr candidates", p.stderr)
        self.assertNotIn(self.OSMFR_JP, self.calls())

    def test_an_extract_too_big_for_the_disk_is_not_downloaded(self):
        self.chugoku()
        p = self.osm("japan-chugoku", STUB_GEOFABRIK="7", STUB_SIZE=str(10 ** 15))
        self.assertNotEqual(p.returncode, 0)
        self.assertIn("not enough disk for " + self.OSMFR_JP, p.stderr)
        self.assertNotIn(self.OSMFR_JP, self.calls())

    def test_missing_region_polygon(self):
        self.chugoku()
        os.remove(os.path.join(self.d, "catalog", "polys", "japan-chugoku.poly"))
        p = self.osm("japan-chugoku", STUB_GEOFABRIK="7")
        self.assertNotEqual(p.returncode, 0)
        self.assertIn("the region's polygon", p.stderr)
        self.assertIn("rebuild the world catalog", p.stderr)
        # An openstreetmap.fr source is never used uncut.
        sources = os.path.join(self.data, "sources")
        os.makedirs(sources, exist_ok=True)
        with open(os.path.join(sources, "osmfr-asia_japan.osm.pbf"), "w", encoding="utf-8") as f:
            f.write("x\n")
        os.symlink("osmfr-asia_japan.osm.pbf", os.path.join(sources, "japan-chugoku-source.osm.pbf"))
        with open(os.path.join(sources, "japan-chugoku-source.osm.pbf.txt"), "w", encoding="utf-8") as f:
            f.write("osmfr\n")
        with open(os.path.join(sources, "japan-chugoku-source.osm.pbf.urls"), "w", encoding="utf-8") as f:
            f.write(self.OSMFR_JP + "\n")
        p = self.clip("japan-chugoku")
        self.assertNotEqual(p.returncode, 0)
        self.assertIn("cannot be cut to the region's borders", p.stderr)

    def test_geofabrik_extract_is_used_as_it_is(self):
        self.chugoku()
        p = self.osm("japan-chugoku")
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertEqual(self.calls(), [self.JP])
        p = self.clip("japan-chugoku")
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertIn("CLIP=0: the source extract is the region", p.stderr)
        with open(os.path.join(self.data, "osm", "japan-chugoku.source"), encoding="utf-8") as f:
            self.assertEqual(f.read().split(), ["fallback=0", "clip=none", "url=" + self.JP])

    def test_osmfr_region_from_osmfr_is_its_own_extract(self):
        # China's provinces come from openstreetmap.fr: OSM_SOURCE=osmfr takes
        # the same file, and it is not cut again.
        cat = os.path.join(self.d, "catalog", "regions")
        os.makedirs(cat, exist_ok=True)
        url = "https://download.openstreetmap.fr/extracts/asia/china/guangdong.osm.pbf"
        with open(os.path.join(cat, "china-guangdong.env"), "w", encoding="utf-8") as f:
            f.write(f'REGION_NAME="Guangdong"\nBBOX="109.43,20.1,117.69,25.54"\nOSM_EXTRACT_URL="{url}"\n'
                    'OSMFR_PATHS="asia/china/guangdong"\nOSMFR_CANDIDATES=""\nOSM_FALLBACK="none"\nCLIP="0"\n')
        p = self.osm("china-guangdong", OSM_SOURCE="osmfr")
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertEqual(self.calls(), [url])
        p = self.clip("china-guangdong")
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertIn("CLIP=0: the source extract is the region", p.stderr)
        with open(os.path.join(self.data, "osm", "china-guangdong.source"), encoding="utf-8") as f:
            self.assertEqual(f.read().split(), ["fallback=0", "clip=none", "url=" + url])


if __name__ == "__main__":
    if sys.platform == "win32":  # pragma: no cover
        sys.exit("needs bash")
    unittest.main(verbosity=2)
