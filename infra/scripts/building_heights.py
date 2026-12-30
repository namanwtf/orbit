#!/usr/bin/env python3
"""Estimate a plausible building height where the map data gives none.

Most buildings carry no height anywhere in the data: OpenStreetMap maps a
`height` or `building:levels` tag on only a small share of buildings (very few
across India), and the imagery-detected footprints Overture adds rarely have
one. Without a height the app's style draws the building at a flat one-storey
default, so a 3-storey house and a 12-storey apartment block extrude to the
same slab and a city reads as a field of identical cubes.

This module turns the signals that ARE usually present — a building's
type/class (from Overture) and its footprint area — into a plausible storey
count, so buildings without a mapped height still vary. The estimate is
approximate by design; buildings that DO carry a real height keep it (the
caller only fills the gaps).

Two signals, type first, area second:

  * Type/class, when known, sets a storey range. The ranges below are typical
    norms, not measurements: a house is 1-2 storeys, a terrace 2-3, an
    apartment block several, a warehouse one, and so on. Sources: the
    OpenStreetMap `building` and `building:levels` wiki pages (typical level
    counts per building value) and common urban massing. They are kept
    deliberately conservative so an estimate is never absurd.
  * Footprint area is a secondary signal only. A tiny footprint is never a
    tower, so it caps the storeys down whatever the type says; a very large
    footprint with no type is almost always low-rise (a mall, a shed, a
    warehouse), so it is treated as such.

Within a type's range the storey count varies deterministically with the
building's position (a hash of its rounded centroid), so neighbouring
same-type buildings differ by a storey or two instead of forming one uniform
slab, and — being derived from the footprint, not from chance — the same
building gets the same height every rebuild, which keeps packs stable and
tests deterministic.

Pure standard-library helpers, so they are cheap to unit-test:

    estimate_floors(kind, area_m2, key)   -> whole storeys  (>= 1)
    estimate_height_m(kind, area_m2, key) -> whole metres    (clamped)
    normalize_kind(subtype, cls)          -> a key into TYPE_FLOORS, or None
    variation_key(*parts)                 -> a stable int from rounded parts
"""
import hashlib
import math
import struct

# Bumped whenever the heuristic below changes, or the estimate pass fills a
# different set of buildings, so config.sh's map-options stamp changes and
# BUILD=auto rebuilds the affected tiles.
# 2: the estimate pass also fills buildings that carry OpenMapTiles' 5 m
#    "unknown" default (render_height == 5, no levels/height), which is almost
#    every OSM building — before, they kept the flat 5 m sentinel.
HEURISTIC_VERSION = 2

# Metres per storey, matching the rest of the pipeline (open_buildings.FLOOR_M).
FLOOR_M = 3.0
# An estimate is at least one storey and never a skyscraper: a type- or
# area-driven guess that lands absurdly tall is a sign of bad input, not a real
# tower (real towers carry a mapped height and skip estimation entirely).
MIN_FLOORS = 1
MAX_EST_FLOORS = 40
MAX_EST_HEIGHT_M = int(MAX_EST_FLOORS * FLOOR_M)

# Typical storey range (min, max inclusive) per building type. Keys are the
# normalised values normalize_kind() produces from Overture's `class` (specific,
# preferred) and `subtype` (broad, the fallback). Ranges are conservative norms
# (OSM building / building:levels wiki, common urban massing), not measurements.
TYPE_FLOORS = {
    # --- dwellings ---------------------------------------------------------
    "house": (1, 2),            # detached/semi/bungalow/cabin: a home
    "terrace": (2, 3),          # row/terraced/townhouse
    "residential": (2, 4),      # a residential building, multi-unit, type unsaid
    "apartments": (3, 8),       # a block of flats
    "dormitory": (3, 6),        # halls of residence
    # --- work --------------------------------------------------------------
    "office": (3, 10),
    "commercial": (1, 3),       # shops, retail, supermarket, kiosk
    "hotel": (3, 10),
    "industrial": (1, 2),       # factory/manufacture
    "warehouse": (1, 1),        # single tall shed
    "outbuilding": (1, 1),      # shed/garage/carport/hut/barn/greenhouse/service
    # --- civic / public ----------------------------------------------------
    "education": (2, 4),        # school/college/university/kindergarten
    "medical": (2, 6),          # hospital/clinic
    "civic": (1, 4),            # government/public/civic halls
    "religious": (1, 2),        # often one tall storey; kept low
    "transportation": (1, 3),   # stations, parking structures, terminals
    "agricultural": (1, 1),
}

