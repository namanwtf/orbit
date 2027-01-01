#!/usr/bin/env bash
# shellcheck disable=SC2034  # variables are used by the scripts that source this file
# Shared settings for the Orbit data pipeline. Every script sources this file.
# Override any value with an environment variable, e.g. `BBOX=... ./build-all.sh`.
set -euo pipefail

INFRA_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DATA_DIR="${DATA_DIR:-$INFRA_DIR/data}"
SOURCES_DIR="$DATA_DIR/sources"

# Region profile: infra/regions/<REGION>.env sets REGION_NAME, BBOX, the OSM
# source and the admin source. Any area on Earth works — add a profile.
# Generated world-catalog profiles (world_catalog.py build) live in
# $CATALOG_DIR/regions/; a hand-written profile with the same id wins.
REGION="${REGION:-delhi-ncr}"
CATALOG_DIR="${CATALOG_DIR:-$DATA_DIR/catalog}"
# region_profile ID — path of the region's profile (empty when there is none).
region_profile() {
  local f
  for f in "$INFRA_DIR/regions/$1.env" "$CATALOG_DIR/regions/$1.env"; do
    if [[ -f "$f" ]]; then
      printf '%s\n' "$f"
      return 0
    fi
  done
  return 1
}
REGION_PROFILE="$(region_profile "$REGION" || true)"
if [[ -n "$REGION_PROFILE" ]]; then
  # shellcheck disable=SC1090
  source "$REGION_PROFILE"
