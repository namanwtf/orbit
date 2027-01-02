#!/usr/bin/env python3
"""Optional satellite imagery for a region pack: self-built offline true-colour tiles.

Today the apps show satellite imagery from an online source, so it needs a network and
leaks the viewport to a third party. This builds our OWN raster layer from open Sentinel-2
L2A surface-reflectance scenes (Copernicus, free and open; the credit "Contains modified
Copernicus Sentinel data" is written into the archive and shown by the app), so a region
can carry a satellite layer that works with no network, like its map and routing packs.

One optional pack part comes out, offered per region like terrain ("Download satellite"):

  <id>-satellite.pmtiles  raster tiles, JPEG (or WEBP), true colour, z0..SATELLITE_MAXZOOM
                          (Sentinel-2 is 10 m, about one pixel at z13-14, so more zoom adds
                          nothing). Drawn by the app as a baselayer under the labels.

    satellite.py plan     --bbox W,S,E,N [--minzoom 0] [--maxzoom 13] [--budget-mb N]
                          Tile counts and a byte estimate for the box. Warns when the
                          estimate is over the size budget. Offline.
    satellite.py search   --bbox W,S,E,N --season MM-MM [--max-cloud 20] [--limit 12]
                          [--stac URL] [--collection NAME] [--out scenes.json]
                          Query a STAC API for the least-cloud Sentinel-2 L2A scenes in the
                          season window and write the picked scene list. Needs the network.
    satellite.py tiles    --bbox W,S,E,N --scenes scenes.json --out FILE [--maxzoom 13]
                          [--format jpeg|webp] [--quality 80]
                          Cloud-mask (SCL), mosaic (least-cloud first), true-colour correct,
                          reproject to web mercator and tile into FILE (PMTiles). Needs the
                          GDAL python bindings (or rasterio), numpy, Pillow and `pip install
                          pmtiles`, and reads the scenes' band assets (large; see the README
                          for the data source, storage and hosting decisions an owner must make).

Everything that does not touch GDAL or the network (tile maths, the STAC query, scene
selection, the SCL cloud mask, true-colour correction, least-cloud compositing, size
budgeting, the tile-writing loop) is plain Python and unit-tested (test_satellite.py) on
small synthetic fixtures; the heavy scene download and warp are isolated in the `search`
and `tiles` commands, which need real data and are NOT exercised by the tests.
"""
import argparse
import json
import os
import sys

# Tile maths are shared with terrain.py (same Web-Mercator XYZ scheme); reuse, don't duplicate.
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import terrain  # noqa: E402

ATTRIBUTION = "Contains modified Copernicus Sentinel data"
TILE_SIZE = 256
# Sentinel-2 true colour is 10 m; one pixel is about z13-14, so z13 is a sensible default cap.
DEFAULT_MAXZOOM = 13
# A default size budget per region (MB). Satellite is heavy; the app shows the cost and this
# keeps a city region in line with the "shrink packs" priority. Override with --budget-mb.
DEFAULT_BUDGET_MB = 200
# JPEG true-colour tiles, measured on city and mixed land/water tiles (low, high) bytes.
JPEG_BYTES_PER_TILE = (6_000, 22_000)
# Default STAC API: Element 84's earth-search is free and anonymous and indexes the Sentinel-2
# L2A cloud-optimised GeoTIFFs on the AWS open-data mirror. Microsoft's Planetary Computer is an
# alternative (needs SAS signing; see the README). No endpoint or credential is hardcoded beyond
# this default, and none is a secret.
DEFAULT_STAC = "https://earth-search.aws.element84.com/v1"
DEFAULT_COLLECTION = "sentinel-2-l2a"
# Sentinel-2 L2A Scene Classification Layer (SCL) class codes that are NOT usable imagery, so a
# pixel with one of these is masked out and taken from a clearer scene instead:
#   0 no data, 1 saturated/defective, 3 cloud shadow, 8 cloud medium, 9 cloud high, 10 thin cirrus.
# Kept as valid: 2 dark, 4 vegetation, 5 bare, 6 water, 7 unclassified, 11 snow.
SCL_MASKED_CLASSES = frozenset({0, 1, 3, 8, 9, 10})
# Surface-reflectance scaling. Processing baseline 04.00 (2022-01-25 on) stores reflectance as
# DN with an added offset of -1000 and a scale of 10000: reflectance = (DN + offset) / scale.
BOA_ADD_OFFSET = -1000
BOA_SCALE = 10000
# True-colour stretch: reflectance above this maps to white, then a gamma lift for a natural image.
DEFAULT_MAX_REFLECTANCE = 0.30
DEFAULT_GAMMA = 2.2
# The L2A true-colour bands, red/green/blue (earth-search asset keys).
RGB_ASSETS = ("red", "green", "blue")
SCL_ASSET = "scl"