# Overture `class` -> a TYPE_FLOORS key. Only the classes that differ from a
# plain reading of the class name are listed; an exact class-name match
# (e.g. "office", "warehouse") is picked up without an entry here.
_CLASS = {
    "detached": "house", "semidetached_house": "terrace", "house": "house",
    "bungalow": "house", "cabin": "house", "static_caravan": "house",
    "terrace": "terrace", "townhouse": "terrace", "row": "terrace",
    "apartments": "apartments", "residential": "residential", "dormitory": "dormitory",
    "shed": "outbuilding", "garage": "outbuilding", "garages": "outbuilding",
    "carport": "outbuilding", "hut": "outbuilding", "barn": "agricultural",
    "greenhouse": "agricultural", "farm": "agricultural", "farm_auxiliary": "agricultural",
    "service": "outbuilding", "hangar": "warehouse", "warehouse": "warehouse",
    "factory": "industrial", "manufacture": "industrial", "industrial": "industrial",
    "retail": "commercial", "supermarket": "commercial", "kiosk": "commercial",
    "commercial": "commercial", "office": "office", "hotel": "hotel",
    "school": "education", "kindergarten": "education", "college": "education",
    "university": "education", "hospital": "medical", "clinic": "medical",
    "church": "religious", "cathedral": "religious", "chapel": "religious",
    "mosque": "religious", "temple": "religious", "synagogue": "religious",
    "shrine": "religious", "religious": "religious", "government": "civic",
    "public": "civic", "civic": "civic", "hospital_building": "medical",
    "train_station": "transportation", "parking": "transportation",
    "transportation": "transportation",
}

# Overture `subtype` (broad) -> a TYPE_FLOORS key, used when the class gives
# nothing. Overture's subtype vocabulary.
_SUBTYPE = {
    "residential": "residential", "commercial": "commercial", "industrial": "industrial",
    "education": "education", "medical": "medical", "civic": "civic",
    "entertainment": "commercial", "religious": "religious", "military": "civic",
    "service": "outbuilding", "transportation": "transportation",
    "agricultural": "agricultural", "outbuilding": "outbuilding",
}


def normalize_kind(subtype, cls):
    """A TYPE_FLOORS key for an Overture building's (subtype, class), or None
    when neither says anything usable. Class (specific) wins over subtype."""
    for value, table in ((cls, _CLASS), (subtype, _SUBTYPE)):
        if isinstance(value, str):
            v = value.strip().lower()
            if v in table:
                return table[v]
            if v in TYPE_FLOORS:  # already a canonical key (e.g. "office")
                return v
    return None


def _area_range(area_m2):
    """(min, max) storeys for a building with no usable type, from footprint
    area alone: small is low, a large footprint is a low-rise shed/mall, and a
    mid-size urban footprint may be a few storeys."""
    if area_m2 is None:
        return (1, 3)
    if area_m2 < 60:
        return (1, 2)
    if area_m2 < 300:
        return (1, 3)
    if area_m2 < 1500:
        return (2, 4)
    return (1, 2)  # a big footprint with no type: a mall/warehouse, low-rise


def _clamp_for_area(lo, hi, area_m2):
    """Lower a type's range for a tiny footprint: whatever the label, a
    building on a very small footprint is not a tower."""
    if area_m2 is None:
        return lo, hi
    if area_m2 < 25:
        hi = min(hi, 1)
    elif area_m2 < 45:
        hi = min(hi, 2)
    elif area_m2 < 80:
        hi = min(hi, 4)
    lo = min(lo, hi)
    return lo, hi


def floor_range(kind, area_m2):
    """The (min, max) storey range for a building of this kind and footprint,
    type first and area second, clamped into the module's bounds."""
    if kind in TYPE_FLOORS:
        lo, hi = TYPE_FLOORS[kind]
        lo, hi = _clamp_for_area(lo, hi, area_m2)
    else:
        lo, hi = _area_range(area_m2)
    lo = max(MIN_FLOORS, min(lo, MAX_EST_FLOORS))
    hi = max(lo, min(hi, MAX_EST_FLOORS))
    return lo, hi


def variation_key(*parts):
    """A stable non-negative int from the parts (numbers, rounded by the
    caller), the same on every run and Python build (MD5 of their bytes, so it
    does not depend on hash randomisation)."""
    h = hashlib.md5()
    for p in parts:
        # round to an int grid so tiny coordinate jitter does not change the key
        h.update(struct.pack("<q", int(round(p))))
    return int.from_bytes(h.digest()[:8], "little")


def estimate_floors(kind, area_m2, key):
    """Whole storeys (>= 1) for a building with no mapped height: a count
    inside the type/area range, varied deterministically by key so a block of
    like buildings is not one flat slab."""
    lo, hi = floor_range(kind, area_m2)
    span = hi - lo + 1
    return lo + (int(key) % span if span > 1 else 0)


def estimate_height_m(kind, area_m2, key):
    """A plausible render_height in whole metres for a building with no mapped
    height. Never below one storey, never above MAX_EST_HEIGHT_M."""
    floors = estimate_floors(kind, area_m2, key)
    h = int(round(floors * FLOOR_M))
    return max(int(round(FLOOR_M)), min(h, MAX_EST_HEIGHT_M))


def polygon_area_m2(ring_lonlat):
    """Approximate area (m²) of a lon/lat ring by an equirectangular projection
    about its own latitude. Good enough as a secondary signal for a single
    building footprint."""
    n = len(ring_lonlat)
    if n < 3:
        return 0.0
    lat0 = sum(p[1] for p in ring_lonlat) / n
    mlat = 111320.0
    mlon = 111320.0 * math.cos(math.radians(lat0))
    a = 0.0
    for i in range(n):
        x0, y0 = ring_lonlat[i]
        x1, y1 = ring_lonlat[(i + 1) % n]
        a += (x0 * mlon) * (y1 * mlat) - (x1 * mlon) * (y0 * mlat)
    return abs(a) / 2.0
