#!/usr/bin/env python3
"""Record the route fixture the emulator test drives (androidTest assets).

    python3 -I apps/android/tools/e2e/record_route_fixture.py --valhalla http://localhost:8002 \
        --from 4.90096,52.37743 --to 4.86858,52.35721 --driving-side right \
        --out apps/android/app/src/androidTest/assets/e2e/route-amsterdam.json

Sends the same kind of request as the app (Ferrostar's Valhalla adapter:
OSRM-format response with banner and voice instructions, plus the app's
options: two alternates, units, English) to a Valhalla server and stores the
response. --driving-side overrides the steps' driving_side, for tile sets
built without a complete country polygon (Valhalla then marks every road as
left-hand traffic); the fixture should show what correct tiles return.
Standard library only.
"""
import argparse
import json
import sys
import urllib.request


def point(text):
    lon, lat = (float(x) for x in text.split(","))
    return {"lat": lat, "lon": lon}


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("--valhalla", required=True, help="base URL, e.g. http://localhost:8002")
    ap.add_argument("--from", dest="origin", required=True, help="lon,lat")
    ap.add_argument("--to", dest="destination", required=True, help="lon,lat")
    ap.add_argument("--driving-side", choices=("left", "right"))
    ap.add_argument("--units", default="kilometers", choices=("kilometers", "miles"))
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    dest = point(a.destination)
    dest["type"] = "break"
    body = {"format": "osrm", "banner_instructions": True, "voice_instructions": True, "costing": "auto",
            "locations": [point(a.origin), dest], "alternates": 2, "units": a.units, "language": "en-US"}
    req = urllib.request.Request(a.valhalla.rstrip("/") + "/route", data=json.dumps(body).encode(),
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=60) as res:
        d = json.load(res)
    if d.get("code") != "Ok" or not d.get("routes"):
        sys.exit(f"no route: {d.get('code')} {d.get('message', '')}")
    if a.driving_side:
        for r in d["routes"]:
            for leg in r["legs"]:
                for step in leg["steps"]:
                    step["driving_side"] = a.driving_side
    with open(a.out, "w", encoding="utf-8") as f:
        json.dump(d, f, separators=(",", ":"))
        f.write("\n")
    for r in d["routes"]:
        print(f"{r['distance']:.0f} m, {r['duration']:.0f} s, {sum(len(l['steps']) for l in r['legs'])} steps", file=sys.stderr)


if __name__ == "__main__":
    main()