# --- size budgeting ----------------------------------------------------------

def estimate_bytes(bbox, minzoom, maxzoom):
    """(low, high) JPEG size guess for the satellite archive, to warn before a long build."""
    n = terrain.count_tiles(bbox, minzoom, maxzoom)
    return n * JPEG_BYTES_PER_TILE[0], n * JPEG_BYTES_PER_TILE[1]


def within_budget(bbox, minzoom, maxzoom, budget_mb):
    """True when even the high estimate fits the budget (MB). budget_mb <= 0 means no budget."""
    if budget_mb is None or budget_mb <= 0:
        return True
    _lo, hi = estimate_bytes(bbox, minzoom, maxzoom)
    return hi <= budget_mb * 1_000_000


# --- STAC query and scene selection ------------------------------------------

def build_stac_search(bbox, date_range, max_cloud, collection=DEFAULT_COLLECTION, limit=100):
    """The POST body for a STAC /search: the scenes of `collection` that intersect `bbox`
    (w,s,e,n) within `date_range` ("YYYY-MM-DD/YYYY-MM-DD") with at most `max_cloud`% cloud.
    Standard STAC, so it works against earth-search and the Planetary Computer alike."""
    w, s, e, n = bbox
    return {
        "collections": [collection],
        "bbox": [w, s, e, n],
        "datetime": date_range,
        "query": {"eo:cloud_cover": {"lte": max_cloud}},
        "limit": limit,
        "sortby": [{"field": "properties.eo:cloud_cover", "direction": "asc"}],
    }


def season_range(season, year):
    """An ISO `date_range` ("start/end") for a season window given as "MM-MM" (inclusive months)
    in a year. A window that wraps the new year (e.g. "12-02") spans into the next year."""
    a, b = (int(x) for x in season.split("-"))
    if not (1 <= a <= 12 and 1 <= b <= 12):
        raise ValueError(f"bad season {season!r}: months must be 1-12")
    start = f"{year:04d}-{a:02d}-01"
    end_year = year if b >= a else year + 1
    # End at the last day of month b; STAC datetime ranges are inclusive of the end instant.
    last = _last_day(end_year, b)
    end = f"{end_year:04d}-{b:02d}-{last:02d}T23:59:59Z"
    return f"{start}T00:00:00Z/{end}"


def _last_day(year, month):
    if month == 12:
        return 31
    import datetime
    return (datetime.date(year, month + 1, 1) - datetime.timedelta(days=1)).day


def cloud_cover(item):
    """An item's cloud-cover percent (STAC eo:cloud_cover), or 100 when it records none."""
    props = item.get("properties", {}) if isinstance(item, dict) else {}
    c = props.get("eo:cloud_cover")
    return float(c) if isinstance(c, (int, float)) else 100.0


def select_scenes(items, max_cloud=20.0, limit=12):
    """Pick the scenes to mosaic from STAC `items`: drop any over `max_cloud`% cloud, sort
    least-cloud first, and keep at most `limit`. Ties break by id for a stable, idempotent list."""
    usable = [it for it in items if isinstance(it, dict) and cloud_cover(it) <= max_cloud]
    usable.sort(key=lambda it: (cloud_cover(it), str(it.get("id", ""))))
    return usable[:limit]


def scene_asset_urls(item, assets=RGB_ASSETS + (SCL_ASSET,)):
    """{asset key: href} for the band assets of a STAC item, skipping any it does not carry."""
    got = item.get("assets", {}) if isinstance(item, dict) else {}
    out = {}
    for key in assets:
        a = got.get(key)
        if isinstance(a, dict) and isinstance(a.get("href"), str):
            out[key] = a["href"]
    return out


