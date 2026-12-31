#!/usr/bin/env bash
# One measured battery run of the method in docs/battery-benchmark.md, against a
# device or emulator reachable over adb. It does the before/after bookkeeping so
# the operator only has to drive the scenario:
#
#   apps/android/tools/battery/run-battery.sh --label orbit-nav-1 --minutes 60
#   apps/android/tools/battery/run-battery.sh --app app.organicmaps --label om-nav-1 --manual
#
# What it does, in order:
#   1. reset batterystats and enable full wake history, so the run starts clean;
#   2. read the coulomb counter, level and temperature BEFORE;
#   3. wait out the scenario — a --minutes timer, or --manual to wait for Enter
#      (use --manual on a real phone: unplug USB, drive the scenario, plug back
#      in, then press Enter; the script makes no adb calls while it waits);
#   4. read the counter, level and temperature AFTER;
#   5. compute drain in mAh, mAh/h and %/h of design capacity;
#   6. dump batterystats.txt, the --checkin output, gfxinfo and `adb bugreport`;
#   7. pull the app's own share out of the checkin (parse-batterystats.py);
#   8. append one results row (ready to take the median of three) to the out dir.
#
# Flags:
#   --app <pkg>       package to attribute (default org.orbitmaps.app)
#   --label <name>    a name for this run; the row and the artifact dir use it
#   --minutes <n>     wait n minutes, unattended (mutually exclusive with --manual)
#   --manual          wait for the operator to press Enter instead of a timer
#   --design-mah <n>  battery design capacity in mAh (turns mAh into %/h); if
#                     omitted the script tries to read it from the device
#   --out <dir>       output directory (default ./battery-out)
#
# The coulomb counter is the only real energy source. An emulator does not have
# one: the script detects that, warns that the energy numbers need a real phone,
# writes energy_valid=no in the row, and still captures the proxies an emulator
# can give — CPU, GPS, wakelock and wakeup-alarm time from the checkin, and the
# frame count from gfxinfo. No network, no secrets; adb only.
set -euo pipefail

app="org.orbitmaps.app"
label=""
minutes=""
manual=false
design_mah=""
out="battery-out"

die() { printf '[battery] %s\n' "$*" >&2; exit 2; }
log() { printf '[battery] %s\n' "$*" >&2; }

while [[ $# -gt 0 ]]; do
  case "$1" in
    --app)        app="${2:?--app needs a package}"; shift 2 ;;
    --label)      label="${2:?--label needs a name}"; shift 2 ;;
    --minutes)    minutes="${2:?--minutes needs a number}"; shift 2 ;;
    --manual)     manual=true; shift ;;
    --design-mah) design_mah="${2:?--design-mah needs a number}"; shift 2 ;;
    --out)        out="${2:?--out needs a directory}"; shift 2 ;;
    -h|--help)    sed -n '2,/^set -euo/p' "$0" | sed 's/^# \{0,1\}//; $d'; exit 0 ;;
    *)            die "unknown argument: $1 (try --help)" ;;
  esac
done

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
command -v adb >/dev/null || die "adb is not on PATH"
if $manual && [[ -n "$minutes" ]]; then
  die "--manual and --minutes are mutually exclusive"
fi
if ! $manual && [[ -z "$minutes" ]]; then
  die "pass --minutes <n> for an unattended run, or --manual to wait for Enter"
fi
if [[ -n "$minutes" && ! "$minutes" =~ ^[0-9]+$ ]]; then
  die "--minutes must be a whole number of minutes"
fi
[[ -n "$label" ]] || label="run"
# A label that is safe in a directory and a CSV field.
label="$(printf '%s' "$label" | tr -c 'A-Za-z0-9._-' '-')"

adb wait-for-device
state="$(adb get-state 2>/dev/null | tr -d '\r' || true)"
[[ "$state" == device ]] || die "no device ready (adb get-state: ${state:-none})"

model="$(adb shell getprop ro.product.model 2>/dev/null | tr -d '\r')"
sdk="$(adb shell getprop ro.build.version.sdk 2>/dev/null | tr -d '\r')"
log "device: ${model:-unknown}, API ${sdk:-?}"

stamp="$(date -u +%Y%m%dT%H%M%SZ)"
run_dir="$out/$label-$stamp"
mkdir -p "$run_dir"

