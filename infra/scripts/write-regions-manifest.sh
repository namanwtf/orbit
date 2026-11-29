#!/usr/bin/env bash
# Writes data/tiles/regions.json: every region whose tiles exist, with its bbox
# and data files. The web app reads it to offer a region picker.
source "$(dirname "$0")/config.sh"
out="$DATA_DIR/tiles/regions.json"
python3 -I - "$INFRA_DIR/regions" "$DATA_DIR" "$out" <<'PY'
import json, os, re, sys
regions_dir, data_dir, out = sys.argv[1:4]
items = []
for fn in sorted(os.listdir(regions_dir)):
    if not fn.endswith(".env"):
        continue
    rid = fn[:-4]
    env = dict(re.findall(r'^([A-Z_]+)="?([^"\n]*)"?', open(os.path.join(regions_dir, fn)).read(), re.M))
    if not os.path.exists(os.path.join(data_dir, "tiles", f"{rid}.pmtiles")):
        continue
    w, s, e, n = (float(x) for x in env["BBOX"].split(","))
    has = lambda p: os.path.exists(os.path.join(data_dir, p))
    items.append({
        "id": rid,
        "name": env.get("REGION_NAME", rid),
        "bbox": [w, s, e, n],
        "center": [round((w + e) / 2, 5), round((s + n) / 2, 5)],
        "pmtiles": f"tiles/{rid}.pmtiles",
        "search": f"search/{rid}.json" if has(f"search/{rid}.json") else None,
        "features": f"search/{rid}-features.json" if has(f"search/{rid}-features.json") else None,
    })
json.dump({"v": 1, "regions": items}, open(out, "w"), indent=1)
print(f"{len(items)} regions → {out}: {[r['id'] for r in items]}", file=sys.stderr)
PY
