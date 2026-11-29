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
# Checksum requests (.md5) always fail: no checksum published.
CURL = r"""#!/usr/bin/env bash
out="" hdr="" url=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    -o) out="$2"; shift 2 ;;
    -D) hdr="$2"; shift 2 ;;
    -w | -C | --connect-timeout | --speed-limit | --speed-time) shift 2 ;;
    -*) shift ;;
    *) url="$1"; shift ;;
  esac
done
echo "$url" >> "$STUB_DIR/calls"
case "$url" in *.md5) exit 22 ;; esac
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


class DownloadTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.d = self.tmp.name
        self.bin = os.path.join(self.d, "bin")
        os.makedirs(self.bin)
        with open(os.path.join(self.bin, "curl"), "w", encoding="utf-8") as f:
            f.write(CURL)
        # No osmium here: download-osm.sh only reads a timestamp with it.
        with open(os.path.join(self.bin, "osmium"), "w", encoding="utf-8") as f:
            f.write("#!/usr/bin/env bash\nexit 1\n")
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
            return [line.strip() for line in f if not line.strip().endswith(".md5")]

    def bash(self, script, **env):
        e = dict(self.env, REGION="test", BBOX="0,0,1,1", OSM_EXTRACT_URL="https://download.geofabrik.de/x-latest.osm.pbf")
        e.update(env)
        return subprocess.run(["bash", "-c", f'source "{CONFIG}"; {script}'], capture_output=True, text=True, env=e)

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

    def osm(self, region, **env):
        e = dict(self.env, REGION=region, DOWNLOAD_ATTEMPTS="2")
        e.update(env)
        return subprocess.run(["bash", os.path.join(HERE, "download-osm.sh")], capture_output=True, text=True, env=e)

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


if __name__ == "__main__":
    if sys.platform == "win32":  # pragma: no cover
        sys.exit("needs bash")
    unittest.main(verbosity=2)