# battery_dump: `dumpsys battery`, carriage returns stripped.
battery_dump() { adb shell dumpsys battery 2>/dev/null | tr -d '\r'; }

# field DUMP KEYREGEX: the first integer on the first line matching KEYREGEX, or empty.
field() {
  printf '%s\n' "$1" | grep -iE "$2" | head -n1 | grep -oE '[0-9]+' | head -n1 || true
}

read_charge() { field "$1" 'charge counter'; }    # µAh
read_level()  { field "$1" '^[[:space:]]*level:'; }
read_temp()   { field "$1" '^[[:space:]]*temperature:'; }   # tenths of °C

# design_capacity: --design-mah, else "Capacity: N" from batterystats (mAh), else
# charge_full_design (µAh) from sysfs. Empty when nothing reports it.
design_capacity() {
  if [[ -n "$design_mah" ]]; then printf '%s' "$design_mah"; return; fi
  local cap uah
  cap="$(adb shell dumpsys batterystats 2>/dev/null | tr -d '\r' \
        | grep -oiE 'Capacity:[[:space:]]*[0-9]+' | head -n1 | grep -oE '[0-9]+' | head -n1 || true)"
  if [[ -n "$cap" ]]; then printf '%s' "$cap"; return; fi
  uah="$(adb shell cat /sys/class/power_supply/battery/charge_full_design 2>/dev/null | tr -d '\r' \
        | grep -oE '[0-9]+' | head -n1 || true)"
  [[ -n "$uah" ]] && printf '%s' "$((uah / 1000))"
}

# The device treats the session as on battery, so batterystats attributes it; put
# back at the end whatever actually happens (on a real phone the operator manages
# the physical USB, and this is only a bookkeeping hint).
adb shell dumpsys battery unplug >/dev/null 2>&1 || true
restore_battery() { adb shell dumpsys battery reset >/dev/null 2>&1 || true; }
trap restore_battery EXIT

log "resetting batterystats and enabling full wake history"
adb shell dumpsys batterystats --reset >/dev/null 2>&1 || log "could not reset batterystats"
adb shell dumpsys batterystats --enable full-wake-history >/dev/null 2>&1 || log "could not enable full wake history"

before="$(battery_dump)"
printf '%s\n' "$before" > "$run_dir/battery-before.txt"
charge_before="$(read_charge "$before")"
level_before="$(read_level "$before")"
temp_before="$(read_temp "$before")"
design="$(design_capacity || true)"

energy_valid=yes
if [[ -z "$charge_before" || "$charge_before" == 0 ]]; then
  energy_valid=no
  log "::warning:: no coulomb counter on this device (charge_counter is ${charge_before:-missing})."
  log "            Energy numbers (mAh, %/h) need a REAL PHONE; capturing proxies only."
fi
log "before: level=${level_before:-?}% temp=${temp_before:-?} (tenths °C) charge=${charge_before:-none} µAh design=${design:-unknown} mAh"

t0="$(date +%s)"
if $manual; then
  log "MANUAL run. Now: unplug USB, start the replay + guidance, drive the scenario."
  log "When the scenario is finished: plug USB back in, wait for the device, then press Enter."
  # Read from the terminal so a redirected stdin does not skip the wait.
  read -r -p "[battery] press Enter when the run is complete and the device is reconnected... " _ </dev/tty || true
  adb wait-for-device
else
  log "waiting $minutes min (unattended) ..."
  sleep "$((minutes * 60))"
fi
t1="$(date +%s)"
elapsed=$((t1 - t0))
log "elapsed: ${elapsed}s"

after="$(battery_dump)"
printf '%s\n' "$after" > "$run_dir/battery-after.txt"
charge_after="$(read_charge "$after")"
level_after="$(read_level "$after")"
temp_after="$(read_temp "$after")"
log "after:  level=${level_after:-?}% temp=${temp_after:-?} (tenths °C) charge=${charge_after:-none} µAh"

log "collecting batterystats, checkin, gfxinfo and bugreport"
adb shell dumpsys batterystats "$app" > "$run_dir/batterystats.txt" 2>&1 || log "batterystats dump failed"
adb shell dumpsys batterystats --checkin > "$run_dir/batterystats-checkin.txt" 2>&1 || log "checkin dump failed"
adb shell dumpsys gfxinfo "$app" > "$run_dir/gfxinfo.txt" 2>&1 || log "gfxinfo dump failed"
adb bugreport "$run_dir/bugreport.zip" >/dev/null 2>&1 || log "bugreport failed (skipped)"