# --- cloud mask --------------------------------------------------------------

def scl_valid_mask(scl):
    """Boolean array (True = usable) from a Sentinel-2 SCL band: False where the class is cloud,
    cloud shadow, cirrus, saturated/defective or no-data. Works on any numpy integer array."""
    import numpy as np
    scl = np.asarray(scl)
    masked = np.zeros(scl.shape, dtype=bool)
    for cls in SCL_MASKED_CLASSES:
        masked |= (scl == cls)
    return ~masked


# --- true-colour correction --------------------------------------------------

def to_reflectance(dn, offset=BOA_ADD_OFFSET, scale=BOA_SCALE):
    """Sentinel-2 L2A digital number to surface reflectance (baseline 04.00+: (DN+offset)/scale).
    Scalar or numpy array."""
    return (dn + offset) / scale


def true_colour_8bit(reflectance, gamma=DEFAULT_GAMMA, max_reflectance=DEFAULT_MAX_REFLECTANCE):
    """Surface reflectance to an 8-bit sRGB value: clip to [0, max_reflectance], normalise, apply
    a gamma lift, scale to 0-255 and round. Scalar or numpy array; negative reflectance → 0."""
    try:
        import numpy as np
        if isinstance(reflectance, np.ndarray):
            x = np.clip(reflectance / max_reflectance, 0.0, 1.0)
            x = np.power(x, 1.0 / gamma)
            return np.clip(np.round(x * 255.0), 0, 255).astype(np.uint8)
    except ImportError:
        pass
    x = min(max(reflectance / max_reflectance, 0.0), 1.0)
    x = x ** (1.0 / gamma)
    return int(round(x * 255.0))


# --- least-cloud compositing -------------------------------------------------

def composite_least_cloud(layers):
    """Mosaic a stack of candidate scenes into one RGB tile, least-cloud first.

    `layers` is an iterable of (rgb, valid) already ordered least-cloud first, where `rgb` is an
    HxWx3 uint8 array and `valid` an HxW bool array (True = usable, from scl_valid_mask). Each
    output pixel takes the first scene whose pixel is valid; pixels no scene covers stay 0 and
    the returned `covered` mask marks them, so the caller can drop a tile with no data."""
    import numpy as np
    layers = list(layers)
    if not layers:
        raise ValueError("no layers to composite")
    h, w = layers[0][1].shape
    out = np.zeros((h, w, 3), dtype=np.uint8)
    covered = np.zeros((h, w), dtype=bool)
    for rgb, valid in layers:
        take = valid & ~covered
        if take.any():
            out[take] = np.asarray(rgb)[take]
            covered |= take
        if covered.all():
            break
    return out, covered


# --- tile writing ------------------------------------------------------------

