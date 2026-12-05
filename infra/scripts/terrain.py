#!/usr/bin/env python3
"""Optional terrain for a region pack: hillshade elevation tiles and contour lines.

Built from the Copernicus GLO-30 digital elevation model (free and open under
the Copernicus licence; the credit "Contains modified Copernicus DEM data" is
written into both archives and shown by the app). Two optional pack parts come
out, so a user can add terrain to a region later ("Download terrain"):

  <id>-terrain.pmtiles    raster-dem tiles, Terrarium encoding, PNG, z0..TERRAIN_MAXZOOM
                          (the app draws a hillshade from them; GLO-30 is 30 m,
                          which is one pixel at about z12, so more zoom adds nothing)
  <id>-contours.pmtiles   vector tiles, layer "contour", attribute "ele" (metres),
                          lines every CONTOUR_INTERVAL m from z11 to z14; the app
                          draws every fifth as an index line with its height

    terrain.py plan    --bbox W,S,E,N [--minzoom 0] [--maxzoom 12]
                       Tile counts and the GLO-30 files a region needs. Offline.
    terrain.py dem     --bbox W,S,E,N --out DIR
                       Download the GLO-30 files that cover the box (AWS open data).
    terrain.py tiles   --bbox W,S,E,N --dem DIR --out FILE [--maxzoom 12]
                       Warp the DEM per tile and write FILE (PMTiles). Needs the GDAL
                       python bindings, numpy and Pillow, and `pip install pmtiles`.
    terrain.py contours --bbox W,S,E,N --dem DIR --out FILE [--interval 20]
                       gdal_contour, then tippecanoe, into FILE (PMTiles).

Everything that does not touch GDAL (tile maths, Terrarium encoding, GLO-30 file
names, the tile-writing loop) is plain Python and unit-tested (test_terrain.py).
"""
import argparse
import math
import os
import shutil
import subprocess
import sys
import urllib.error
import urllib.request

ATTRIBUTION = "Contains modified Copernicus DEM data"
GLO30_BASE = "https://copernicus-dem-30m.s3.amazonaws.com"
TILE_SIZE = 256
MAX_LAT = 85.0511287798066  # Web Mercator's limit
# Defaults (env overrides are applied by the shell wrapper, build-terrain.sh).
DEFAULT_MAXZOOM = 12
DEFAULT_CONTOUR_INTERVAL = 20  # metres; every 5th line is an index line in the app
CONTOUR_MINZOOM = 11
CONTOUR_MAXZOOM = 14
# A guess for the size check before building (PNG Terrarium, measured on mountainous and flat tiles).
PNG_BYTES_PER_TILE = (18_000, 60_000)


# --- tile maths --------------------------------------------------------------

def lon_to_x(lon, z):
    n = 1 << z
    return min(n - 1, max(0, int(math.floor((lon + 180.0) / 360.0 * n))))


def lat_to_y(lat, z):
    n = 1 << z
    lat = max(-MAX_LAT, min(MAX_LAT, lat))
    rad = math.radians(lat)
    y = (1.0 - math.asinh(math.tan(rad)) / math.pi) / 2.0 * n
    return min(n - 1, max(0, int(math.floor(y))))


def tile_range(bbox, z):
    """(x0, y0, x1, y1), inclusive, of the tiles at zoom z that cover bbox = (w, s, e, n)."""
    w, s, e, n = bbox
    return lon_to_x(w, z), lat_to_y(n, z), lon_to_x(e, z), lat_to_y(s, z)


def count_tiles(bbox, minzoom, maxzoom):
    total = 0
    for z in range(minzoom, maxzoom + 1):
        x0, y0, x1, y1 = tile_range(bbox, z)
        total += (x1 - x0 + 1) * (y1 - y0 + 1)
    return total


