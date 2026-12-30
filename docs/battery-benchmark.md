# Battery benchmark: method

Orbit claims to be battery-friendly. This page defines how we back that claim
with numbers anyone can reproduce: Orbit against
[Organic Maps](https://organicmaps.app/) on the same phone, the same route and
the same settings, measured with Android's own tools. The engineering rules
behind the claim (frame budgets, GPS rates, screen-off mode) are in
[battery.md](battery.md); the targets come from
[strategy.md](strategy.md#4-targets-that-make-better-a-measurable-claim).

**Status:** method defined; **no device run is published yet.** The first
results are a milestone 2 exit criterion ([roadmap](roadmap.md)). Until then,
the only measurements are the web prototype's render counts in
[battery.md](battery.md#measured-milestone-1) and the Android app's emulator
counts below, which are counts, not energy.

### Automated proxies (every change, emulator)

The `Android e2e` workflow ([apps/android/tools/README.md](../apps/android/tools/README.md#emulator-end-to-end))
measures what an emulator can, and fails the run when a limit is broken:

| Measured | Limit |
| --- | --- |
| Map frames (MapLibre's frame callback) and UI frames (`dumpsys gfxinfo`) over 10 s, browsing with no input | ≤ 2 each |
| The same, stopped at the destination with the navigation screen on (the *Stopped* scenario below, in short) | ≤ 2 each |
| Map frame rate while the simulated car moves | ≤ 30 fps |
| After leaving navigation and in the background: wake locks for the app, pending alarms, the guidance service, keep-screen-on | none |
| Map frames in the background | 0 |

Still manual: everything on this page that needs a real battery — drain in
%/h and mAh, the comparison with Organic Maps, screen-off guidance, GPS
instead of simulation, and Perfetto power rails. The harness in
[apps/android/tools/battery](../apps/android/tools/battery/README.md) runs this
manual method on a connected device and leaves only the real-phone steps (the
unplugged drive) to the operator; on an emulator it falls back to the same
proxies, because there is no battery to measure.

## Targets

| Scenario | Target |
| --- | --- |
| Car navigation, screen on, 60 min | **≤ Organic Maps** on the same phone, and ≤ 8 %/h on the reference phone |
| Guidance with the screen off (voice + notification), 60 min | ≤ 3 %/h |
| Stopped in navigation (red light, jam), screen on, 10 min | Close to the screen-only baseline: 0 map renders while the car and camera are still |

## Setup

### Device

- **One reference phone**, a mainstream mid-range Android device with a
  coulomb counter (battery `charge_counter` reported by `dumpsys battery`) and,
  ideally, power-rail monitoring (Pixel phones expose rails to Perfetto). It
  stays the same for at least a year so releases can be compared; the first
  published run names the model, Android version and security patch.
- Battery health above 90 % of design capacity (`dumpsys battery` or the
  settings page). Record design capacity in mAh: it turns mAh into %/h.
- Same OS build for every run of a comparison. Disable automatic system and app
  updates for the duration.
- A second phone (an older or cheaper model) may be added later; results are
  always reported per device.

### Apps

| | Orbit | Organic Maps |
| --- | --- | --- |
| Build | The release under test (release build, not debug) | Latest F-Droid release (`app.organicmaps`), version recorded |
| Offline data | The test region's pack downloaded | The map files covering the route downloaded |
| Settings | Defaults, except: voice on, theme fixed to night | Defaults, except: voice on, night mode on |

Every non-default setting of both apps is listed with the results.

### Routes

Two fixed routes of about 60 minutes, one per test region, so both driving
sides and both data densities are covered:

- **Amsterdam** — Centraal Station → A10 ring (full loop) → back into the
  centre: motorway, ring road and dense city streets; right-hand traffic.
- **Delhi NCR** — Connaught Place → DND Flyway → Noida → NH48 → Cyber Hub,
  Gurugram: flyovers, sparse lane data; left-hand traffic.

Each route is driven once and recorded as a GPX trace at 1 Hz. The **same
trace** is replayed to both apps through Android's mock-location mechanism (a
replay app selected under *Developer options → Select mock location app*), so
both apps see identical positions and speeds. The traces and the replay app's
name and version are published with the first run. A real drive is an
occasional sanity check, never the headline number: traffic and weather make
real drives impossible to repeat.

### Conditions

| Condition | Value |
| --- | --- |
| Brightness | Adaptive brightness **off**; slider fixed so a full-white screen measures 200 cd/m² (or a fixed slider value, recorded, when no meter is available) |
| Screen timeout | Longest available; both apps keep the screen on while navigating |
| Radios | Wi-Fi, mobile data and Bluetooth **off** during the run; location (GPS) **on**. *Orbit routes on the phone by default (Settings → Routing → On device), so the route can be planned with data off. The replayed trace follows the route, so no reroute is needed either way.* |
| Volume | Media volume at 50 %, speaker, no headphones |
| Battery | Start between 90 % and 70 %; never below 20 % |
| Temperature | Room 20–25 °C; battery ≤ 30 °C at start (`dumpsys battery` reports tenths of a degree). Phone flat on a table, no case |
| Charging | Unplugged for the whole run. USB is connected only before and after |
| Other apps | Fresh reboot, 5 min idle after boot, no other apps opened; battery saver off |
| Order | Alternate the apps (Orbit, Organic Maps, Organic Maps, Orbit, …) and let the phone cool between runs |
| Repetitions | 3 runs per app per scenario; report the median and the range |

A run is discarded (and the reason published) if the battery passes 40 °C, the
OS shows a thermal warning, an update or a crash happens, or a notification
storm wakes the screen.

## Scenarios

1. **Baseline** — home screen with a plain dark wallpaper, same brightness and
   radios, 30 min. This is the cost of the screen and the idle phone, so app
   costs can be reported on top of it.
2. **Navigation, screen on** — 60 min, the full trace. Headline number.
3. **Navigation, screen off** — 60 min, the same trace with the screen turned
   off right after starting guidance (voice prompts and the ongoing
   notification only).
4. **Stopped** — 10 min with navigation running and the replayed position
   standing still (a pause in the trace), screen on.

## Measuring

### Energy: `batterystats` and the coulomb counter

The headline numbers are taken **without** Perfetto running, because tracing
costs power itself.

```bash
# Before the run, phone on USB
adb shell dumpsys battery | grep -E 'level|temperature|Charge counter'
adb shell dumpsys batterystats --reset
adb shell dumpsys batterystats --enable full-wake-history

# Unplug, start replay and guidance, run the scenario, plug back in

adb shell dumpsys battery | grep -E 'level|temperature|Charge counter'
adb shell dumpsys batterystats > batterystats.txt
adb shell dumpsys batterystats --checkin > batterystats-checkin.txt
adb bugreport bugreport.zip    # for Battery Historian
```

To run all of this as one command, use
[`apps/android/tools/battery/run-battery.sh`](../apps/android/tools/battery/README.md):
it resets batterystats, reads the counter before and after, waits out the
scenario (`--minutes` or `--manual`), computes the drain, dumps these same
files, and appends a median-ready results row.

From these:

- **Drain** = charge counter before − after (µAh), converted to mAh per hour
  and to % of design capacity per hour. The battery level in % is reported
  too, but it is too coarse to be the main number.
- **Per-app share** from `batterystats.txt`: the app's UID line under
  *Estimated power use*, plus CPU time, GPS time, wake locks and wakeup alarms
  for that UID.
  [`parse-batterystats.py`](../apps/android/tools/battery/parse-batterystats.py)
  reads these straight from the `--checkin` output for one package.
- **Battery Historian** (open source, runs in Docker) on `bugreport.zip` for a
  timeline of screen, GPS, CPU and wake-ups — useful to explain differences.

### Detail: Perfetto (separate diagnostic runs)

A separate run per scenario with a [Perfetto](https://perfetto.dev/) trace
shows *where* the energy goes: CPU frequency and idle states, GPU frequency,
power rails (screen, CPU clusters, GPU, GNSS, modem) on phones that expose
them, and composited frames per second.

`orbit-battery.pbtx` (committed at
[`apps/android/tools/battery/orbit-battery.pbtx`](../apps/android/tools/battery/orbit-battery.pbtx)):

```
buffers { size_kb: 131072 fill_policy: RING_BUFFER }
data_sources {
  config {
    name: "android.power"
    android_power_config {
      battery_poll_ms: 1000
      battery_counters: BATTERY_COUNTER_CHARGE
      battery_counters: BATTERY_COUNTER_CAPACITY_PERCENT
      battery_counters: BATTERY_COUNTER_CURRENT
      collect_power_rails: true
    }
  }
}
data_sources {
  config {
    name: "linux.ftrace"
    ftrace_config {
      ftrace_events: "power/cpu_frequency"
      ftrace_events: "power/cpu_idle"
      ftrace_events: "power/gpu_frequency"
      ftrace_events: "power/suspend_resume"
    }
  }
}
data_sources { config { name: "linux.process_stats" } }
data_sources { config { name: "android.surfaceflinger.frametimeline" } }
duration_ms: 600000
write_into_file: true
file_write_period_ms: 5000
```

```bash
adb push orbit-battery.pbtx /data/local/tmp/
adb shell 'cat /data/local/tmp/orbit-battery.pbtx | perfetto --txt -c - \
  -o /data/misc/perfetto-traces/orbit.pftrace --background'
# unplug, run 10 minutes of the scenario, plug back in
adb pull /data/misc/perfetto-traces/orbit.pftrace
```

Open the trace in [ui.perfetto.dev](https://ui.perfetto.dev/) (it runs in the
browser; the trace is not uploaded) or query it with `trace_processor`. Report
the average power per rail, the share of time the CPU spends in deep idle, the
GPU's average frequency and the frames per second of the app's surface, for
each app and scenario.

## What we publish

For every release that claims a battery number:

- A results table in the release notes, per device and scenario: median drain
  in %/h and mAh/h with the range of the 3 runs, the delta over the baseline,
  and Orbit vs Organic Maps.
- The raw files as release assets: `batterystats.txt`, the checkin output,
  `bugreport.zip` (or its battery section), Perfetto traces, and the battery
  readings before and after each run.
- Device model, Android build, app versions, every non-default setting,
  brightness, temperatures, and any discarded runs with the reason.
- The GPX traces and the replay app used.

Large files are release assets, never committed to the repository.

If Orbit is worse than Organic Maps in a scenario, that is published the same
way, with an issue to fix it.

## Results

| Release | Device | Scenario | Orbit | Organic Maps | Notes |
| --- | --- | --- | --- | --- | --- |
| — | — | — | — | — | No run published yet |