def write_satellite_archive(out, bbox, minzoom, maxzoom, read_tile, fmt="jpeg", quality=80,
                            progress=None):
    """Write the satellite PMTiles archive. `read_tile(z, x, y)` returns a TILE_SIZE x TILE_SIZE x 3
    uint8 RGB array, or None for a tile with no imagery (left out). `fmt` is "jpeg" or "webp".
    Needs numpy, Pillow and the `pmtiles` package. Returns the number of tiles written."""
    import io

    import numpy as np
    from PIL import Image
    from pmtiles.tile import Compression, TileType, zxy_to_tileid
    from pmtiles.writer import write

    fmt = fmt.lower()
    if fmt not in ("jpeg", "webp"):
        raise ValueError(f"format must be jpeg or webp, not {fmt!r}")
    tile_type = TileType.JPEG if fmt == "jpeg" else TileType.WEBP
    save_fmt, save_kw = ("JPEG", {"quality": quality, "optimize": True}) if fmt == "jpeg" \
        else ("WEBP", {"quality": quality, "method": 6})

    tiles = []
    for z in range(minzoom, maxzoom + 1):
        x0, y0, x1, y1 = terrain.tile_range(bbox, z)
        for x in range(x0, x1 + 1):
            for y in range(y0, y1 + 1):
                tiles.append((zxy_to_tileid(z, x, y), z, x, y))
    tiles.sort()  # the archive is written in tile-id order
    written = 0
    with write(out) as writer:
        for i, (tid, z, x, y) in enumerate(tiles):
            rgb = read_tile(z, x, y)
            if rgb is None:
                continue
            rgb = np.asarray(rgb, dtype=np.uint8)
            buf = io.BytesIO()
            Image.fromarray(rgb, "RGB").save(buf, save_fmt, **save_kw)
            writer.write_tile(tid, buf.getvalue())
            written += 1
            if progress and i % 200 == 0:
                progress(i, len(tiles))
        if written == 0:
            raise RuntimeError("no imagery in the box: nothing to write")
        w, s, e, n = bbox
        header = {
            "tile_type": tile_type, "tile_compression": Compression.NONE,
            "min_lon_e7": int(w * 1e7), "min_lat_e7": int(s * 1e7),
            "max_lon_e7": int(e * 1e7), "max_lat_e7": int(n * 1e7),
            "center_zoom": min(maxzoom, 12),
            "center_lon_e7": int((w + e) / 2 * 1e7), "center_lat_e7": int((s + n) / 2 * 1e7),
        }
        metadata = {
            "name": "Orbit satellite", "format": fmt, "type": "baselayer",
            "minzoom": str(minzoom), "maxzoom": str(maxzoom), "tileSize": TILE_SIZE,
            "attribution": ATTRIBUTION,
            "description": "True-colour surface reflectance (Copernicus Sentinel-2 L2A)",
        }
        writer.finalize(header, metadata)
    return written


# --- commands that need the network or GDAL ----------------------------------

def cmd_plan(a):
    bbox = parse_bbox(a.bbox)
    n = terrain.count_tiles(bbox, a.minzoom, a.maxzoom)
    lo, hi = estimate_bytes(bbox, a.minzoom, a.maxzoom)
    print(f"satellite tiles z{a.minzoom}..z{a.maxzoom}: {n} (about {lo / 1e6:.0f}-{hi / 1e6:.0f} MB)")
    if not within_budget(bbox, a.minzoom, a.maxzoom, a.budget_mb):
        print(f"WARNING: estimate is over the {a.budget_mb} MB budget; lower --maxzoom or the region size",
              file=sys.stderr)


def cmd_search(a):
    import urllib.request

    bbox = parse_bbox(a.bbox)
    body = build_stac_search(bbox, season_range(a.season, a.year), a.max_cloud, a.collection, limit=500)
    url = a.stac.rstrip("/") + "/search"
    print(f"querying {url} for {a.collection} scenes ({a.season}, <= {a.max_cloud}% cloud)", file=sys.stderr)
    req = urllib.request.Request(url, data=json.dumps(body).encode(), method="POST",
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=120) as res:
        doc = json.load(res)
    items = doc.get("features", []) if isinstance(doc, dict) else []
    picked = select_scenes(items, max_cloud=a.max_cloud, limit=a.limit)
    if not picked:
        sys.exit(f"no Sentinel-2 scenes under {a.max_cloud}% cloud for {a.season} in {url}")
    out = {
        "bbox": list(bbox), "season": a.season, "year": a.year, "collection": a.collection,
        "stac": a.stac, "attribution": ATTRIBUTION,
        "scenes": [{"id": it.get("id"), "cloud_cover": cloud_cover(it),
                    "datetime": it.get("properties", {}).get("datetime"),
                    "assets": scene_asset_urls(it)} for it in picked],
    }
    dest = a.out or "scenes.json"
    with open(dest, "w") as f:
        json.dump(out, f, indent=2)
    print(f"{len(picked)} scenes (clouds {picked and cloud_cover(picked[0]):.1f}"
          f"..{cloud_cover(picked[-1]):.1f}%) → {dest}", file=sys.stderr)


