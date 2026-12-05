#!/usr/bin/env python3
"""Build a compact place-search index for a region pack from an OSM GeoJSONSeq export.

Input:  GeoJSONSeq from `osmium export` of named places / POIs / roads.
Output: JSON {"v":3,"region":..,"attribution":..,"tags":{..},"loc":[..],"items":[[name, kind, lon, lat, rank(, latin)(, details)], ...]}

  * Coordinates are rounded to 5 decimals (~1 m). Roads are collapsed to one
    entry per (name, ~1 km cell) so long roads don't flood results.
  * v2 adds an optional 6th element: a Latin transliteration of names written
    in Cyrillic, Greek or Devanagari (table: packages/search-core/src/main/
    resources/org/orbitmaps/search/translit.tsv, shared with the app library).
  * Name variants (name, name:<local language>, alt_name, old_name, short_name,
    official_name, int_name, loc_name and, for important places, other
    name:<lang> tags) become extra entries with the same kind and coordinates
    as the place's main entry, which comes first. Clients that read only the
    first five elements (apps/web) keep working; packages/search-core groups
    entries by (kind, lon, lat) and shows the main name.
  * v3 adds address entries and place details (the app reads v2 files as before;
    apps/web and the row-length check in search.yml read the first five
    elements and ignore the rest):
      - Address entries: every feature with addr:housenumber (an address
        point, or a building that carries one) becomes an entry of kind
        "address" and rank ADDRESS_RANK, named "<housenumber>, <street>,
        <place>, <suburb>, <city>" ("H-34, Sector 29, Gurgaon"), so an address
        typed the way it is written in India or anywhere else is found offline.
        One entry per address string per ~100 m. An address with no street,
        place or suburb is dropped (a bare number says nothing).
      - Details: an optional LAST element of a row, an object with short keys,
        empty values omitted, only on a place's main entry (never on name
        variants or address entries): "p" phone, "h" opening_hours, "w" website
        (without "https://"), "c" cuisine (raw OSM value, at most 3), "wc"
        wheelchair ("y", "l" limited, "n"), "a" address line ("H-34, Sector
        29": housenumber + street or place) and "l" the index of its locality
        ("Sector 29, Gurgaon 122001") in the top-level "loc" list, which holds
        each distinct locality once. A row is [name, kind, lon, lat, rank],
        then the Latin form (a string) when there is one, then the details
        (an object) when there are any, so a reader tells them apart by type.
  * "tags" (optional, written before "items") maps the OSM tags of the app's
    category chips (CATEGORY_TAGS: Fuel, Coffee, Toilets, ATM, Pharmacy, ...)
    to the positions of their places' entries in "items":
    {"amenity=cafe": [12, 80, ...], "shop=supermarket": [...], "atm=yes": [...]}.
    Only those tags are written, not every amenity or shop value, so the
    section stays small. The rows themselves are unchanged, so clients that
    only read "items" (apps/web, older apps, the row-length check in
    search.yml) keep working. Only a place's main entry is listed, never its
    name variants. A file with a "tags" key (even an empty one) was written by
    a builder that knows about tags; older files have none. The app reads the
    section only when it comes before "items" (one streaming pass).
  * De-duplication: one entry per name and kind per ~1 km cell for roads,
    areas, cities, stations, stops, airports, landmarks and parks (a road is
    split into many ways; a station has platforms and stop positions that
    share its name), per ~100 m cell for shops, food, amenities and the other
    kinds (two branches of a chain a few streets apart are two places).
  * Unnamed toilets, ATMs and pharmacies get an entry too, named after what
    they are ("Toilets", "ING ATM"), so category search finds them; their rank
    is low, so named places come first in text search.

Usage:
  build_search_index.py IN.geojsonseq OUT.json [REGION]
  build_search_index.py --self-test CASES.tsv     # check the transliterator

Data is (c) OpenStreetMap contributors, ODbL. The output is a derivative
database and is served, not committed (see docs/data-sources.md).
"""
import json
import os
import sys
import unicodedata
from pathlib import Path

