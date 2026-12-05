#!/usr/bin/env bash
# Builds one region's optional terrain files from the Copernicus GLO-30 elevation model
# (free and open; credit "Contains modified Copernicus DEM data"):
#
#   <id>-terrain.pmtiles    Terrarium elevation tiles, z0..TERRAIN_MAXZOOM (hillshade in the app)
#   <id>-contours.pmtiles   contour lines every CONTOUR_INTERVAL m, z11-14 (layer "contour", attribute "ele")
#
#   REGION=delhi-ncr ./infra/scripts/build-terrain.sh
#
# Needs GDAL (gdalbuildvrt, gdalwarp, gdal_contour and the python bindings), tippecanoe, and for the
# tiles `pip install numpy pillow pmtiles`. The elevation files (about 25 MB per degree square) are
# downloaded once into $SOURCES_DIR/dem and reused. package-region.sh runs this with TERRAIN=1.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
source "$here/config.sh"
[[ -n "$REGION_PROFILE" ]] || die "no region profile for $REGION"

TERRAIN_OUT="$PACKS_DIR/$REGION-terrain.pmtiles"
CONTOURS_OUT="$PACKS_DIR/$REGION-contours.pmtiles"
dem_dir="$SOURCES_DIR/dem"
mkdir -p "$PACKS_DIR" "$dem_dir"

python3 -I "$here/terrain.py" plan --bbox "$BBOX" --maxzoom "$TERRAIN_MAXZOOM" | head -2 >&2
python3 -I "$here/terrain.py" dem --bbox "$BBOX" --out "$dem_dir"
python3 "$here/terrain.py" tiles --bbox "$BBOX" --dem "$dem_dir" --out "$TERRAIN_OUT.part" --maxzoom "$TERRAIN_MAXZOOM"
mv -f "$TERRAIN_OUT.part" "$TERRAIN_OUT"
python3 -I "$here/terrain.py" contours --bbox "$BBOX" --dem "$dem_dir" --out "$CONTOURS_OUT.part" --interval "$CONTOUR_INTERVAL"
mv -f "$CONTOURS_OUT.part" "$CONTOURS_OUT"
ls -lh "$TERRAIN_OUT" "$CONTOURS_OUT" >&2