def cmd_tiles(a):
    # The heavy path: read each scene's band assets, warp per tile, mosaic and write. Isolated
    # here so the rest of the module tests without GDAL or a scene download. rasterio or the GDAL
    # python bindings, numpy and Pillow are needed; see the README for what real data this needs.
    import numpy as np

    try:
        from osgeo import gdal
    except ImportError:
        sys.exit("the GDAL python bindings are required for `tiles` (see infra/README.md)")

    bbox = parse_bbox(a.bbox)
    with open(a.scenes) as f:
        scenes = json.load(f).get("scenes", [])
    if not scenes:
        sys.exit(f"no scenes in {a.scenes} (run the search step first)")
    # Least-cloud first, so composite_least_cloud fills each pixel from the clearest scene.
    scenes = sorted(scenes, key=lambda sc: sc.get("cloud_cover", 100.0))

    def warp(href, minx, miny, maxx, maxy, resample):
        ds = gdal.Warp("", f"/vsicurl/{href}", format="MEM", dstSRS="EPSG:3857",
                       outputBounds=(minx, miny, maxx, maxy), width=TILE_SIZE, height=TILE_SIZE,
                       resampleAlg=resample)
        return ds.GetRasterBand(1).ReadAsArray()

    def read_tile(z, x, y):
        minx, miny, maxx, maxy = terrain.tile_bounds_3857(z, x, y)
        layers = []
        for sc in scenes:
            assets = sc.get("assets", {})
            if not all(k in assets for k in RGB_ASSETS):
                continue
            bands = [warp(assets[k], minx, miny, maxx, maxy, "cubic") for k in RGB_ASSETS]
            refl = [true_colour_8bit(to_reflectance(b.astype(np.float32))) for b in bands]
            rgb = np.stack(refl, axis=-1)
            if SCL_ASSET in assets:
                scl = warp(assets[SCL_ASSET], minx, miny, maxx, maxy, "near")
                valid = scl_valid_mask(scl)
            else:
                valid = (np.asarray(bands).sum(axis=0) > 0)
            layers.append((rgb, valid))
        if not layers:
            return None
        rgb, covered = composite_least_cloud(layers)
        return rgb if covered.any() else None

    n = write_satellite_archive(a.out, bbox, a.minzoom, a.maxzoom, read_tile, fmt=a.format,
                                quality=a.quality,
                                progress=lambda i, t: print(f"  {i}/{t} tiles", file=sys.stderr))
    print(f"{n} tiles → {a.out} ({os.path.getsize(a.out) / 1e6:.1f} MB)", file=sys.stderr)


def parse_bbox(text):
    return terrain.parse_bbox(text)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    p = sub.add_parser("plan")
    p.add_argument("--bbox", required=True, help="w,s,e,n")
    p.add_argument("--minzoom", type=int, default=0)
    p.add_argument("--maxzoom", type=int, default=DEFAULT_MAXZOOM)
    p.add_argument("--budget-mb", type=int, default=DEFAULT_BUDGET_MB, help="warn over this size (0: no budget)")
    s = sub.add_parser("search")
    s.add_argument("--bbox", required=True, help="w,s,e,n")
    s.add_argument("--season", required=True, help="inclusive month window MM-MM, e.g. 06-09")
    s.add_argument("--year", type=int, default=2024)
    s.add_argument("--max-cloud", type=float, default=20.0, help="drop scenes cloudier than this percent")
    s.add_argument("--limit", type=int, default=12, help="most scenes to mosaic")
    s.add_argument("--stac", default=DEFAULT_STAC, help="STAC API base URL")
    s.add_argument("--collection", default=DEFAULT_COLLECTION)
    s.add_argument("--out", default="", help="where to write the picked scene list (JSON)")
    t = sub.add_parser("tiles")
    t.add_argument("--bbox", required=True, help="w,s,e,n")
    t.add_argument("--scenes", required=True, help="the scene list from the search step")
    t.add_argument("--out", required=True)
    t.add_argument("--minzoom", type=int, default=0)
    t.add_argument("--maxzoom", type=int, default=DEFAULT_MAXZOOM)
    t.add_argument("--format", choices=("jpeg", "webp"), default="jpeg")
    t.add_argument("--quality", type=int, default=80)
    a = ap.parse_args()
    {"plan": cmd_plan, "search": cmd_search, "tiles": cmd_tiles}[a.cmd](a)


if __name__ == "__main__":
    main()