INDEX_VERSION = 3
# Address entries (addr:housenumber features) rank below every named place.
ADDRESS_RANK = 10
MAX_PHONE = 40
MAX_HOURS = 200
MAX_WEBSITE = 100
MAX_CUISINE = 60
MAX_CUISINES = 3
ATTRIBUTION = "© OpenStreetMap contributors (ODbL)"
MAX_NAME = 80
# Places at or above this rank also get their other-language names (name:xx).
IMPORTANT_RANK = 70
MAX_FOREIGN_NAMES = 16
# A name:xx language counts as local when it appears on this share of the
# region's named features (e.g. name:hi around Delhi, name:nl in Amsterdam).
LOCAL_LANG_SHARE = 0.05
VARIANT_KEYS = ("name", "int_name", "alt_name", "old_name", "short_name", "official_name", "loc_name")
# The tags written to "tags": exactly the OSM tags of the app's category chips,
# SearchCategory.tags in apps/android/app/src/main/java/org/orbitmaps/app/
# search/categories/SearchCategory.kt ("atm=yes" puts a bank with a cash
# machine under ATM). test_build_search_index.py and the app's
# CategoryTagsAgreementTest fail when the two lists differ: change them together.
CATEGORY_TAGS = (
    "amenity=atm",
    "amenity=cafe",
    "amenity=charging_station",
    "amenity=fast_food",
    "amenity=food_court",
    "amenity=fuel",
    "amenity=hospital",
    "amenity=parking",
    "amenity=pharmacy",
    "amenity=police",
    "amenity=restaurant",
    "amenity=toilets",
    "atm=yes",
    "healthcare=hospital",
    "healthcare=pharmacy",
    "shop=coffee",
    "shop=supermarket",
)
# Unnamed places that are still worth finding by category, and what to call them.
UNNAMED = {"amenity=toilets": "Toilets", "amenity=atm": "ATM", "amenity=pharmacy": "Pharmacy"}
UNNAMED_RANK = 20
# De-duplication cells (decimal digits of lon/lat). ~1 km for kinds where
# same-name entries close together are one thing (a road's ways, a station's
# platforms and stop positions, a park's polygons); ~100 m for the rest (shops,
# food, amenities: branches of a chain a few streets apart are separate places).
COARSE_KINDS = ("road", "area", "city", "station", "metro", "stop", "airport", "landmark", "park")
COARSE_DIGITS = 2
FINE_DIGITS = 3

TABLE_ENV = "ORBIT_TRANSLIT_TABLE"
DEFAULT_TABLE = (Path(__file__).resolve().parent.parent.parent / "packages" / "search-core" / "src" / "main"
                 / "resources" / "org" / "orbitmaps" / "search" / "translit.tsv")


# --------------------------------------------------------------------------
# Transliteration (same algorithm as org.orbitmaps.search.Transliterator)
# --------------------------------------------------------------------------
LABIALS = ("p", "b", "m")


def _script_of(ch):
    o = ord(ch)
    if 0x0400 <= o <= 0x052F:
        return "cyrl"
    if 0x0370 <= o <= 0x03FF or 0x1F00 <= o <= 0x1FFF:
        return "grek"
    if 0x0900 <= o <= 0x097F:
        return "deva"
    return None


class Transliterator:
    def __init__(self, path):
        self.table = {}
        self.maxlen = 1
        with open(path, encoding="utf-8") as f:
            for line in f:
                line = line.rstrip("\n")
                if not line or line.startswith("#"):
                    continue
                cols = line.split("\t")
                if len(cols) < 4:
                    raise ValueError(f"bad translit row: {line!r}")
                script, cls, src, latin = cols[:4]
                latin = " " if latin == "_" else latin
                self.table[src] = (script, cls, latin)
                self.maxlen = max(self.maxlen, len(src))

    @staticmethod
    def handles(text):
        return any(_script_of(c) for c in text)

    def _match(self, s, i):
        for n in range(min(self.maxlen, len(s) - i), 0, -1):
            hit = self.table.get(s[i:i + n])
            if hit:
                return n, hit
        base = unicodedata.normalize("NFD", s[i])[0]
        if base != s[i]:
            hit = self.table.get(base)
            if hit and hit[1] == "letter":
                return 1, hit
        return 0, None

    def __call__(self, text):
        s = unicodedata.normalize("NFC", text).lower()
        out, units, i = [], [], 0
        while i < len(s):
            n, hit = self._match(s, i)
            if hit and hit[0] == "deva" and hit[1] != "sign":
                cls, latin = hit[1], hit[2]
                last = units[-1] if units else None
                if cls == "consonant":
                    units.append([latin, "a", True, False])
                elif cls in ("matra", "virama") and last and last[2] and last[1] == "a" and not last[3]:
                    last[1], last[2] = latin, False
                elif cls == "anusvara":
                    if last:
                        last[3] = True
                    else:
                        units.append(["", "", False, True])
                elif cls in ("vowel", "matra"):
                    units.append(["", latin, False, False])
                i += n
                continue
            if units:
                out.append(_deva_word(units))
                units = []
            if hit:
                out.append(hit[2])
                i += n
            else:
                out.append(s[i])
                i += 1
        if units:
            out.append(_deva_word(units))
        return "".join(out)


