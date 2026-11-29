#!/usr/bin/env bash
# Glyph PBFs for map labels (Noto Sans, SIL OFL), served next to the tiles.
source "$(dirname "$0")/config.sh"
download "$FONTS_URL" "$SOURCES_DIR/fonts.zip"
rm -rf "$DATA_DIR/fonts" && mkdir -p "$DATA_DIR/fonts"
python3 -I -c 'import sys, zipfile; zipfile.ZipFile(sys.argv[1]).extractall(sys.argv[2])' \
  "$SOURCES_DIR/fonts.zip" "$DATA_DIR/fonts"
log "$(find "$DATA_DIR/fonts" -mindepth 1 -maxdepth 1 -type d | wc -l) font stacks in $DATA_DIR/fonts"