# Total frames rendered since the reset, a proxy an emulator can give.
frames="$(grep -oiE 'Total frames rendered:[[:space:]]*[0-9]+' "$run_dir/gfxinfo.txt" 2>/dev/null \
         | grep -oE '[0-9]+' | head -n1 || true)"

# The app's own share, from the checkin.
share_json="$run_dir/app-share.json"
python3 -I "$here/parse-batterystats.py" --package "$app" --json "$run_dir/batterystats-checkin.txt" > "$share_json" 2>/dev/null || true
python3 -I "$here/parse-batterystats.py" --package "$app" "$run_dir/batterystats-checkin.txt" > "$run_dir/app-share.txt" 2>/dev/null || true
if [[ -s "$run_dir/app-share.txt" ]]; then log "app share:"; sed 's/^/[battery]   /' "$run_dir/app-share.txt" >&2; fi

# A tiny stdlib reader for the one JSON file this script produced itself.
jget() { python3 -I -c 'import json,sys; print(json.load(open(sys.argv[1])).get(sys.argv[2], ""))' "$share_json" "$1" 2>/dev/null || true; }
power_mah_app="$([[ "$(jget power_mah_present)" == True ]] && jget power_mah || echo "")"
cpu_s_app="$(awk -v ms="$(jget cpu_ms)" 'BEGIN{ if(ms=="")ms=0; printf "%.1f", ms/1000 }')"
gps_s_app="$(awk -v ms="$(jget gps_ms)" 'BEGIN{ if(ms=="")ms=0; printf "%.1f", ms/1000 }')"
wl_s_app="$(awk -v ms="$(jget partial_wakelock_ms)" 'BEGIN{ if(ms=="")ms=0; printf "%.1f", ms/1000 }')"
alarms_app="$(jget wakeup_alarm_count)"

# Drain, only when a coulomb counter gave real before/after numbers.
drain_mah="" ; drain_mph="" ; drain_pph=""
if [[ "$energy_valid" == yes && -n "$charge_after" && "$elapsed" -gt 0 ]]; then
  read -r drain_mah drain_mph drain_pph < <(
    awk -v b="$charge_before" -v a="$charge_after" -v s="$elapsed" -v d="${design:-0}" 'BEGIN{
      mah=(b-a)/1000.0; hrs=s/3600.0;
      mph=(hrs>0)?mah/hrs:0;
      pph=(d>0)?mph/d*100:0;
      printf "%.1f %.1f %.2f\n", mah, mph, pph;
    }') || true
  log "drain: ${drain_mah} mAh over ${elapsed}s = ${drain_mph} mAh/h${design:+, ${drain_pph} %/h of ${design} mAh}"
  [[ -n "$design" ]] || log "::warning:: no design capacity known: mAh/h computed, %/h left blank (pass --design-mah)"
else
  log "no energy drain computed (energy_valid=$energy_valid); the proxies above still apply"
fi

tempc() { [[ -n "$1" ]] && awk -v t="$1" 'BEGIN{ printf "%.1f", t/10 }' || echo ""; }

results="$out/results.csv"
header="label,app,start_utc,elapsed_s,level_before,level_after,temp_before_c,temp_after_c,charge_before_uah,charge_after_uah,design_mah,drain_mah,drain_mah_per_h,drain_pct_per_h,power_mah_app,cpu_s_app,gps_s_app,wakelock_s_app,wakeup_alarms_app,total_frames,energy_valid"
[[ -f "$results" ]] || printf '%s\n' "$header" > "$results"
printf '%s\n' "$label,$app,$stamp,$elapsed,${level_before:-},${level_after:-},$(tempc "$temp_before"),$(tempc "$temp_after"),${charge_before:-},${charge_after:-},${design:-},${drain_mah:-},${drain_mph:-},${drain_pph:-},${power_mah_app:-},${cpu_s_app:-},${gps_s_app:-},${wl_s_app:-},${alarms_app:-},${frames:-},$energy_valid" >> "$results"

log "wrote $run_dir/ and appended a row to $results"
log "done. For a comparison, run three per app per scenario and take the median of each column."
