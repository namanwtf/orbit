#!/usr/bin/env bash
# Full pipeline for one region (REGION=<profile in infra/regions/>, default delhi-ncr):
# download → clip → admins → pmtiles → fonts → valhalla (all regions) → indexes → manifest.
# Run it once per region; Valhalla and the manifest always cover every built region.
# Roughly 10–20 min on a 4-core / 8 GB cloud machine; needs ~8 GB of disk
# (most of it cached source downloads in infra/data/sources).
source "$(dirname "$0")/config.sh"
here="$(dirname "$0")"
"$here/download-osm.sh"
"$here/clip-region.sh"
"$here/prepare-admins.sh"
"$here/build-pmtiles.sh"
"$here/download-fonts.sh"
"$here/build-valhalla.sh"
"$here/build-search-index.sh"
"$here/write-regions-manifest.sh"
log "done. start the stack with: docker compose -f infra/docker-compose.yml up"