def _deva_word(units):
    """units: [consonant, vowel, inherent, nasal]. Applies Hindi schwa deletion."""
    n = len(units)
    if n > 1 and units[-1][2] and not units[-1][3]:
        units[-1][1] = ""
    for i in range(n - 2, 0, -1):
        u, prev, nxt = units[i], units[i - 1], units[i + 1]
        if u[2] and u[1] == "a" and not u[3] and u[0] and prev[1] and nxt[0] and nxt[1]:
            u[1] = ""
    parts, i = [], 0
    while i < n:
        c, v, _inh, nasal = units[i]
        parts.append(c + v)
        if nasal:
            nxt = units[i + 1] if i + 1 < n else None
            if nxt and i + 2 == n and v == "a" and nxt[0] == "v" and not nxt[1]:
                parts.append("on")  # -गांव / -गाँव is written "-gaon" (Gurgaon, Goregaon)
                i += 1
            else:
                parts.append("m" if nxt and nxt[0][:1] in LABIALS else "n")
        i += 1
    return "".join(parts)


def load_transliterator():
    path = Path(os.environ.get(TABLE_ENV) or DEFAULT_TABLE)
    if not path.is_file():
        print(f"warning: no transliteration table at {path}; v2 items get no Latin form", file=sys.stderr)
        return None
    return Transliterator(path)


# --------------------------------------------------------------------------
# Normalisation used for de-duplication (a light version of the app's)
# --------------------------------------------------------------------------
FOLD = str.maketrans({"ß": "ss", "æ": "ae", "œ": "oe", "ø": "o", "ł": "l", "đ": "d", "ð": "d", "þ": "th", "ı": "i"})


def norm_key(s, tr):
    s = s.lower()
    if tr and tr.handles(s):
        s = tr(s)
    s = unicodedata.normalize("NFKD", s).translate(FOLD)
    s = "".join(c for c in s if not unicodedata.category(c).startswith("M"))
    return " ".join("".join(c if c.isalnum() else " " for c in s).split())


def latin_form(name, tr):
    if not tr or not tr.handles(name):
        return None
    lat = " ".join(tr(name).split())
    if not lat or any(_script_of(c) for c in lat):
        return None
    lat = " ".join(w[:1].upper() + w[1:] for w in lat.split(" "))
    return lat if lat != name else None