fi
REGION_NAME="${REGION_NAME:-$REGION}"
# min_lon,min_lat,max_lon,max_lat
BBOX="${BBOX:?set BBOX, add infra/regions/$REGION.env, or generate the world catalog (world_catalog.py build)}"
# OSM source: "geofabrik" (the profile's own extract, OSM_EXTRACT_URL; for
# most profiles a Geofabrik one) or "osmfr" (OpenStreetMap France: the
# extracts in OSMFR_PATHS, merged, or the first of OSMFR_CANDIDATES that
# contains the region). "auto" tries the profile's extract first, then the
# fallbacks in OSM_FALLBACK. The packs workflow sets it from its "source" input.
OSM_SOURCE="${OSM_SOURCE:-auto}"
# The region's own source, set by its profile: "geofabrik" (default; OSM_EXTRACT_URL)
# or "osmfr" (the openstreetmap.fr extracts in OSMFR_PATHS, merged), for a region
# no single extract covers. "auto" starts there; a region built from it is not a
# fallback (clip-region.sh). An explicit OSM_SOURCE still wins.
OSM_PRIMARY="${OSM_PRIMARY:-geofabrik}"
case "$OSM_PRIMARY" in geofabrik | osmfr) ;; *) echo "OSM_PRIMARY must be geofabrik or osmfr (got $OSM_PRIMARY)" >&2; exit 1 ;; esac
if [[ "$OSM_SOURCE" == auto && "$OSM_PRIMARY" == osmfr ]]; then OSM_SOURCE=osmfr; fi
OSM_EXTRACT_URL="${OSM_EXTRACT_URL:?set OSM_EXTRACT_URL in the region profile}"
OSMFR_BASE_URL="${OSMFR_BASE_URL:-https://download.openstreetmap.fr/extracts}"
# Where openstreetmap.fr publishes each extract's boundary, <path>.poly.
OSMFR_POLY_BASE_URL="${OSMFR_POLY_BASE_URL:-https://download.openstreetmap.fr/polygons}"
# Space-separated extract paths under OSMFR_BASE_URL used when Geofabrik is unreachable.
OSMFR_PATHS="${OSMFR_PATHS:-}"
# World-catalog profiles: openstreetmap.fr extracts that may contain the
# region, smallest first, "|" between candidates (each a space-separated set
# of paths merged together), e.g. "asia/japan/chugoku|asia/japan". The first
# whose polygon contains the region's polygon (OSM_CLIP_POLY), no boundary
# point more than OSMFR_CONTAIN_TOLERANCE_KM outside (except up to
# OSMFR_CONTAIN_MAX_OUTSIDE_FRACTION of the points: region polygons run out
# over open water), is used, and the region is cut out of it along its
# polygon. OSMFR_CHECK_CONTAINS=0 skips the check.
OSMFR_CANDIDATES="${OSMFR_CANDIDATES:-}"
OSMFR_CONTAIN_TOLERANCE_KM="${OSMFR_CONTAIN_TOLERANCE_KM:-10}"
OSMFR_CONTAIN_MAX_OUTSIDE_FRACTION="${OSMFR_CONTAIN_MAX_OUTSIDE_FRACTION:-0.12}"
# The country-level candidate (OSMFR_COUNTRY_CANDIDATE: the extracts of the
# region's ISO countries): by Geofabrik's tree the region lies inside its
# country, but its polygon can run far out over the sea (India's Western Zone:
# 27 % of its boundary, 200 km into the Arabian Sea), so the check there only
# guards against a wrong country (almost nothing of the region inside).
OSMFR_COUNTRY_CANDIDATE="${OSMFR_COUNTRY_CANDIDATE:-}"
OSMFR_COUNTRY_MAX_OUTSIDE_FRACTION="${OSMFR_COUNTRY_MAX_OUTSIDE_FRACTION:-0.6}"
OSMFR_CHECK_CONTAINS="${OSMFR_CHECK_CONTAINS:-1}"
# The region's boundary polygon (.poly; world-catalog profiles: written by
# world_catalog.py build, relative to the profile's directory). A source that
# is not the region's own extract is clipped along it (clip-region.sh).
OSM_CLIP_POLY="${OSM_CLIP_POLY:-}"
if [[ -n "$OSM_CLIP_POLY" && "$OSM_CLIP_POLY" != /* && -n "$REGION_PROFILE" ]]; then
  OSM_CLIP_POLY="$(dirname "$REGION_PROFILE")/$OSM_CLIP_POLY"
fi
# What download-osm.sh does (OSM_SOURCE=auto) when the profile's extract
# cannot be downloaded, a space-separated list tried in order: "osmfr"
# (default; hand-written profiles) the openstreetmap.fr extracts above;
# "parent" clips the region from its parent extract, OSM_PARENT_EXTRACT_URL,
# but only from a verified copy already in $SOURCES_DIR (nothing is
# downloaded); "none" nothing. World-catalog profiles: "parent osmfr".
OSM_FALLBACK="${OSM_FALLBACK:-osmfr}"
OSM_PARENT_EXTRACT_URL="${OSM_PARENT_EXTRACT_URL:-}"
# Free disk space kept for the rest of the build when download-osm.sh fetches
# an openstreetmap.fr extract; it also needs room for the extract and the
# region cut from it (twice the size the server reports).
OSM_DISK_RESERVE_BYTES="${OSM_DISK_RESERVE_BYTES:-5000000000}"

# Planetiler (OpenMapTiles schema) inputs. Downloaded on the host with curl so the
# build containers never need network access (works behind strict proxies too).
WATER_POLYGONS_URL="${WATER_POLYGONS_URL:-https://planetiler.onthegomap.com/water_polygons.parquet}"
NATURAL_EARTH_URL="${NATURAL_EARTH_URL:-https://naciscdn.org/naturalearth/packages/natural_earth_vector.zip}"
LAKE_CENTERLINES_URL="${LAKE_CENTERLINES_URL:-https://planetiler.onthegomap.com/lake_centerline.parquet}"
# Expected sha256 (hex) of each of the three files above. When one is set, the
# file (downloaded or already there) must match it, or it is deleted and the
# build stops. Empty: the checksum is printed in the build log and kept next to
# the file (<file>.sha256), so a log shows which copy went into the tiles. They
# are empty by default because the files are not versioned: the water polygons
# are regenerated about daily and the lake centerlines every few weeks under
# the same URL. Natural Earth (5.1.2, unchanged since 2022) is stable enough to
# pin: copy the checksum a build prints into NATURAL_EARTH_SHA256.
WATER_POLYGONS_SHA256="${WATER_POLYGONS_SHA256:-}"
NATURAL_EARTH_SHA256="${NATURAL_EARTH_SHA256:-}"
LAKE_CENTERLINES_SHA256="${LAKE_CENTERLINES_SHA256:-}"
# Country rules for routing (see prepare-admins.sh). The region profile names
# the country the region lies in: ISO 3166-1 alpha-2 code, the English name as
# in Valhalla's admin rules (e.g. "Netherlands", "India", "Japan"), and the
# expected driving side, which check-routing.sh verifies on the built tiles.
COUNTRY="${COUNTRY:-}"
COUNTRY_NAME="${COUNTRY_NAME:-}"
DRIVING_SIDE="${DRIVING_SIDE:-}"
# The country whose rules the routing tiles get, when it differs from COUNTRY:
# an extract of several countries that all drive on the same side (e.g.
# Malaysia, Singapore and Brunei) has no COUNTRY in packs.json, but one
# stand-in country for Valhalla. Defaults to COUNTRY / COUNTRY_NAME.
ADMIN_COUNTRY="${ADMIN_COUNTRY:-$COUNTRY}"
ADMIN_COUNTRY_NAME="${ADMIN_COUNTRY_NAME:-$COUNTRY_NAME}"
# 0: the source extract already is the region (world-catalog profiles), so it
# is used as is instead of being clipped to BBOX.
CLIP="${CLIP:-1}"
# Where state/province polygons (admin_level 4) come from:
#   empty  = the regional clip (default; clip-region.sh completes boundary relations)
#   source = the full, unclipped source extract
#   URL    = a wider extract (downloaded once into data/sources)
ADMIN_SOURCE_URL="${ADMIN_SOURCE_URL-}"
FONTS_URL="${FONTS_URL:-https://github.com/openmaptiles/fonts/releases/download/v2.0/v2.0.zip}"

# Container images, pinned so a rebuild uses the same tools as the last one.
# Planetiler 0.11.1 (released 2026-12-01), the newest release; "latest" is a
# moving 0.12.0 development snapshot. The digest is that of the 0.11.1 tag's
# multi-platform index. To move to a newer release, change both and rebuild a
# region to compare.
PLANETILER_IMAGE="${PLANETILER_IMAGE:-ghcr.io/onthegomap/planetiler:0.11.1@sha256:3f5f8bcac4bee091706ad1cbeb7d8cbd52632f507433e42b9dee7fcbbeca211b}"
# Valhalla is pinned: VALHALLA_GRAPH_LUA is a copy of this version's tag
# transform, and build-valhalla.sh stops when the two differ. Valhalla
# 3.9.3-abbd278e7, the "latest" image of 2026-12-07. To move to a newer one,
# refresh the copy too (infra/README.md, "Two-wheeler access").
VALHALLA_IMAGE="${VALHALLA_IMAGE:-ghcr.io/valhalla/valhalla-scripted@sha256:dc1af2bbb61dbc9b8fda66a10cd32eaa85cbf473d19506ff73c542053c479fbc}"
# Valhalla's tag transform (graph.lua) the routing tiles are built with:
# upstream's own plus Orbit's two-wheeler access rule. Empty builds with the
# one inside Valhalla (no two-wheeler rule, no version check).
VALHALLA_GRAPH_LUA="${VALHALLA_GRAPH_LUA-$INFRA_DIR/valhalla/graph.lua}"
OSMIUM_IMAGE="${OSMIUM_IMAGE:-orbit/osmium:local}"

# Languages for name:xx fields in the vector tiles (OpenMapTiles --languages).
# Region profiles set the local language(s), e.g. "en,hi" or "en,ja".
MAP_LANGUAGES="${MAP_LANGUAGES:-en}"

# Vector-tile layers left out of the map (Planetiler --exclude_layers): the
# OpenMapTiles layers no Orbit style draws. Points of interest ("poi") are
# kept: they add ~18 % to a city's map file (Amsterdam 18.2 -> 21.6 MB, Delhi
# NCR 23.7 -> 27.8 MB). Peaks (mountain_peak, name and height) and house
# numbers (shown from zoom 17) are kept too, now that the style draws them:
# house numbers added ~23 % in a dense city (Amsterdam 26.6 MB with both
# before they were drawn), peaks next to nothing. build-pmtiles.sh fails when
# an app style uses a layer in this list, so a style that starts drawing one
# must take it off here first. Empty keeps every layer.
MAP_EXCLUDE_LAYERS="${MAP_EXCLUDE_LAYERS-aeroway,aerodrome_label}"

# Optional terrain parts (build-terrain.sh, terrain.py): TERRAIN=1 builds
# <id>-terrain.pmtiles (Terrarium elevation tiles for the hillshade, up to
# TERRAIN_MAXZOOM; GLO-30 is 30 m, about one pixel at z12) and
# <id>-contours.pmtiles (lines every CONTOUR_INTERVAL m) from the Copernicus
# GLO-30 DEM and lists them in the region's manifest entry; the app offers
# them as an extra download ("Terrain"). Off by default: it needs GDAL and
# tippecanoe and downloads the DEM. A region built without TERRAIN=1 has none.
TERRAIN="${TERRAIN:-0}"
TERRAIN_MAXZOOM="${TERRAIN_MAXZOOM:-12}"
CONTOUR_INTERVAL="${CONTOUR_INTERVAL:-20}"

# Optional offline satellite imagery (build-satellite.sh, satellite.py):
# SATELLITE=1 builds <id>-satellite.pmtiles (true-colour raster tiles up to
# SATELLITE_MAXZOOM; Sentinel-2 is 10 m, about one pixel at z13-14) from open
# Copernicus Sentinel-2 L2A scenes and lists it in the region's manifest entry;
# the app offers it as an extra download ("Satellite"). Off by default: it needs
# GDAL, numpy and Pillow and downloads scene bands (large; see infra/README.md).
# SATELLITE_SEASON is an inclusive month window (MM-MM) picked for least cloud;
# SATELLITE_YEAR the acquisition year; SATELLITE_MAX_CLOUD the per-scene cloud cap
# (percent); SATELLITE_STAC the STAC API (default earth-search, free/anonymous);
# SATELLITE_FORMAT the tile codec (jpeg or webp); SATELLITE_BUDGET_MB a size
# warning. A region built without SATELLITE=1 has none.
SATELLITE="${SATELLITE:-0}"
SATELLITE_MAXZOOM="${SATELLITE_MAXZOOM:-13}"
SATELLITE_SEASON="${SATELLITE_SEASON:-06-09}"
SATELLITE_YEAR="${SATELLITE_YEAR:-2024}"
SATELLITE_MAX_CLOUD="${SATELLITE_MAX_CLOUD:-20}"
SATELLITE_SCENE_LIMIT="${SATELLITE_SCENE_LIMIT:-12}"
SATELLITE_STAC="${SATELLITE_STAC:-https://earth-search.aws.element84.com/v1}"
SATELLITE_FORMAT="${SATELLITE_FORMAT:-jpeg}"
SATELLITE_QUALITY="${SATELLITE_QUALITY:-80}"
SATELLITE_BUDGET_MB="${SATELLITE_BUDGET_MB:-200}"

# What the map tiles keep beyond the layers (infra/README.md, "Pack size";
# build-pmtiles.sh runs slim_tiles.py on Planetiler's output):
#   features   (default) only what the app styles can draw: the attributes
#              they read, the features their filters can accept, label
#              points inside their own tile. Kenya 224.7 → 183.8 MB (−18 %),
#              the Netherlands 605.7 → 474.5 MB (−22 %), from the published
#              tiles of 2026-11-27.
#   attributes the same without the filters (every feature kept)
#   0 / empty  Planetiler's tiles as they are
# MAP_SLIM_KEEP_KEYS: attributes kept in every layer besides the styles' own
# (comma-separated), e.g. for a style that is not in the checkout.
MAP_SLIM="${MAP_SLIM-features}"
MAP_SLIM_KEEP_KEYS="${MAP_SLIM_KEEP_KEYS:-}"
# Planetiler's simplification at z14, in tile pixels (Planetiler's default
# 0.0625). 0.125 moves no point more than 1/8 px of a z14 tile (~1.2 m at the
# equator, 0.75 m at 52° N): at most 1 px at zoom 16, 2 px at 17, where z14
# tiles are drawn overzoomed. Estimated −4 to −5 % of the map (z14 tiles of
# Kenya and the Netherlands simplified again at this tolerance).
MAP_SIMPLIFY_TOLERANCE_AT_MAX_ZOOM="${MAP_SIMPLIFY_TOLERANCE_AT_MAX_ZOOM:-0.125}"
# More Planetiler (OpenMapTiles profile) flags for the map: no style reads
# feature ids or the country codes on either side of a border (adm0_l/r).
MAP_PLANETILER_FLAGS="${MAP_PLANETILER_FLAGS---exclude-ids=true --boundary-country-names=false}"

# Planetiler memory. City-sized clips are small; 2 GB is plenty (raise for countries).
PLANETILER_JAVA_OPTS="${PLANETILER_JAVA_OPTS:--Xmx2g}"

# The (possibly merged) source extract that clip-region.sh cuts the region from.
SOURCE_PBF="$SOURCES_DIR/$REGION-source.osm.pbf"
REGION_PBF="$DATA_DIR/osm/$REGION.osm.pbf"
ADMIN_PBF="$DATA_DIR/osm/$REGION-admins.osm.pbf"
PMTILES_OUT="$DATA_DIR/tiles/$REGION.pmtiles"
# Dev routing tileset (every built region). package-region.sh points this at a
# per-region directory under $PACKS_WORK_DIR instead.
VALHALLA_DIR="${VALHALLA_DIR:-$DATA_DIR/valhalla}"
# Release-ready region packs (see package-region.sh) and their build scratch space.
PACKS_DIR="${PACKS_DIR:-$DATA_DIR/packs}"
PACKS_WORK_DIR="${PACKS_WORK_DIR:-$DATA_DIR/packs-work}"

# Pack size (infra/README.md, "Pack size").
# Extra valhalla_build_config flags for a pack's routing tiles. Edge bounding
# circles only speed up the router's search for the edges near a location a
# little, and take ~2.5 % of the tiles that gzip cannot shrink. Lanes, speed
# limits, signs, restrictions, the hierarchy and shortcuts are all kept.
PACK_VALHALLA_CONFIG_ARGS="${PACK_VALHALLA_CONFIG_ARGS---mjolnir-data-processing-build-bounding-circles False}"
# Pack files also published gzip-compressed as <file>.gz ("gzip" in
# packs.json; apps decompress while downloading and store the plain file).
# Kinds, space-separated; empty for none. Not the map by default (PMTiles tiles
# are compressed already: gzip saves ~0.1 %) nor transit (its sections are
# deflate-compressed). A copy that saves less than PACK_GZIP_MIN_SAVING percent
# is not published.
PACK_GZIP="${PACK_GZIP-search features routing search-index-v2}"
PACK_GZIP_LEVEL="${PACK_GZIP_LEVEL:-9}"
# Where the pack's files are published. With PACK_URL_BASE set (CI:
# https://github.com/<owner>/<repo>/releases/download/), every file in the
# region's packs.json entry gets an absolute "url":
# PACK_URL_BASE + PACK_RELEASE + "/" + name. Hand-written regions stay in the
# manifest's own release (packs-latest); world-catalog profiles name their
# continent's release (packs-<continent>[-<country>]). Empty: no "url" fields,
# file names are relative to the manifest (local packs, docker compose).
PACK_RELEASE="${PACK_RELEASE:-packs-latest}"
PACK_URL_BASE="${PACK_URL_BASE:-}"
PACK_GZIP_MIN_SAVING="${PACK_GZIP_MIN_SAVING:-10}"
# Pack files also published xz-compressed as <file>.xz ("xz" in packs.json;
# apps that know it download it instead of the gzip copy and store the same
# file as from the gzip copy). Kinds: map features routing transit
# search-index-v2 (packs_manifest.py XZ_KINDS). LZMA2 with an 8 MiB dictionary
# (xz -9e would use 64 MiB, which a phone would have to allocate to decode;
# 8 MiB makes the copy 0.1 % larger). Measured 2026-12 on the published
# packs, smaller than the gzip -9 copy: the binary search index 18-25 %
# (Amsterdam 10.4 → 8.5 MB, Tokyo 12.9 → 9.7 MB), routing 32 % (Amsterdam
# 15.4 → 10.4 MB) and features 24 % (Amsterdam 212 → 162 kB). The map gains
# nothing (its tiles are compressed) and transit about 1 %, so neither is on
# by default. Making the routing copy takes about 1 s per MB of tar on one
# core (Amsterdam's 45 MB: 43 s). A copy that is not at least
# PACK_XZ_MIN_SAVING percent smaller than the gzip copy (or the file, without
# one) is not published.
PACK_XZ="${PACK_XZ-search-index-v2 features routing}"
PACK_XZ_MIN_SAVING="${PACK_XZ_MIN_SAVING:-5}"
# The binary search index <id>-search-v2.bin (build-search-binary.sh,
# packages/search-core/FORMAT.md): 1 writes it (needs Java 17+), 0 leaves it out.
SEARCH_BINARY="${SEARCH_BINARY:-1}"

# Open building footprints in the map (build-pmtiles.sh, open_buildings.py;
# infra/README.md, "Open buildings"): MAP_OPEN_BUILDINGS=1 adds the footprints
# of Overture Maps' buildings theme (ODbL; Microsoft's and Google's footprints
# detected in imagery) that OSM does not have to the building layer of the z14
# tiles, where the 3D buildings are drawn. Off by default; a region profile
# turns it on (delhi-ncr). MAP_OPEN_BUILDINGS_MIN_AREA: footprints smaller
# than this many m² are left out (sheds and slivers; 48 % of Delhi NCR's are
# under 50 m²): with 50, Delhi NCR's map grows from 20.9 to 34.8 MB, with 0
# to 43.9 MB (2.43 million footprints, measured 2026-12-07). Enabling it for a
# published region means rebuilding its map. A fetch that fails or takes
# longer than MAP_OPEN_BUILDINGS_TIMEOUT seconds, or no pyarrow, builds the map
# without them (logged; the next BUILD=auto tries again). Uses
# OVERTURE_RELEASE and OVERTURE_PYTHON (below).
MAP_OPEN_BUILDINGS="${MAP_OPEN_BUILDINGS:-0}"
MAP_OPEN_BUILDINGS_TIMEOUT="${MAP_OPEN_BUILDINGS_TIMEOUT:-1800}"
MAP_OPEN_BUILDINGS_MIN_AREA="${MAP_OPEN_BUILDINGS_MIN_AREA:-50}"

# Estimated building heights (build-pmtiles.sh, open_buildings.py,
# building_heights.py; infra/README.md, "Open buildings"): most buildings carry
# no mapped height, so the style draws them at a flat one storey and a city of
# 3- and 12-storey blocks looks like one slab. MAP_ESTIMATE_BUILDING_HEIGHTS=1
# (default) fills a plausible render_height where none is mapped: for the open
# footprints from their Overture type/class and area (at fetch time), and for
# the tiles' own OpenStreetMap buildings from footprint area (a post-build pass,
# all regions). Estimates are approximate; a building that carries a real
# height or levels keeps it. 0 turns both off (the style's one-storey default
# applies). Adds only a small height tag per building (no new footprints).
MAP_ESTIMATE_BUILDING_HEIGHTS="${MAP_ESTIMATE_BUILDING_HEIGHTS:-1}"

# Raised flyover decks (build-pmtiles.sh, add-flyover-decks.sh,
# flyover_decks.py; infra/README.md, "Flyover decks"): MAP_FLYOVER_DECKS=1
# (default) adds the region's raised road bridges from its OSM clip as deck
# polygons ("flyover_deck" layer of the z14 tiles), which the app style
# extrudes from zoom 15. At most about +1 % of the map (Delhi NCR +0.21 MB,
# +1.0 %; Amsterdam +0.07 MB, +0.4 %; measured 2026-12-08). 0 builds the map
# without them.
MAP_FLYOVER_DECKS="${MAP_FLYOVER_DECKS:-1}"

# The settings a region's map tiles are built with (build-pmtiles.sh records
# them next to the tiles; package-region.sh rebuilds when they differ).
# The slim rules' hash changes when a style reads another attribute or draws
# another class (not with colour edits), so BUILD=auto rebuilds the tiles.
map_options() {
  printf 'exclude_layers=%s\n' "$MAP_EXCLUDE_LAYERS"
  printf 'simplify_tolerance_at_max_zoom=%s\n' "$MAP_SIMPLIFY_TOLERANCE_AT_MAX_ZOOM"
  printf 'planetiler_flags=%s\n' "$MAP_PLANETILER_FLAGS"
  if [[ -n "$MAP_SLIM" && "$MAP_SLIM" != 0 ]]; then
    printf 'slim=%s rules=%s keep=%s\n' "$MAP_SLIM" \
      "$(python3 -I "$INFRA_DIR/scripts/slim_tiles.py" rules --hash)" "$MAP_SLIM_KEEP_KEYS"
  else
    printf 'slim=0\n'
  fi
  # Only when on, so turning it on or off rebuilds the tiles and nothing else does.
  if [[ "$MAP_OPEN_BUILDINGS" == 1 ]]; then
    printf 'open_buildings=1 release=%s min_area=%s\n' "${OVERTURE_RELEASE:-newest}" "$MAP_OPEN_BUILDINGS_MIN_AREA"
  fi
  if [[ "$MAP_FLYOVER_DECKS" == 1 ]]; then
    printf 'flyover_decks=%s\n' "$(python3 -I "$INFRA_DIR/scripts/flyover_decks.py" version)"
  fi
  if [[ "$MAP_ESTIMATE_BUILDING_HEIGHTS" == 1 ]]; then
    printf 'estimate_building_heights=%s\n' "$(python3 -I "$INFRA_DIR/scripts/open_buildings.py" version)"
  fi
}

# Overture Maps places in the search index (build-search-index.sh, overture_places.py;
# infra/README.md, "Overture places"): businesses OSM lacks (coworking offices,
# bank branches, clinics) become index rows; a place OSM has keeps OSM's row.
# OVERTURE=0 builds the index from OSM only. So does a fetch that fails or takes
# longer than OVERTURE_TIMEOUT seconds, or no pyarrow (logged, not an error).
# OVERTURE_MAX_ROWS: at most this many Overture places per index, best first
# (0: no limit); every row stays in the phone's memory while the pack is loaded.
# OVERTURE_RELEASE: a release id ("2026-11-18.0"); empty for the newest.
# OVERTURE_PYTHON: a Python with pyarrow; empty: python3 when it has pyarrow,
# else a virtualenv in $DATA_DIR/venv/overture made from requirements-overture.txt.
OVERTURE="${OVERTURE:-1}"
OVERTURE_TIMEOUT="${OVERTURE_TIMEOUT:-900}"
OVERTURE_MAX_ROWS="${OVERTURE_MAX_ROWS:-30000}"
OVERTURE_RELEASE="${OVERTURE_RELEASE:-}"
OVERTURE_PYTHON="${OVERTURE_PYTHON:-}"
# The settings a search index is built with (build-search-index.sh records them
# next to the index; package-region.sh rebuilds when they differ).
search_options() {
  if [[ "$OVERTURE" == 1 ]]; then
    printf 'overture=1 max_rows=%s release=%s\n' "$OVERTURE_MAX_ROWS" "${OVERTURE_RELEASE:-newest}"
  else
    printf 'overture=0\n'
  fi
}

# overture_python — a Python that has pyarrow (OVERTURE_PYTHON), or nothing
# (status 1): python3 when it has pyarrow, else a virtualenv in
# $DATA_DIR/venv/overture made from requirements-overture.txt.
overture_python() {
  local py="${OVERTURE_PYTHON:-python3}" venv="$DATA_DIR/venv/overture"
  if "$py" -I -c 'import pyarrow' 2>/dev/null; then
    printf '%s\n' "$py"
    return 0
  fi
  [[ -z "$OVERTURE_PYTHON" ]] || return 1
  if ! "$venv/bin/python" -I -c 'import pyarrow' 2>/dev/null; then
    log "installing pyarrow for Overture data into $venv"
    python3 -m venv "$venv" >&2 &&
      timeout "$OVERTURE_TIMEOUT" "$venv/bin/python" -m pip install -q --disable-pip-version-check \
        -r "$INFRA_DIR/scripts/requirements-overture.txt" >&2 || return 1
  fi
  printf '%s\n' "$venv/bin/python"
}

# Transit timetables in region packs (package-region.sh -> <id>-transit.bin,
# built by infra/packs/transit from the feeds in its regions.json).
TRANSIT="${TRANSIT:-1}"                 # 0: packs without transit
TRANSIT_GTFS="${TRANSIT_GTFS:-}"        # local GTFS zips/directories instead of the region's feeds
TRANSIT_START="${TRANSIT_START:-yesterday}"  # first service day: YYYY-MM-DD, today or yesterday (UTC)
TRANSIT_DAYS="${TRANSIT_DAYS:-28}"      # days of service kept (packs are rebuilt weekly)
TRANSIT_MAX_MB="${TRANSIT_MAX_MB:-16}"  # size budget: the window shrinks (to 7 days) to fit
TRANSIT_CACHE_DIR="${TRANSIT_CACHE_DIR:-$SOURCES_DIR/transit}"  # GTFS downloads and feed lists
# When a feed (or feed list) cannot be loaded, or the timetables do not fit:
#   auto (default) fail the pack if the published manifest (PUBLISHED_MANIFEST) lists
#        transit for the region, so a feed outage never publishes it with less transit
#        or none (CI keeps its published files); otherwise warn and build without
#   1    always fail the pack;  0  always warn and build without the failed feeds
TRANSIT_STRICT="${TRANSIT_STRICT:-auto}"
TRANSIT_GTFS_LICENSE="${TRANSIT_GTFS_LICENSE:-}"  # licence (SPDX id) of TRANSIT_GTFS; a pack needs one to be published
# Region ids (space-separated; empty: none) rebuilt with their published transit
# file kept as it is: no transit is built and no feed downloaded for them, and
# their entry lists the file PUBLISHED_MANIFEST lists (the build fails when it
# lists none). The packs workflow's keep_transit input.
PACK_KEEP_TRANSIT="${PACK_KEEP_TRANSIT:-}"

# Data checks before a pack is accepted (package-region.sh runs region_checks.py pack;
# infra/README.md, "Pack data checks"). PUBLISHED_MANIFEST: the live packs.json (the
# packs workflow downloads it); a map, search, features or routing file more than
# CHECK_MAX_SHRINK smaller than the published one fails the pack, unless
# PACK_ALLOW_SHRINK is 1 / "all" or lists the region id (space-separated): a
# deliberate change such as lighter tiles or a smaller box. Files published below
# CHECK_SHRINK_MIN_BYTES are not compared.
PUBLISHED_MANIFEST="${PUBLISHED_MANIFEST:-}"
PACK_ALLOW_SHRINK="${PACK_ALLOW_SHRINK:-0}"
CHECK_MAX_SHRINK="${CHECK_MAX_SHRINK:-0.25}"
CHECK_SHRINK_MIN_BYTES="${CHECK_SHRINK_MIN_BYTES:-1000000}"
# Floors on what a pack holds (tiny islands have a few dozen search entries).
CHECK_MIN_SEARCH="${CHECK_MIN_SEARCH:-10}"
CHECK_MIN_FEATURES="${CHECK_MIN_FEATURES:-0}"
CHECK_MIN_MAP_TILES="${CHECK_MIN_MAP_TILES:-1}"
CHECK_MIN_ROUTING_TILES="${CHECK_MIN_ROUTING_TILES:-1}"
# Coverage: the largest share of the region's cells with places that may lack OSM data
# or routing tiles. Empty: 0.25 for hand-written profiles (city boxes), 0.5 for
# world-catalog ones (whole countries, where Overture can list places OSM has not named).
CHECK_MAX_GAP="${CHECK_MAX_GAP:-}"
# clip-region.sh: the clip's data must span at least this share of BBOX's width and height
# (not for the region's own extract used as it is, CLIP=0: see clip-region.sh).
CLIP_MIN_COVER="${CLIP_MIN_COVER:-0.2}"

log() { printf '\033[1;36m[orbit]\033[0m %s\n' "$*" >&2; }
# die_status STATUS MESSAGE… — print the error and exit with STATUS.
die_status() {
  local status="$1"
  shift
  printf '\033[1;31m[orbit] error:\033[0m %s\n' "$*" >&2
  exit "$status"
}
die() { die_status 1 "$@"; }

# Downloads retry connection errors, timeouts, stalled transfers and HTTP
# 408/429/5xx with exponential backoff and jitter: DOWNLOAD_ATTEMPTS tries,
# waiting DOWNLOAD_BACKOFF_SECONDS × 2^(n-1) plus up to half as much again
# before try n+1 (each wait at most DOWNLOAD_BACKOFF_MAX_SECONDS, plus
# jitter), or longer when the server's Retry-After asks for it (up to the same
# maximum). Defaults: 6 tries over ~8-12 minutes (15, 30, 60, 120, 240 s).
# Other HTTP errors (404, 403…) fail at once, with exit status 4 (a caller can
# tell "not there" from "unreachable"). curl's own retries are off, so
# the tries do not multiply: Geofabrik asks heavy users to go easy on it.
DOWNLOAD_ATTEMPTS="${DOWNLOAD_ATTEMPTS:-6}"
DOWNLOAD_BACKOFF_SECONDS="${DOWNLOAD_BACKOFF_SECONDS:-15}"
DOWNLOAD_BACKOFF_MAX_SECONDS="${DOWNLOAD_BACKOFF_MAX_SECONDS:-300}"

# download_retryable CURL_EXIT HTTP_CODE — true when a failed try is worth
# repeating: HTTP 408, 429 or 5xx, or a network error (DNS, connect, TLS
# handshake, timeout or stall, partial transfer, empty reply, send/receive).
download_retryable() {
  case "$2" in
    408 | 429 | 5[0-9][0-9]) return 0 ;;
    [1-9][0-9][0-9]) return 1 ;;
  esac
  case "$1" in
    5 | 6 | 7 | 16 | 18 | 28 | 35 | 52 | 55 | 56 | 92) return 0 ;;
  esac
  return 1
}

# download_wait TRY [RETRY_AFTER] — seconds to wait after failed try TRY.
download_wait() {
  local n="$1" after="${2:-}" cap="$DOWNLOAD_BACKOFF_MAX_SECONDS" wait
  wait=$((DOWNLOAD_BACKOFF_SECONDS * (1 << (n - 1))))
  if ((wait > cap)); then wait=$cap; fi
  if ((wait > 0)); then wait=$((wait + RANDOM % (wait / 2 + 1))); fi
  if [[ "$after" =~ ^[0-9]+$ ]] && ((after > wait)); then
    wait=$after
    if ((wait > cap)); then wait=$cap; fi
  fi
  printf '%s\n' "$wait"
}

# retry_after HEADERS — the last Retry-After (in seconds) in a curl -D dump.
retry_after() {
  [[ -f "$1" ]] || return 0
  tr -d '\r' < "$1" | awk 'tolower($1) == "retry-after:" { v = $2 } END { if (v ~ /^[0-9]+$/) print v }'
}

# download URL DEST — resumable, skips files that are already complete, retries
# as described above; exits with an error when every try failed.
download() {
  local url="$1" dest="$2"
  mkdir -p "$(dirname "$dest")"
  if [[ -s "$dest" && -z "${FORCE_DOWNLOAD:-}" ]]; then
    log "have $(basename "$dest") (set FORCE_DOWNLOAD=1 to refresh)"
    return 0
  fi
  [[ "$DOWNLOAD_ATTEMPTS" =~ ^[1-9][0-9]*$ ]] || die "DOWNLOAD_ATTEMPTS must be a number of tries (got $DOWNLOAD_ATTEMPTS)"
  log "downloading $url"
  local try=1 rc code wait what headers="$dest.headers"
  while :; do
    rc=0
    code="$(curl -fL --progress-bar --connect-timeout 30 --speed-limit 1000 --speed-time 300 \
      -D "$headers" -w '%{http_code}' -C - -o "$dest.part" "$url")" || rc=$?
    [[ "$rc" == 0 ]] && break
    code="${code: -3}"
    [[ "$code" =~ ^[1-9][0-9][0-9]$ ]] || code=""
    what="curl exit $rc${code:+, HTTP $code}"
    if [[ "$code" == 416 && -s "$dest.part" ]]; then
      # The partial file cannot be resumed (the extract was republished, or
      # it is complete): start it again, as one of the tries.
      log "cannot resume $(basename "$dest").part (HTTP 416); starting it again"
      rm -f "$dest.part"
    elif ! download_retryable "$rc" "$code"; then
      rm -f "$headers"
      die_status 4 "download failed: $url ($what; not retried)"
    fi
    if ((try >= DOWNLOAD_ATTEMPTS)); then
      rm -f "$headers"
      die "download failed: $url ($what) after $try tries"
    fi
    wait="$(download_wait "$try" "$(retry_after "$headers")")"
    try=$((try + 1))
    log "download failed ($what); try $try of $DOWNLOAD_ATTEMPTS in ${wait} s"
    sleep "$wait"
  done
  rm -f "$headers"
  mv "$dest.part" "$dest"
}

# source_sha256 FILE EXPECTED — with EXPECTED (a sha256 in hex) set, FILE must
# match it: a different file is deleted and the build stops. Without it the
# checksum is printed and kept in FILE.sha256 (worked out again only when the
# file is newer than that record).
source_sha256() {
  local file="$1" want="${2,,}" got name
  name="$(basename "$file")"
  [[ -z "$want" || "$want" =~ ^[0-9a-f]{64}$ ]] || die "the expected sha256 of $name is not 64 hex digits (got $2)"
  if [[ -z "$want" && -s "$file.sha256" && ! "$file" -nt "$file.sha256" ]]; then
    got="$(cat "$file.sha256")"
  else
    got="$(python3 -I -c 'import hashlib, sys
h = hashlib.sha256()
with open(sys.argv[1], "rb") as f:
    for b in iter(lambda: f.read(1 << 20), b""):
        h.update(b)
print(h.hexdigest())' "$file")" || die "cannot read $file"
    printf '%s\n' "$got" > "$file.sha256"
  fi
  if [[ -n "$want" && "$got" != "$want" ]]; then
    rm -f "$file" "$file.sha256"
    die "$name has sha256 $got, expected $want; the file was deleted (the source changed? update the expected checksum in config.sh)"
  fi
  log "$name sha256 $got${want:+ (as expected)}"
}

require_docker() {
  command -v docker >/dev/null || die "docker is required"
  docker info >/dev/null 2>&1 || die "docker daemon is not running"
}

# Extra `docker run` flags for containers that need the network (Valhalla's
# time-zone download). Behind an HTTPS proxy, e.g.:
#   DOCKER_RUN_ARGS="--network host -e https_proxy=$HTTPS_PROXY -v /path/ca.crt:/etc/ssl/certs/ca-certificates.crt:ro"
DOCKER_RUN_ARGS="${DOCKER_RUN_ARGS:-}"

# Run containers as the invoking user so output files are not root-owned.
DOCKER_USER="$(id -u):$(id -g)"

build_osmium_image() {
  if ! docker image inspect "$OSMIUM_IMAGE" >/dev/null 2>&1; then
    log "building $OSMIUM_IMAGE"
    # shellcheck disable=SC2086  # intentional word splitting of extra flags
    docker build ${DOCKER_BUILD_ARGS:-} -t "$OSMIUM_IMAGE" -f "$INFRA_DIR/docker/osmium.Dockerfile" "$INFRA_DIR/docker"
  fi
}

# osmium ARGS… — runs osmium-tool with paths under /data (= $DATA_DIR).
# Uses a host osmium binary when one is installed (USE_HOST_OSMIUM=0 to force
# Docker), otherwise a small Debian image built from docker/osmium.Dockerfile.
osmium() {
  if [[ "${USE_HOST_OSMIUM:-1}" != 0 ]] && command -v osmium >/dev/null 2>&1; then
    local args=() a
    for a in "$@"; do args+=("${a//\/data\//$DATA_DIR/}"); done
    command osmium "${args[@]}"
  else
    require_docker
    build_osmium_image
    docker run --rm --network none -u "$DOCKER_USER" -v "$DATA_DIR:/data" "$OSMIUM_IMAGE" "$@"
  fi
}
