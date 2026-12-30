# apps/android/tools/battery — the battery benchmark harness

Runs the method in [docs/battery-benchmark.md](../../../../docs/battery-benchmark.md)
on any phone or emulator reachable over `adb`, and turns one run into numbers
and raw files. The method (routes, conditions, what to publish) and the
engineering rules behind the claim ([docs/battery.md](../../../../docs/battery.md))
stay where they are; this directory is only the tooling that executes them, so a
run is one command instead of a page of copy-pasted `adb`.

**The energy numbers (mAh, %/h) need a real phone with a coulomb counter.** An
emulator has no battery, so the harness detects that, says so, and falls back to
the proxies an emulator can give (CPU, GPS, wakelock and wakeup-alarm time, and
the frame count). The headline Orbit-vs-Organic-Maps drain is still a manual,
real-device step — see the run sheet below.

## The pieces

| File | What it is |
| --- | --- |
| `run-battery.sh` | Orchestrates one measured run: resets batterystats, reads the counter before and after, waits out the scenario, computes the drain, dumps the raw files, and appends a results row. |
| `parse-batterystats.py` | Pulls one app's share out of `dumpsys batterystats --checkin`: estimated power, CPU, GPS/GNSS, partial wakelock and wakeup-alarm time. Pure standard library; `--self-test` checks it against the fixture with no device. |
| `fixtures/batterystats-checkin.sample.txt` | A small, real-shaped checkin dump the self-test parses. |
| `orbit-battery.pbtx` | The Perfetto config from the method, for the separate diagnostic runs (CPU/GPU frequency, idle states, power rails, frames). |

## Run one measurement

```bash
# A real phone, screen-on navigation, 60 minutes. Use --manual so you can unplug
# USB for the run (the script makes no adb calls while it waits):
apps/android/tools/battery/run-battery.sh --label orbit-nav-1 --manual --design-mah 4000

# Unattended (e.g. adb over Wi-Fi, or an emulator proxy run): a timed wait.
apps/android/tools/battery/run-battery.sh --label orbit-nav-1 --minutes 60 --design-mah 4000
```

Flags: `--app <pkg>` (default `org.orbitmaps.app`), `--label <name>`,
`--minutes <n>` **or** `--manual`, `--design-mah <n>` (turns mAh into %/h; read
from the device when omitted), `--out <dir>` (default `battery-out`). `--help`
prints the same.

Each run writes `battery-out/<label>-<timestamp>/` with `batterystats.txt`, the
`--checkin` output, `gfxinfo.txt`, `bugreport.zip`, the before/after `dumpsys
battery` readings, and the app's parsed share (`app-share.txt`/`.json`); and
appends one row to `battery-out/results.csv`. The raw files are
[release assets, never committed](../../../../docs/battery-benchmark.md#what-we-publish).

## Read a checkin on its own

```bash
adb shell dumpsys batterystats --checkin | \
  python3 -I apps/android/tools/battery/parse-batterystats.py --package org.orbitmaps.app
python3 -I apps/android/tools/battery/parse-batterystats.py --self-test   # no device needed
```

## A full comparison: Orbit vs Organic Maps

The claim is Orbit **≤ Organic Maps** on the same phone, route and settings. One
scenario is three runs of each app, alternated and with the phone cooled between
them, then the median of each `results.csv` column:

```bash
out=battery-out/amsterdam-nav-on
for i in 1 2 3; do
  # Orbit, then Organic Maps, alternating; replay the SAME GPX trace to each.
  apps/android/tools/battery/run-battery.sh --app org.orbitmaps.app --label "orbit-$i"       --manual --design-mah 4000 --out "$out"
  apps/android/tools/battery/run-battery.sh --app app.organicmaps  --label "organicmaps-$i" --manual --design-mah 4000 --out "$out"
done
```

The two apps see identical positions and speeds because the same recorded trace
is replayed to both through Android's mock-location app (method,
[Routes](../../../../docs/battery-benchmark.md#routes)). Report the median %/h
and mAh/h per app with the range of the three, the delta over the
screen-only baseline scenario, and Orbit against Organic Maps — the table the
method says to publish.

For the Perfetto diagnostic run (a separate run per scenario, because tracing
costs power itself):

```bash
adb push apps/android/tools/battery/orbit-battery.pbtx /data/local/tmp/
adb shell 'cat /data/local/tmp/orbit-battery.pbtx | perfetto --txt -c - \
  -o /data/misc/perfetto-traces/orbit.pftrace --background'
# unplug, run ~10 minutes of the scenario, plug back in
adb pull /data/misc/perfetto-traces/orbit.pftrace
```

Open it in [ui.perfetto.dev](https://ui.perfetto.dev/) (it runs in the browser;
the trace is not uploaded).

## Real-phone run sheet

The method's [Setup](../../../../docs/battery-benchmark.md#setup) and
[Conditions](../../../../docs/battery-benchmark.md#conditions) distilled into a
checklist. Do these before each run; the harness does the rest.

**Once per device / comparison**

- [ ] One reference phone with a coulomb counter; battery health ≥ 90 % of
      design. Record the model, Android build and security patch.
- [ ] Record design capacity in mAh and pass it as `--design-mah`.
- [ ] Same OS build for every run; automatic system and app updates off.
- [ ] Orbit: the release build under test (not debug). Organic Maps: the latest
      F-Droid release (`app.organicmaps`), version recorded.
- [ ] Both apps' offline data for the route downloaded; routing on-device.
- [ ] One recorded GPX trace per route; a mock-location replay app selected
      under *Developer options → Select mock location app*.

**Before every run**

- [ ] Adaptive brightness off; brightness fixed (200 cd/m², or a recorded slider
      value). Screen timeout at its longest.
- [ ] Wi-Fi, mobile data and Bluetooth **off**; location (GPS) **on**.
- [ ] Media volume 50 %, speaker. Battery saver off. No other apps.
- [ ] Both apps: voice on, night theme. List every other non-default setting.
- [ ] Start battery 90–70 %, battery ≤ 30 °C, room 20–25 °C. Phone flat, no case.
- [ ] Fresh reboot, 5 min idle, then start. Unplug for the whole run (USB only
      before and after — hence `--manual`).

**Discard a run** (and publish why) if the battery passes 40 °C, the OS shows a
thermal warning, an update or crash happens, or a notification wakes the screen.

## What the harness cannot do here

- No real energy without a coulomb counter: an emulator or a device that does
  not report `charge_counter` gets proxies only (`energy_valid=no` in the row).
- Battery Historian (the timeline from `bugreport.zip`) is open source and runs
  in Docker; it is not run by this harness. The `bugreport.zip` is captured for
  it.
- GPX recording and the mock-location replay are the operator's, as the method
  describes; the harness measures, it does not drive.