def tile_bounds_lonlat(z, x, y):
    """(w, s, e, n) of a tile in degrees."""
    n = 1 << z
    w = x / n * 360.0 - 180.0
    e = (x + 1) / n * 360.0 - 180.0
    north = math.degrees(math.atan(math.sinh(math.pi * (1 - 2 * y / n))))
    south = math.degrees(math.atan(math.sinh(math.pi * (1 - 2 * (y + 1) / n))))
    return w, south, e, north


def tile_bounds_3857(z, x, y):
    """(minx, miny, maxx, maxy) of a tile in Web Mercator metres."""
    size = 2 * math.pi * 6378137.0
    n = 1 << z
    minx = x / n * size - size / 2
    maxx = (x + 1) / n * size - size / 2
    maxy = size / 2 - y / n * size
    miny = size / 2 - (y + 1) / n * size
    return minx, miny, maxx, maxy


def estimate_bytes(bbox, minzoom, maxzoom):
    """(low, high) PNG size guess for the terrain archive, to warn before a long build."""
    n = count_tiles(bbox, minzoom, maxzoom)
    return n * PNG_BYTES_PER_TILE[0], n * PNG_BYTES_PER_TILE[1]


# --- Terrarium encoding ------------------------------------------------------

def terrarium_encode(height):
    """Height in metres to the (r, g, b) bytes of a Terrarium pixel: (r*256 + g + b/256) - 32768."""
    v = min(max(height + 32768.0, 0.0), 65535.99609375)
    r = int(v // 256)
    g = int(v % 256)
    b = int((v - math.floor(v)) * 256)
    return r, g, min(b, 255)


def terrarium_decode(r, g, b):
    return r * 256.0 + g + b / 256.0 - 32768.0


# --- Copernicus GLO-30 file names --------------------------------------------

def glo30_name(lat, lon):
    """Name of the 1 x 1 degree GLO-30 file whose south-west corner is (lat, lon), integers."""
    ns = "N" if lat >= 0 else "S"
    ew = "E" if lon >= 0 else "W"
    stem = f"Copernicus_DSM_COG_10_{ns}{abs(lat):02d}_00_{ew}{abs(lon):03d}_00_DEM"
    return stem


def glo30_names(bbox):
    """The GLO-30 stems covering bbox, one per whole degree square."""
    w, s, e, n = bbox
    out = []
    for lat in range(math.floor(s), math.ceil(n)):
        for lon in range(math.floor(w), math.ceil(e)):
            out.append(glo30_name(lat, lon))
    return out


def glo30_url(stem):
    return f"{GLO30_BASE}/{stem}/{stem}.tif"


# --- contour settings --------------------------------------------------------

def tippecanoe_args(out, geojsonseq, minzoom=CONTOUR_MINZOOM, maxzoom=CONTOUR_MAXZOOM):
    """The tippecanoe command (list) that turns gdal_contour's GeoJSON lines into the contour archive."""
    return [
        "tippecanoe", "-o", out, "-l", "contour", "-Z", str(minzoom), "-z", str(maxzoom), "--force",
        "--drop-densest-as-needed", "--simplification=6", "--maximum-tile-bytes=300000",
        "-T", "ele:int", "--name", "Orbit contours", "--attribution", ATTRIBUTION, geojsonseq,
    ]


def contour_command(dem, out, interval):
    """gdal_contour: lines every `interval` metres with the height in attribute "ele", as GeoJSON lines."""
    return ["gdal_contour", "-a", "ele", "-i", str(interval), "-f", "GeoJSONSeq", dem, out]


# --- tile writing -------------------------------------------------------------

def write_terrain_archive(out, bbox, minzoom, maxzoom, read_tile, progress=None):
    """Write the Terrarium PMTiles archive. `read_tile(z, x, y)` returns a TILE_SIZE x TILE_SIZE numpy
    float32 array of heights in metres (NaN or None: no data, the tile is left out). Needs numpy, Pillow
    and the `pmtiles` package. Returns the number of tiles written."""
    import io

    import numpy as np
    from PIL import Image
    from pmtiles.tile import Compression, TileType, zxy_to_tileid
    from pmtiles.writer import write

    tiles = []
    for z in range(minzoom, maxzoom + 1):
        x0, y0, x1, y1 = tile_range(bbox, z)
        for x in range(x0, x1 + 1):
            for y in range(y0, y1 + 1):
                tiles.append((zxy_to_tileid(z, x, y), z, x, y))
    tiles.sort()  # the archive is written in tile-id order
    written = 0
    with write(out) as writer:
        for i, (tid, z, x, y) in enumerate(tiles):
            h = read_tile(z, x, y)
            if h is None:
                continue
            h = np.asarray(h, dtype=np.float32)
            if np.isnan(h).all():
                continue
            h = np.nan_to_num(h, nan=0.0)
            v = np.clip(h + 32768.0, 0.0, 65535.99609375)
            r = np.floor(v / 256.0)
            g = np.floor(v % 256.0)
            b = np.floor((v - np.floor(v)) * 256.0)
            rgb = np.stack([r, g, b], axis=-1).astype(np.uint8)
            buf = io.BytesIO()
            Image.fromarray(rgb, "RGB").save(buf, "PNG", optimize=True)
            writer.write_tile(tid, buf.getvalue())
            written += 1
            if progress and i % 200 == 0:
                progress(i, len(tiles))
        if written == 0:
            raise RuntimeError("no elevation data in the box: nothing to write")
        w, s, e, n = bbox
        header = {
            "tile_type": TileType.PNG, "tile_compression": Compression.NONE,
            "min_lon_e7": int(w * 1e7), "min_lat_e7": int(s * 1e7), "max_lon_e7": int(e * 1e7), "max_lat_e7": int(n * 1e7),
            "center_zoom": min(maxzoom, 10), "center_lon_e7": int((w + e) / 2 * 1e7), "center_lat_e7": int((s + n) / 2 * 1e7),
        }
        metadata = {
            "name": "Orbit terrain", "format": "png", "encoding": "terrarium", "type": "baselayer",
            "minzoom": str(minzoom), "maxzoom": str(maxzoom), "tileSize": TILE_SIZE, "attribution": ATTRIBUTION,
            "description": "Terrarium-encoded elevation (Copernicus GLO-30), 1/256 m steps",
        }
        writer.finalize(header, metadata)
    return written


# --- commands that need the network, GDAL or tippecanoe ----------------------

def run(cmd, **kw):
    print("+ " + " ".join(cmd), file=sys.stderr)
    subprocess.run(cmd, check=True, **kw)


def cmd_plan(a):
    bbox = parse_bbox(a.bbox)
    lo, hi = estimate_bytes(bbox, a.minzoom, a.maxzoom)
    print(f"terrain tiles z{a.minzoom}..z{a.maxzoom}: {count_tiles(bbox, a.minzoom, a.maxzoom)}"
          f" (about {lo / 1e6:.0f}-{hi / 1e6:.0f} MB)")
    names = glo30_names(bbox)
    print(f"GLO-30 files: {len(names)}")
    for n in names:
        print(glo30_url(n))


def cmd_dem(a):
    os.makedirs(a.out, exist_ok=True)
    for stem in glo30_names(parse_bbox(a.bbox)):
        dest = os.path.join(a.out, stem + ".tif")
        if os.path.isfile(dest) and os.path.getsize(dest) > 0:
            continue
        url = glo30_url(stem)
        print(f"downloading {url}", file=sys.stderr)
        try:
            with urllib.request.urlopen(url, timeout=120) as res, open(dest + ".part", "wb") as f:
                shutil.copyfileobj(res, f)
        except urllib.error.HTTPError as e:
            if e.code == 404:  # open sea has no file
                print(f"  no file (open water): {stem}", file=sys.stderr)
                continue
            raise
        os.replace(dest + ".part", dest)


def dem_files(folder):
    return sorted(os.path.join(folder, f) for f in os.listdir(folder) if f.lower().endswith(".tif"))


def cmd_tiles(a):
    from osgeo import gdal  # the GDAL python bindings

    import numpy as np

    bbox = parse_bbox(a.bbox)
    files = dem_files(a.dem)
    if not files:
        sys.exit(f"no .tif files in {a.dem} (run the dem step first)")
    vrt = gdal.BuildVRT("/vsimem/orbit-dem.vrt", files)

    def read_tile(z, x, y):
        minx, miny, maxx, maxy = tile_bounds_3857(z, x, y)
        # A little margin keeps the hillshade seamless across tiles; cubic resampling smooths the 30 m steps.
        dst = gdal.Warp("", vrt, format="MEM", dstSRS="EPSG:3857", outputBounds=(minx, miny, maxx, maxy),
                        width=TILE_SIZE, height=TILE_SIZE, resampleAlg="cubic" if z >= 10 else "average",
                        outputType=gdal.GDT_Float32, dstNodata=float("nan"))
        return dst.GetRasterBand(1).ReadAsArray().astype(np.float32)

    n = write_terrain_archive(a.out, bbox, a.minzoom, a.maxzoom, read_tile,
                              progress=lambda i, t: print(f"  {i}/{t} tiles", file=sys.stderr))
    print(f"{n} tiles → {a.out} ({os.path.getsize(a.out) / 1e6:.1f} MB)", file=sys.stderr)


def cmd_contours(a):
    bbox = parse_bbox(a.bbox)
    files = dem_files(a.dem)
    if not files:
        sys.exit(f"no .tif files in {a.dem} (run the dem step first)")
    work = a.out + ".work"
    os.makedirs(work, exist_ok=True)
    w, s, e, n = bbox
    vrt = os.path.join(work, "dem.vrt")
    clip = os.path.join(work, "dem-clip.tif")
    lines = os.path.join(work, "contours.geojsons")
    run(["gdalbuildvrt", vrt] + files)
    # Slightly smoothed (average at 2x) so 30 m noise does not turn into jagged lines.
    run(["gdalwarp", "-overwrite", "-te", str(w), str(s), str(e), str(n), "-r", "average", "-tr", "0.0004166667", "0.0004166667",
         "-ot", "Float32", vrt, clip])
    run(contour_command(clip, lines, a.interval))
    run(tippecanoe_args(a.out, lines))
    shutil.rmtree(work, ignore_errors=True)
    print(f"contours → {a.out} ({os.path.getsize(a.out) / 1e6:.1f} MB)", file=sys.stderr)


def parse_bbox(text):
    w, s, e, n = (float(x) for x in text.split(","))
    if not (-180 <= w < e <= 180 and -90 <= s < n <= 90):
        raise SystemExit(f"bad bbox {text}")
    return (w, s, e, n)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    for name in ("plan", "dem", "tiles", "contours"):
        p = sub.add_parser(name)
        p.add_argument("--bbox", required=True, help="w,s,e,n")
        if name == "plan":
            p.add_argument("--minzoom", type=int, default=0)
            p.add_argument("--maxzoom", type=int, default=DEFAULT_MAXZOOM)
        if name == "dem":
            p.add_argument("--out", required=True, help="folder for the GLO-30 files")
        if name in ("tiles", "contours"):
            p.add_argument("--dem", required=True, help="folder with the GLO-30 .tif files")
            p.add_argument("--out", required=True)
        if name == "tiles":
            p.add_argument("--minzoom", type=int, default=0)
            p.add_argument("--maxzoom", type=int, default=DEFAULT_MAXZOOM)
        if name == "contours":
            p.add_argument("--interval", type=int, default=DEFAULT_CONTOUR_INTERVAL, help="metres between lines")
    a = ap.parse_args()
    {"plan": cmd_plan, "dem": cmd_dem, "tiles": cmd_tiles, "contours": cmd_contours}[a.cmd](a)


if __name__ == "__main__":
    main()