# --------------------------------------------------------------------------
# Classification
# --------------------------------------------------------------------------
# kind, rank (higher = more important when names tie)
def classify(p):
    pl = p.get("place")
    if pl in ("city", "town"):
        return "city", 100
    if pl in ("suburb", "quarter", "neighbourhood", "village", "hamlet", "locality"):
        return "area", 70
    if p.get("railway") == "station" or p.get("station") in ("subway", "light_rail") or p.get("public_transport") == "station":
        return "metro" if (p.get("station") in ("subway", "light_rail") or "metro" in (p.get("network", "") + p.get("operator", "")).lower()) else "station", 85
    if p.get("aeroway") in ("aerodrome", "terminal"):
        return "airport", 95
    if p.get("amenity") in ("hospital", "clinic") or p.get("healthcare") in ("hospital", "clinic"):
        return "hospital", 60
    if p.get("amenity") in ("university", "college", "school"):
        return "education", 50
    if p.get("shop") == "mall" or p.get("building") == "retail" and p.get("name"):
        return "mall", 65
    if p.get("tourism") in ("attraction", "museum", "viewpoint", "zoo", "theme_park") or p.get("historic"):
        return "landmark", 75
    if p.get("tourism") in ("hotel", "guest_house"):
        return "hotel", 40
    if p.get("amenity") in ("restaurant", "cafe", "fast_food"):
        return "food", 30
    if p.get("amenity") in ("fuel", "charging_station"):
        return "fuel", 45
    if p.get("amenity") in ("place_of_worship",):
        return "worship", 45
    if p.get("leisure") in ("park", "garden", "stadium"):
        return "park", 55
    if p.get("place") == "square":
        return "landmark", 60
    if (p.get("railway") in ("tram_stop", "halt") or p.get("highway") == "bus_stop"
            or p.get("amenity") == "ferry_terminal" or p.get("public_transport") in ("platform", "stop_position")):
        return "stop", 35
    if (p.get("office") or p.get("building") in ("office", "commercial")
            or p.get("landuse") in ("commercial", "retail", "industrial")):
        # A company HQ, a business/office park or a named commercial/industrial estate.
        return "office", 35
    if p.get("amenity"):
        return "amenity", 25
    if p.get("shop") or p.get("craft"):
        return "shop", 25
    if p.get("healthcare"):  # pharmacy, doctor, dentist… (hospital/clinic handled above)
        return "amenity", 25
    if p.get("man_made"):  # a named tower, bridge, lighthouse, pier, water tower…
        return "landmark", 50
    if p.get("building"):  # any other named building (name required by build(), so no unnamed noise)
        return "building", 15
    if p.get("highway") in ("motorway", "trunk", "primary", "secondary", "tertiary", "residential", "unclassified", "living_street"):
        return "road", {"motorway": 60, "trunk": 58, "primary": 55, "secondary": 50, "tertiary": 45}.get(p.get("highway"), 30)
    return None, 0


