#!/usr/bin/env bash
# Builds one region's optional offline satellite imagery from open Copernicus Sentinel-2 L2A
# scenes (free and open; credit "Contains modified Copernicus Sentinel data"):
#
#   <id>-satellite.pmtiles   true-colour raster tiles, z0..SATELLITE_MAXZOOM (a baselayer in the app)
#
#   REGION=delhi-ncr SATELLITE=1 ./infra/scripts/build-satellite.sh
#
# Needs the GDAL python bindings (or rasterio), numpy, Pillow and `pip install pmtiles`. The scene
# list (least-cloud Sentinel-2 in SATELLITE_SEASON) is queried once from SATELLITE_STAC into
# $SOURCES_DIR/satellite and reused; the band assets are read straight off the open-data bucket
# over /vsicurl during tiling. No credential is needed for the default (earth-search) endpoint; a
# STAC that needs one takes it from the environment of whatever tool reads it (see infra/README.md).
# package-region.sh runs this with SATELLITE=1. This is a HEAVY step: see the README for the
# storage, bandwidth and hosting an owner must decide on before shipping a satellite layer.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
source "$here/config.sh"
[[ -n "$REGION_PROFILE" ]] || die "no region profile for $REGION"

SATELLITE_OUT="$PACKS_DIR/$REGION-satellite.pmtiles"
scene_dir="$SOURCES_DIR/satellite"
scenes="$scene_dir/$REGION-scenes.json"
mkdir -p "$PACKS_DIR" "$scene_dir"

python3 -I "$here/satellite.py" plan --bbox "$BBOX" --maxzoom "$SATELLITE_MAXZOOM" \
  --budget-mb "$SATELLITE_BUDGET_MB" >&2
if [[ "$BUILD" == 1 || ! -s "$scenes" ]]; then
  python3 -I "$here/satellite.py" search --bbox "$BBOX" --season "$SATELLITE_SEASON" \
    --year "$SATELLITE_YEAR" --max-cloud "$SATELLITE_MAX_CLOUD" --limit "$SATELLITE_SCENE_LIMIT" \
    --stac "$SATELLITE_STAC" --out "$scenes"
else
  echo "have $(basename "$scenes")" >&2
fi
python3 "$here/satellite.py" tiles --bbox "$BBOX" --scenes "$scenes" --out "$SATELLITE_OUT.part" \
  --maxzoom "$SATELLITE_MAXZOOM" --format "$SATELLITE_FORMAT" --quality "$SATELLITE_QUALITY"
mv -f "$SATELLITE_OUT.part" "$SATELLITE_OUT"
ls -lh "$SATELLITE_OUT" >&2