def representative(geom):
    t, c = geom["type"], geom["coordinates"]
    if t == "Point":
        return c
    if t == "LineString":
        return c[len(c) // 2]
    if t == "Polygon":
        ring = c[0]
    elif t == "MultiPolygon":
        ring = c[0][0]
    elif t == "MultiLineString":
        ln = c[0]
        return ln[len(ln) // 2]
    else:
        return None
    xs = [p[0] for p in ring]
    ys = [p[1] for p in ring]
    return [(min(xs) + max(xs)) / 2, (min(ys) + max(ys)) / 2]


def read_features(src):
    with open(src, encoding="utf-8") as f:
        for line in f:
            line = line.strip().lstrip("\x1e")
            if line:
                yield json.loads(line)


def local_languages(src):
    """name:xx languages common enough in this region to index for every place."""
    counts, total = {}, 0
    for feat in read_features(src):
        p = feat.get("properties") or {}
        if not (p.get("name") or p.get("name:en")) or not classify(p)[0]:
            continue
        total += 1
        for k in p:
            if k.startswith("name:") and k.count(":") == 1:
                counts[k[5:]] = counts.get(k[5:], 0) + 1
    return sorted(lang for lang, n in counts.items() if lang != "en" and total and n / total >= LOCAL_LANG_SHARE)


def name_variants(p, primary, rank, local_langs):
    """Other names a person might type for this place, best first."""
    out = []

    def add(v):
        if v:
            for part in v.split(";"):
                part = part.strip()
                if part and part != primary and len(part) <= MAX_NAME:
                    out.append(part)

    add(p.get("name"))
    for lang in local_langs:
        add(p.get(f"name:{lang}"))
    for k in VARIANT_KEYS[1:]:
        add(p.get(k))
    if rank >= IMPORTANT_RANK:
        foreign = sorted(k for k in p if k.startswith("name:") and k.count(":") == 1
                         and k[5:] not in local_langs and k != "name:en")
        for k in foreign[:MAX_FOREIGN_NAMES]:
            add(p[k])
    return out


def place_tags(p):
    """This place's category tags (CATEGORY_TAGS), e.g. ["amenity=atm"] or ["atm=yes"]."""
    out = []
    for tag in CATEGORY_TAGS:
        k, v = tag.split("=", 1)
        value = p.get(k)
        if not isinstance(value, str) or (k == "healthcare" and p.get("amenity")):
            continue  # healthcare=* mostly repeats amenity=* (pharmacy, hospital)
        if v in (part.strip() for part in value.split(";")):
            out.append(tag)
    return out


def unnamed_label(p, tags):
    """A name for an unnamed place that category search should still find, else None."""
    if p.get("access") in ("private", "no"):
        return None
    for tag in tags:
        label = UNNAMED.get(tag)
        if label:
            brand = (p.get("brand") or p.get("operator") or "").strip()
            if tag == "amenity=atm" and brand and len(brand) <= 40:
                return f"{brand} ATM"
            return label
    return None


# --------------------------------------------------------------------------
# Addresses and place details (index v3)
# --------------------------------------------------------------------------
def _clean(v):
    return " ".join(v.split()) if isinstance(v, str) else ""


def _tag(p, *keys):
    for k in keys:
        v = _clean(p.get(k))
        if v:
            return v
    return ""


def _dedup_join(parts, sep=", "):
    seen, out = set(), []
    for part in parts:
        part = _clean(part)
        if part and part.lower() not in seen:
            seen.add(part.lower())
            out.append(part)
    return sep.join(out)


def address_line(p):
    """"34, Sector 29": housenumber and street (or place), whichever the feature has."""
    return _dedup_join([_tag(p, "addr:housenumber"), _tag(p, "addr:street"), _tag(p, "addr:place")])


def address_locality(p):
    """"Sector 29, Gurgaon 122001": suburb, city and postcode."""
    city = _tag(p, "addr:city", "addr:town", "addr:village")
    post = _tag(p, "addr:postcode")
    tail = f"{city} {post}".strip() if city else post
    return _dedup_join([_tag(p, "addr:suburb"), tail])


def address_name(p):
    """The searchable name of an address entry, or None when it is not worth one."""
    number = _tag(p, "addr:housenumber")
    if not number:
        return None
    street, place, suburb = _tag(p, "addr:street"), _tag(p, "addr:place"), _tag(p, "addr:suburb")
    if not (street or place or suburb):
        return None  # a bare number says nothing about where
    city = _tag(p, "addr:city", "addr:town", "addr:village")
    parts = [number, street, place, suburb, city]
    if not city and not suburb:
        parts.append(_tag(p, "addr:postcode"))
    name = _dedup_join(parts)
    return name if len(name) <= MAX_NAME else None


def _first_of_list(v, limit):
    first = _clean(v.split(";")[0]) if isinstance(v, str) else ""
    return first if first and len(first) <= limit else ""


def place_details(p, loc):
    """The optional details object of a place's main row (see the module docs), or None.
    [loc] interns locality strings: a dict {string: index}."""
    d = {}
    phone = _first_of_list(p.get("phone") or p.get("contact:phone"), MAX_PHONE)
    if phone:
        d["p"] = phone
    hours = _tag(p, "opening_hours")
    if hours and len(hours) <= MAX_HOURS:
        d["h"] = hours
    web = _first_of_list(p.get("website") or p.get("contact:website"), MAX_WEBSITE + 8)
    for prefix in ("https://", "HTTPS://"):
        if web.startswith(prefix):
            web = web[len(prefix):]
    web = web.rstrip("/")
    if web and len(web) <= MAX_WEBSITE:
        d["w"] = web
    cuisine = ";".join([c.strip() for c in _tag(p, "cuisine").split(";") if c.strip()][:MAX_CUISINES])
    if cuisine and len(cuisine) <= MAX_CUISINE:
        d["c"] = cuisine
    wc = {"yes": "y", "limited": "l", "no": "n"}.get(_tag(p, "wheelchair"))
    if wc:
        d["wc"] = wc
    line = address_line(p)
    if line and len(line) <= MAX_NAME:
        d["a"] = line
        locality = address_locality(p)
        if locality:
            d["l"] = loc.setdefault(locality, len(loc))
    return d or None


def build(src, region, tr):
    langs = local_languages(src)
    if langs:
        print(f"local name languages: {', '.join(langs)}", file=sys.stderr)
    # (row, tags); tags only on a place's main entry, None on its name variants
    items, seen, variants_added, unnamed_added, addresses_added = [], set(), 0, 0, 0
    loc = {}  # locality string -> index in the "loc" list
    for feat in read_features(src):
        p = feat.get("properties") or {}
        addr = address_name(p)
        if addr:
            apt = representative(feat["geometry"])
            if apt:
                alon, alat = round(apt[0], 5), round(apt[1], 5)
                akey = (norm_key(addr, tr), "address", round(alon, FINE_DIGITS), round(alat, FINE_DIGITS))
                if akey not in seen:
                    seen.add(akey)
                    items.append((row(addr, "address", alon, alat, ADDRESS_RANK, tr), None))
                    addresses_added += 1
        name = p.get("name:en") or p.get("name")
        if name and len(name) > MAX_NAME:
            continue
        kind, rank = classify(p)
        if not kind:
            continue
        tags = place_tags(p)
        unnamed = not name
        if unnamed:
            name = unnamed_label(p, tags)
            if not name:
                continue
            rank = min(rank, UNNAMED_RANK)
        pt = representative(feat["geometry"])
        if not pt:
            continue
        lon, lat = round(pt[0], 5), round(pt[1], 5)
        if unnamed:
            # Many unnamed toilets share a label: one entry per point, not per ~1 km cell.
            key = (norm_key(name, tr), kind, lon, lat)
            if key in seen:
                continue
            seen.add(key)
            items.append((row(name, kind, lon, lat, rank, tr, place_details(p, loc)), tags))
            unnamed_added += 1
            continue
        # One entry per name+kind per ~1 km cell for roads, areas, stations, stops and
        # landmarks (a road is split into many ways, a station has platforms and stop
        # positions), per ~100 m cell for shops, food and amenities: two branches of a
        # chain a few streets apart are two places to go (category search lists both),
        # while a shop mapped as a node and as its building stays one.
        prec = COARSE_DIGITS if kind in COARSE_KINDS else FINE_DIGITS
        cell = (kind, round(lon, prec), round(lat, prec))
        key = (norm_key(name, tr),) + cell
        if key in seen:
            continue
        seen.add(key)
        items.append((row(name, kind, lon, lat, rank, tr, place_details(p, loc)), tags))
        place_keys = {key[0]}
        for v in name_variants(p, name, rank, langs):
            vk = norm_key(v, tr)
            if not vk or vk in place_keys:
                continue
            place_keys.add(vk)
            if (vk,) + cell in seen:
                continue
            seen.add((vk,) + cell)
            items.append((row(v, kind, lon, lat, rank, tr), None))
            variants_added += 1
    items.sort(key=lambda x: -x[0][4])  # stable: a place's main name stays ahead of its variants
    tag_index = {}
    for i, (_, tags) in enumerate(items):
        for tag in tags or ():
            tag_index.setdefault(tag, []).append(i)
    print(f"{len(items)} entries ({variants_added} name variants, {unnamed_added} unnamed by category, "
          f"{addresses_added} addresses, {len(tag_index)} tags, {len(loc)} localities)", file=sys.stderr)
    # "tags" and "loc" before "items": a streaming reader knows them when it reaches an entry.
    return {"v": INDEX_VERSION, "region": region, "attribution": ATTRIBUTION,
            "tags": dict(sorted(tag_index.items())), "loc": list(loc), "items": [r for r, _ in items]}


def row(name, kind, lon, lat, rank, tr, details=None):
    r = [name, kind, lon, lat, rank]
    latin = latin_form(name, tr)
    if latin:
        r.append(latin)
    if details:
        r.append(details)
    return r


def self_test(cases_path):
    tr = load_transliterator()
    if tr is None:
        return 1
    failed = total = 0
    with open(cases_path, encoding="utf-8") as f:
        for line in f:
            line = line.rstrip("\n")
            if not line or line.startswith("#"):
                continue
            src, want = line.split("\t")[:2]
            total += 1
            got = " ".join(tr(src).split())
            if got != want:
                failed += 1
                print(f"FAIL {src!r}: got {got!r}, want {want!r}", file=sys.stderr)
    print(f"transliteration self-test: {total - failed}/{total} passed", file=sys.stderr)
    return 1 if failed or not total else 0


def main(argv):
    if len(argv) >= 2 and argv[1] == "--self-test":
        return self_test(argv[2] if len(argv) > 2 else
                         str(DEFAULT_TABLE.parents[5] / "test" / "resources" / "translit-cases.tsv"))
    if len(argv) < 3:
        print(__doc__, file=sys.stderr)
        return 2
    src, dst = argv[1], argv[2]
    region = argv[3] if len(argv) > 3 else ""
    index = build(src, region, load_transliterator())
    with open(dst, "w", encoding="utf-8") as f:
        json.dump(index, f, ensure_ascii=False, separators=(",", ":"))
    print(f"{len(index['items'])} entries → {dst}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
