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
        29": housenumber + street or place), "l" the index of its locality
        ("Sector 29, Gurgaon 122001") in the top-level "loc" list, which holds
        each distinct locality once, "d" a short offline description (OSM's
        `description` tag, or a Wikipedia/Wikimedia summary from --descriptions,
        capped at MAX_DESCRIPTION), "wd" the Wikidata id ("Q42") and "wk" the
        `wikipedia` tag ("en:Taj Mahal"), so the place card can show a summary
        and a Wikipedia credit fully offline. A row is [name, kind, lon, lat, rank],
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
    a builder that knows about tags; older files have none. Every chip tag is
    listed, with [] where the region has no such place, so the app can tell a
    chip added after the file was built (absent) from one with no places here. The app reads the
    section only when it comes before "items" (one streaming pass).
  * De-duplication: one entry per name and kind per ~1 km cell for roads,
    areas, cities, stations, stops, airports, landmarks, parks and residential
    areas (a road is split into many ways; a station has platforms and stop
    positions that share its name), per ~100 m cell for shops, food, amenities
    and the other kinds (two branches of a chain a few streets apart are two
    places).
  * Named residential areas, apartment complexes and gated communities
    (housing societies such as "Galaxy Vega": landuse=residential,
    residential=*, building=apartments or building=residential, or any named
    building whose name says it is housing, HOUSING_NAME) are entries of
    kind "residential" (RESIDENTIAL_RANK), one per name within
    RESIDENTIAL_SAME_M (a society drawn as several polygons). One named like a neighbourhood,
    village or town within AREA_RADIUS_M ("Sector 50" mapped both as a place
    and as a residential area) is dropped: the area's entry already finds it.
  * Named junctions and roundabouts (junction=*, or a highway node such as a
    mini roundabout or traffic signals: "Ek Murti Chowk") are landmarks;
    markets (amenity=marketplace, landuse=retail) are malls ranked below one
    (MARKET_RANK); gyms and sports centres are amenities; campus grounds
    (landuse=education) are education. Named service roads, pedestrian
    streets and links are roads (ROAD_RANK).
  * Postcodes: a numeric postcode (POSTCODE: India's PIN "201318") that at
    least POSTCODE_MIN_PLACES features carry gets an "area" entry named after
    it at the median of their points, so typing a PIN finds the area.
  * Sectors: a numbered sector of a planned town that addresses name
    (addr:street=Sector 63), or places' names and address lines (OSM's and
    every Overture listing's: "Apollo Pharmacy Noida Sector 75", "Shop 15,
    Sector 104"), and OSM has no place for gets an "area" entry at the median
    of their points (add_sector_areas), so "sector 63 noida" finds it rather
    than one address in it. A residential area named like a sector ("Sector
    12", landuse=residential) is listed as an area of at least SECTOR_RANK
    (residential_sectors_as_areas): it is the sector.
  * Unnamed toilets, ATMs and pharmacies get an entry too, named after what
    they are ("Toilets", "ING ATM"), so category search finds them; their rank
    is low, so named places come first in text search.
  * Well-known places rank higher (well_known_rank): a temple, mosque,
    landmark, park, mall, hospital, campus or hotel with its own Wikidata item
    and Wikipedia article gets WELL_KNOWN_RANK (88), above a metro station
    (85) of the same name, so "Akshardham" finds the temple first while
    "Akshardham metro" still finds the station; one link, a heritage listing
    or tourism=attraction raise it by steps up to WELL_KNOWN_PARTIAL (84). A
    link that is the brand's or operator's, or that places far apart share (a
    chain's), does not count.
  * Overture Maps places (--overture FILE, written by overture_places.py): a
    second source for businesses OSM does not have. Each candidate is
    compared with the OSM places around it. The same normalised name (main
    name, a variant or the brand), or the same brand (Overture's brand name or
    Wikidata id against OSM's brand / brand:wikidata; ATMs only with ATMs),
    within SMALL_RADIUS_M (shops, food, amenities) or BIG_RADIUS_M (malls,
    hospitals, campuses, offices, parks…), or a name that only one OSM place
    in the region carries within SPECIFIC_RADIUS_M, is the same place: OSM's
    row stays and only gets the phone, website or address it lacks. So is a
    near-identical name within LOOSE_RADIUS_M (loose_keys: plural or singular,
    spacing, punctuation, "Pvt Ltd", coworking words, a town at the end), and
    that other spelling is kept as a name variant. Overture places collapse
    among themselves by the same rules (the more confident one stays and takes
    the other's missing details), and the same name with the same address
    line is one place within SAME_ADDRESS_M. A mall, hospital, landmark or
    airport listing whose point is far from every OSM feature with its PIN is
    the place up to SITE_MAX_M away that a listing with the same locality line
    and name, or phone and first word, is (site_keys). A matching Overture coworking
    space puts an OSM office under the Coworking chip (LENT_TAGS). The rest become ordinary rows (same layout and details keys,
    plus "s":"o" in the details: the row comes from Overture), ranked one
    below OSM's rank for their kind, with category-chip tags from Overture's
    categories (ATM, fuel, café, restaurant, hospital, pharmacy…). The
    attribution then also names Overture, its release and the datasets of the
    rows used, and the release is written as "overture" (before "items";
    readers skip keys they do not know). At most --overture-max rows
    (OVERTURE_MAX_ROWS; 0: no limit) are added, best first: confidence (a
    source's blanket value counts as BLANKET_SCORE), plus CHAIN_BONUS for a
    chain; every row costs phone memory while the pack is loaded.

Usage:
  build_search_index.py IN.geojsonseq OUT.json [REGION] [--overture PLACES.jsonl [--overture-max N]] [--descriptions FILE]
  build_search_index.py --self-test CASES.tsv     # check the transliterator

Data is (c) OpenStreetMap contributors, ODbL; with --overture also Overture
Maps Foundation places (CDLA-Permissive-2.0, and its datasets' licences: see
NOTICE). The output is a derivative database and is served, not committed
(see docs/data-sources.md).
"""
import json
import math
import os
import re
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
# A short offline place description for the card: OSM's own `description` tag, or a Wikipedia/Wikimedia
# summary keyed by the place's Wikidata id (--descriptions). Capped so the pack grows only a little.
MAX_DESCRIPTION = 240
MAX_WIKIPEDIA = 120
WIKIDATA = re.compile(r"Q[1-9]\d*")
# TODO(POI descriptions data source): OSM's own `description` tag is carried straight through. For a
# richer summary, pass --descriptions FILE — a JSON object {"Q42": "text", ...} or JSONL of
# {"wikidata": "Q42", "text": "..."} extracted offline from a Wikidata/Wikimedia dump
# (docs/data-sources.md). Wiring that extract into the region packs workflow is still to do; until
# then only the OSM description tag fills "d". Everything else (the card, the reader, the size cap) is
# in place, so descriptions appear as soon as a file is passed.
DESCRIPTIONS_SOURCE = "Wikidata/Wikimedia short descriptions keyed by wikidata id (offline extract)"
ATTRIBUTION = "© OpenStreetMap contributors (ODbL)"
MAX_NAME = 80
# Places at or above this rank also get their other-language names (name:xx).
IMPORTANT_RANK = 70
MAX_FOREIGN_NAMES = 16
# Well-known places (well_known_rank): a sight, temple, mosque, park, campus, hospital, mall or
# hotel with its own Wikipedia article and Wikidata item ranks WELL_KNOWN_RANK, above stations
# and metro stations (85), so "Akshardham" or "Jama Masjid" lists the temple or the mosque before
# the metro station named after it ("akshardham metro" still finds the station first: search-core
# matches the kind word). One of the two, a heritage listing or tourism=attraction add
# WELL_KNOWN_STEP each, up to WELL_KNOWN_PARTIAL (below stations). Stations, stops, roads, areas
# and chains (shops, food, banks) keep their rank. A link that places far apart share (a bank's
# Wikidata item on its branches, an area's on a shop) says nothing about one place and is not
# counted (survey).
WELL_KNOWN_RANK = 88
WELL_KNOWN_PARTIAL = 84
WELL_KNOWN_STEP = 10
WELL_KNOWN_KINDS = ("landmark", "worship", "park", "mall", "hospital", "education", "hotel")
LINK_KEYS = ("wikidata", "wikipedia")
SHARED_LINK_M = 2000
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
    "amenity=coworking_space",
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
    "office=coworking",
    "shop=coffee",
    "shop=supermarket",
)
# Unnamed places that are still worth finding by category, and what to call them.
UNNAMED = {"amenity=toilets": "Toilets", "amenity=atm": "ATM", "amenity=pharmacy": "Pharmacy"}
UNNAMED_RANK = 20
# Named residential areas, apartment complexes and gated communities (housing societies).
RESIDENTIAL_RANK = 40
# A named building whose name says it is housing is a residential entry too. Plural "Homes", not
# "Home": "Sharma Home" is one family's house and "Nursing Home" a clinic.
HOUSING_NAME = re.compile(r"\b(homes|apartments?|appartments?|residency|residences|heights|enclave|society|awas)\b",
                          re.IGNORECASE)
# Residential entries of the same name this close are one place (a society drawn as several polygons).
RESIDENTIAL_SAME_M = 1000
# Postcodes people type ("201301"): numeric ones (India's PIN, and 5-digit codes elsewhere; not
# "1012 AB", which names a street, not an area) that this many features carry get an area row.
POSTCODE = re.compile(r"\d{5,6}")
POSTCODE_MIN_PLACES = 3
POSTCODE_RANK = 50
# Sectors people type ("sector 63 noida"): planned towns (Noida, Gurgaon, Faridabad) are cut into
# numbered sectors that addresses name (addr:street=Sector 63) while OSM often has no place for them.
# A sector that SECTOR_MIN_PLACES features name, each within SECTOR_LINK_M of another (Noida's and
# Gurgaon's Sector 63 are two), gets an "area" row at the median of their points, unless an area or
# residential place of that name lies within SECTOR_COVERED_M.
SECTOR = re.compile(r"sector[\s-]*(\d{1,3})\s*([a-z]?)", re.IGNORECASE)
SECTOR_KEYS = ("addr:street", "addr:place", "addr:suburb", "addr:neighbourhood", "addr:quarter", "addr:district",
               "addr:city")
SECTOR_MIN_PLACES = 3
SECTOR_LINK_M = 1000
SECTOR_COVERED_M = 2500
SECTOR_RANK = 60
# A sector named in a place's name or address line ("Apollo Pharmacy Noida Sector 75", Overture's
# "Shop 15, Jarawa Market, Sector 104", "myHQ Coworking Sec63") is where that place is, as much as
# addr:street=Sector 75 says: those points count for add_sector_areas too. A letter belongs to the
# number only when written with it ("Sector 63A", not the "B" of "Sector 62 B Block").
SECTOR_MENTION = re.compile(r"\bsec(?:tor)?\.?[\s-]*(\d{1,3})([a-z])?(?![a-z0-9])", re.IGNORECASE)
# A listing put far from where it is (a business geocoded to the middle of town, "Sector 62" in
# Sector 18) is outvoted: a point counts for its sector only when at least half the points within
# SECTOR_AGREE_M that name a sector name that one.
SECTOR_AGREE_M = 500
# Markets and shopping complexes (amenity=marketplace, landuse=retail) are malls ranked below one.
MARKET_RANK = 55
# Named roads by highway=*, with their rank. Service roads and pedestrian streets carry the names of
# campus, cantonment and old-city streets ("Rajya Sabha Marg", "Meena Bazaar"); a link is a flyover
# or a ramp people name ("AIIMS Flyover"). Motorway ramps ("Exit 15") are left out.
ROAD_RANK = {"motorway": 60, "trunk": 58, "primary": 55, "secondary": 50, "tertiary": 45,
             "trunk_link": 45, "primary_link": 45, "secondary_link": 40, "tertiary_link": 35,
             "residential": 30, "unclassified": 30, "living_street": 30, "service": 30, "pedestrian": 30}
# Named nodes of these highway=* values (and junction=*) are junctions people name: "… Chowk".
JUNCTION_HIGHWAYS = ("mini_roundabout", "traffic_signals", "crossing", "turning_circle", "motorway_junction")
JUNCTION_RANK = 50
# leisure=* values that are parks, and those that are places to go like any amenity (a gym).
PARK_LEISURE = ("park", "garden", "stadium", "nature_reserve", "golf_course", "water_park", "recreation_ground")
AMENITY_LEISURE = ("fitness_centre", "sports_centre", "sports_hall", "swimming_pool", "dance", "amusement_arcade",
                   "indoor_play", "bowling_alley", "escape_game", "trampoline_park", "ice_rink")
# Keys of features that are lines even when closed (a ring road, a roundabout): kept as lines.
LINEAR_KEYS = ("highway", "railway", "waterway", "barrier", "aerialway", "power", "route")
# De-duplication cells (decimal digits of lon/lat). ~1 km for kinds where
# same-name entries close together are one thing (a road's ways, a station's
# platforms and stop positions, a park's polygons); ~100 m for the rest (shops,
# food, amenities: branches of a chain a few streets apart are separate places).
COARSE_KINDS = ("road", "area", "city", "station", "metro", "stop", "airport", "landmark", "park", "residential")
COARSE_DIGITS = 2
FINE_DIGITS = 3
# Overture places (--overture): within these distances a candidate with the same
# name or brand as an OSM place is that place. Big sites (a mall, a campus, an
# office tower, a park) get the larger radius: their mapped point and Overture's
# can lie far apart. A name that only one OSM place in the region carries (and
# at most OVERTURE_SPECIFIC_MAX Overture places) matches further out: measured
# on Delhi NCR, about a tenth of the Overture places that OSM also has lie
# 250 m to 1 km from OSM's point (infra/README.md, "Overture places").
SMALL_RADIUS_M = 100
BIG_RADIUS_M = 250
SPECIFIC_RADIUS_M = 1000
SPECIFIC_MIN_LEN = 6
# Names that differ only in a plural, punctuation, spacing, a company suffix ("Pvt. Ltd."), a
# coworking word ("… Coworking Space") or a town at the end ("…, Noida") are one place at the same
# spot (loose_keys): "Smartworks Corporate Park" 50 m from "Smartwork Corporate Park", "Apollo
# Hospitals" 40 m from "Apollo Hospitals, Noida". The same name with the same address line
# is one place up to SAME_ADDRESS_M apart (one listing put in two places by two sources).
LOOSE_RADIUS_M = 100
LOOSE_MIN_LEN = 4
LEGAL_WORDS = frozenset(("pvt", "private", "ltd", "limited", "llp", "inc", "plc", "opc", "the"))
DESCRIPTOR_WORDS = frozenset(("co", "coworking", "cowork", "working", "workspace", "space", "office", "shared",
                              "managed", "solution", "service"))
SAME_ADDRESS_M = 3000
ADDRESS_MIN_LEN = 10
LOCALITY_MAX_WORDS = 3
LOOSE_VARIANTS = 1
LOOSE_EXAMPLES = 5
# A candidate named like an OSM neighbourhood or town this close is that area.
AREA_KINDS = ("area", "city")
AREA_RADIUS_M = 3000
# OSM places that never take details from a matching Overture place.
NO_DETAILS_KINDS = AREA_KINDS + ("road", "station", "metro", "stop", "airport")
# Chip tags a matching Overture place gives the place kept when it lacks them: OSM maps many
# coworking spaces as a plain office (office=company), Overture files them as coworking.
LENT_TAGS = ("amenity=coworking_space",)
OVERTURE_SPECIFIC_MAX = 2
# One listing put far from its place (Overture's "Pacific Mall, Ghaziabad" 13 km from the mall, in
# another part of the city). Its point is doubtful when its postcode ("Ghaziabad 201010") is one
# that POSTCODE_MIN_PLACES OSM features carry and none of them lies within POSTCODE_FAR_M of it (on
# Delhi NCR 95 % of Overture places are within 2 km of one). A candidate of a SITE_KINDS kind with
# a doubtful point is the place up to SITE_MAX_M away that another candidate of that kind, with a
# point that is not doubtful, the same locality line and the same name (loose_keys) or the same
# phone number and first word of the name ("Metro Hospital, Noida MRI & Diagnostic Centre" and
# "Metro Multispeciality Hospital", +91 84476 66333) is. A mall or a hospital is one site per name
# and postcode; a chain's shops, cafes and offices are not, nor are schools, which share names.
POSTCODE_FAR_M = 2500
SITE_KINDS = ("mall", "hospital", "landmark", "airport")
SITE_MAX_M = 15000
TITLE_WORDS = frozenset(("dr", "doctor", "the", "shri", "sri", "smt"))
# At most this many Overture places are added to one index (--overture-max; 0: no limit), the
# most confident first: every row stays in the phone's memory while the pack is loaded.
OVERTURE_MAX_ROWS = 30000
CHAIN_MIN_BRANCHES = 3
CHAIN_BONUS = 0.05
# The row limit cuts a score's places evenly across the region: ~1 km cells (spread_order).
SPREAD_CELL_DEG = 0.01
# A source's blanket confidence (blanket_confidences) counts as the middle of the kept range.
BLANKET_SCORE = 0.9
BLANKET_SHARE = 0.25
BLANKET_MIN_PLACES = 100
BLANKET_SPIKE = 5
SHARED_HOSTS = frozenset((
    "facebook.com", "m.facebook.com", "fb.com", "instagram.com", "wa.me", "linktr.ee", "youtube.com",
    "twitter.com", "x.com", "linkedin.com", "google.com", "sites.google.com", "g.page", "business.site",
    "justdial.com", "indiamart.com", "sulekha.com", "practo.com", "zomato.com", "swiggy.com", "booking.com",
    "tripadvisor.com", "wix.com", "wixsite.com", "blogspot.com", "wordpress.com"))
BIG_KINDS = ("mall", "landmark", "hospital", "park", "education", "worship", "hotel", "office", "building",
             "residential", "airport", "station", "metro", "city", "area")
GRID_DEG = 0.01
# The rank classify() gives each kind an Overture place can have; an Overture row ranks one below.
RANK_OF_KIND = {"mall": 65, "landmark": 75, "hospital": 60, "park": 55, "education": 50, "fuel": 45,
                "worship": 45, "hotel": 40, "office": 35, "food": 30, "amenity": 25, "shop": 25, "building": 15}
# How Overture's place datasets are credited (docs.overturemaps.org/attribution).
OVERTURE_CREDIT = {
    "meta": "Meta", "Microsoft": "Microsoft", "Foursquare": "Foursquare", "AllThePlaces": "AllThePlaces",
    "DAC": "DAC", "PinMeTo": "PinMeTo", "Uberall": "Uberall", "OpenTravel": "OpenTravel Alliance",
    "Krick": "Krick", "RenderSEO": "RenderSEO", "BrightQuery": "BrightQuery", "Birdeye": "Birdeye",
}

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


# Scripts whose combining marks are accents to drop (é → e), as in the app's TextNormalizer.foldsMarks:
# Latin, Greek, Cyrillic, Devanagari (transliterated first), Arabic and Hebrew (vowel points are optional).
# The marks of every other script (Japanese ハ/バ/パ, Thai, Bengali, Tamil…) tell words apart and stay.
FOLD_MARK_SCRIPTS = ("LATIN ", "GREEK ", "CYRILLIC ", "DEVANAGARI ", "ARABIC ", "HEBREW ")
KANA_VOICING = ("\u3099", "\u309a")


def _keeps_marks(base):
    """Whether combining marks on the character base are kept: only on a letter of another script."""
    if base < "\u0370" or not base.isalpha():
        return False
    return not unicodedata.name(base, "").startswith(FOLD_MARK_SCRIPTS)


def drop_accents(s):
    """NFKD, then drops the combining marks of accented scripts and keeps the others; a kana and its
    voicing mark (ハ + ゚) are composed back into one letter (パ)."""
    out, base = [], " "
    for c in unicodedata.normalize("NFKD", s):
        if not unicodedata.category(c).startswith("M"):
            base = c
            out.append(c)
        elif _keeps_marks(base) and not "\ufe00" <= c <= "\ufe0f":
            if c in KANA_VOICING and out and "\u3041" <= out[-1] <= "\u30ff":
                composed = unicodedata.normalize("NFC", out[-1] + c)
                if len(composed) == 1:
                    out[-1] = composed
                    continue
            out.append(c)
    return "".join(out)


def norm_key(s, tr):
    s = s.lower()
    if tr and tr.handles(s):
        s = tr(s)
    s = drop_accents(s).translate(FOLD)
    return " ".join("".join(c if c.isalnum() or _is_mark(c) else " " for c in s).split())


def _is_mark(c):
    return unicodedata.category(c).startswith("M")


# A loose key with a sector number in it ("myhqsector63"): specific to one sector.
SECTOR_KEY = re.compile(r"sector\d")
# Short forms written in one name and not in another: "myHQ Coworking Sec63" is "… Sector 63 Noida".
LOOSE_SHORT = {"sec": "sector", "sect": "sector", "ph": "phase"}


def loose_key(name, tr):
    """A key that names of one place written a little differently share: no apostrophes, plurals
    made singular, company suffixes (LEGAL_WORDS) and coworking words (DESCRIPTOR_WORDS) left out,
    no spaces. "Smartworks", "Smart Works Pvt. Ltd." and "Smartwork Coworking Space" → "smartwork".
    "" when too little is left to tell places apart."""
    words = _loose_words(norm_key(name.replace("'", "").replace("’", ""), tr))
    key = "".join(w for w in words if w not in LEGAL_WORDS and w not in DESCRIPTOR_WORDS)
    return key if len(key) >= LOOSE_MIN_LEN else ""


def _loose_words(key):
    # letters and digits apart ("sec63" → "sec", "63"), short forms written out ("sec" → "sector")
    words = [LOOSE_SHORT.get(w, w) for part in key.split() for w in re.findall(r"[^\W\d_]+|\d+", part)]
    return [w[:-1] if len(w) >= 4 and w.endswith("s") and not w.endswith("ss") else w for w in words]


def loose_keys(name, tr, localities=frozenset()):
    """{loose_key(name)}, plus the key without a town or neighbourhood at the end of the name
    (localities: the region's area and city names, normalised; survey()): "Apollo Hospitals, Noida"
    is also "apollohospital", but "New Delhi - Vikaspuri" is not "newdelhi". Empty keys are left out."""
    out = {loose_key(name, tr)}
    words = norm_key(name.replace("'", "").replace("’", ""), tr).split()
    for n in range(1, min(LOCALITY_MAX_WORDS, len(words) - 1) + 1):
        rest = " ".join(words[:-n])
        if " ".join(words[-n:]) in localities and rest not in localities:
            out.add(loose_key(rest, tr))
    return out - {""}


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
    sight = p.get("tourism") in ("attraction", "museum", "gallery", "viewpoint", "zoo", "theme_park") or p.get("historic")
    if p.get("amenity") == "place_of_worship":
        # A mosque or temple that is also a sight (Jama Masjid, Lotus Temple) is still a place of
        # worship (the "mosque" / "temple" categories find it), ranked like a sight.
        return "worship", 75 if sight else 45
    if sight:
        return "landmark", 75
    if p.get("tourism") in ("hotel", "guest_house", "hostel", "motel", "apartment"):
        return "hotel", 40
    if p.get("amenity") in ("restaurant", "cafe", "fast_food"):
        return "food", 30
    if p.get("amenity") in ("fuel", "charging_station"):
        return "fuel", 45
    if p.get("leisure") in PARK_LEISURE or p.get("landuse") == "recreation_ground":
        return "park", 55
    if p.get("place") == "square":
        return "landmark", 60
    if (p.get("railway") in ("tram_stop", "halt") or p.get("highway") == "bus_stop"
            or p.get("amenity") == "ferry_terminal" or p.get("public_transport") in ("platform", "stop_position")):
        return "stop", 35
    if p.get("amenity") == "marketplace" or p.get("landuse") == "retail":
        # A market or shopping complex ("Atta Market", "Sarojini Nagar Market"): where people go
        # shopping, like a mall, ranked below one.
        return "mall", MARKET_RANK
    if p.get("landuse") in ("education", "college"):
        # A campus mapped only as its grounds ("All India Institute of Medical Sciences").
        return "education", 50
    if (p.get("office") or p.get("building") in ("office", "commercial")
            or p.get("landuse") in ("commercial", "industrial")):
        # A company HQ, a business/office park or a named commercial/industrial estate.
        return "office", 35
    if p.get("amenity"):
        return "amenity", 25
    if p.get("leisure") in AMENITY_LEISURE:
        # gyms and sports centres ("Gold's Gym"), pools, play and game centres: the "gym" category finds them
        return "amenity", 25
    if p.get("shop") or p.get("craft"):
        return "shop", 25
    if p.get("healthcare"):  # pharmacy, doctor, dentist… (hospital/clinic handled above)
        return "amenity", 25
    if p.get("man_made"):  # a named tower, bridge, lighthouse, pier, water tower…
        return "landmark", 50
    if (p.get("landuse") == "residential" or p.get("residential")
            or p.get("building") in ("apartments", "residential")):
        # A housing society, apartment complex or gated community ("Galaxy Vega"): its exact
        # name finds it, but it does not outrank shops and food for a generic word.
        return "residential", RESIDENTIAL_RANK
    if p.get("building"):  # any other named building (name required by build(), so no unnamed noise)
        if HOUSING_NAME.search(p.get("name:en") or p.get("name") or ""):
            # A society mapped as one building=yes node or outline ("Aditya Celebrity Homes")
            return "residential", RESIDENTIAL_RANK
        return "building", 15
    if p.get("highway") in ROAD_RANK:
        return "road", ROAD_RANK[p["highway"]]
    if p.get("junction") or p.get("highway") in JUNCTION_HIGHWAYS:
        # A named junction, roundabout or crossing ("Ek Murti Chowk", "IFFCO Chowk"): where people meet
        # and turn, and say where things are. A named road through a roundabout is a road (above).
        return "landmark", JUNCTION_RANK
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


def area_outline(feat):
    """A closed way that osmium export also writes as a polygon (any closed way not tagged as a line
    or area=no): the polygon is the place, and its centre the point, so the outline is skipped (it
    would add a second entry at one of its corners: "Atta Market" twice)."""
    geom = feat.get("geometry") or {}
    if geom.get("type") != "LineString":
        return False
    c = geom.get("coordinates") or []
    if len(c) < 4 or c[0] != c[-1]:
        return False
    p = feat.get("properties") or {}
    return p.get("area") != "no" and not any(k in p for k in LINEAR_KEYS)


def read_features(src):
    with open(src, encoding="utf-8") as f:
        for line in f:
            line = line.strip().lstrip("\x1e")
            if line:
                yield json.loads(line)


def survey(src, tr=None):
    """(languages, shared links, localities) of the region, in one pass: the name:xx languages
    common enough to index for every place, the (key, value) Wikidata / Wikipedia links that named
    places more than SHARED_LINK_M apart carry (a chain's or an area's link, not one place's), and
    the normalised names of its towns and neighbourhoods (loose_keys)."""
    counts, total = {}, 0
    first, shared, localities = {}, set(), set()
    for feat in read_features(src):
        p = feat.get("properties") or {}
        kind = classify(p)[0] if (p.get("name") or p.get("name:en")) else None
        if not kind:
            continue
        total += 1
        if kind in AREA_KINDS:
            localities.update(norm_key(v, tr) for v in (_tag(p, "name"), _tag(p, "name:en")) if v)
        for k in p:
            if k.startswith("name:") and k.count(":") == 1:
                counts[k[5:]] = counts.get(k[5:], 0) + 1
        links = [(k, _tag(p, k)) for k in LINK_KEYS if _tag(p, k)]
        pt = representative(feat["geometry"]) if links and feat.get("geometry") else None
        for link in links if pt else ():
            seen = first.setdefault(link, pt)
            if seen is not pt and metres(seen[0], seen[1], pt[0], pt[1]) > SHARED_LINK_M:
                shared.add(link)
    langs = sorted(lang for lang, n in counts.items() if lang != "en" and total and n / total >= LOCAL_LANG_SHARE)
    return langs, shared, localities - {""}


def local_languages(src):
    """name:xx languages common enough in this region to index for every place."""
    return survey(src)[0]


def well_known_rank(p, kind, rank, shared=frozenset()):
    """The rank of a place of this kind, raised when it is well known (see WELL_KNOWN_RANK): its own
    Wikidata item and Wikipedia article make WELL_KNOWN_RANK; one of them, a heritage listing or
    tourism=attraction add WELL_KNOWN_STEP each, up to WELL_KNOWN_PARTIAL. A link that is the place's
    brand or operator, or that places far apart share (shared, from survey()), does not count."""
    if kind not in WELL_KNOWN_KINDS:
        return rank
    other = {_tag(p, "brand:wikidata"), _tag(p, "operator:wikidata")}
    links = sum(1 for k in LINK_KEYS if _tag(p, k) and (k, _tag(p, k)) not in shared and _tag(p, k) not in other)
    if links == len(LINK_KEYS):
        return max(rank, WELL_KNOWN_RANK)
    signs = links + bool(_tag(p, "heritage")) + (p.get("tourism") == "attraction")
    return max(rank, min(rank + WELL_KNOWN_STEP * signs, WELL_KNOWN_PARTIAL)) if signs else rank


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


def postcode_of(p):
    """The feature's postcode when it is all digits (POSTCODE: "201301", "122 001" → "122001"), else ""."""
    code = "".join(_tag(p, "addr:postcode").split())
    return code if POSTCODE.fullmatch(code) else ""


def add_postcode_areas(items, postcodes, tr):
    """One "area" row per postcode that at least POSTCODE_MIN_PLACES features carry, at the median of
    their points (a stray wrong postcode does not move it): "201318" finds Greater Noida West. Returns
    how many were added."""
    added = 0
    for code in sorted(postcodes):
        pts = postcodes[code]
        if len(pts) < POSTCODE_MIN_PLACES:
            continue
        lon = round(_median([pt[0] for pt in pts]), 5)
        lat = round(_median([pt[1] for pt in pts]), 5)
        items.append((row(code, "area", lon, lat, POSTCODE_RANK, tr), None))
        added += 1
    return added


def sector_of(p):
    """The sector the feature's address names, written "Sector 63" ("sector-63", "Sector 63 A" →
    "Sector 63A"), when one of SECTOR_KEYS is only that; else ""."""
    for key in SECTOR_KEYS:
        m = SECTOR.fullmatch(_tag(p, key))
        if m:
            return f"Sector {int(m.group(1))}{m.group(2).upper()}"
    return ""


def sector_mentioned(*texts):
    """The one sector the texts name ("Mustard Madras - Sector 104 Noida" → "Sector 104"), written like
    sector_of; "" when they name none, or more than one ("Sector 127/128 Road" names 127 only)."""
    found = set()
    for text in texts:
        if isinstance(text, str):
            for m in SECTOR_MENTION.finditer(text):
                found.add(f"Sector {int(m.group(1))}{(m.group(2) or '').upper()}")
    return found.pop() if len(found) == 1 else ""


def residential_sectors_as_areas(items):
    """A residential area named like a sector ("Sector 12", landuse=residential: how much of Noida is
    mapped) is that sector, a neighbourhood like one mapped as a place: its rows (and its name
    variants', at the same point) become "area" rows of at least SECTOR_RANK, so a sector search
    weighs it like the sectors of other towns that are mapped as places. Returns how many places."""
    points = set()
    for r, _ in items:
        if r[1] == "residential" and SECTOR.fullmatch(r[0].strip()):
            points.add((r[2], r[3]))
    if not points:
        return 0
    for r, _ in items:
        if r[1] == "residential" and (r[2], r[3]) in points:
            r[1] = "area"
            r[4] = max(r[4], SECTOR_RANK)
    return len(points)


def add_sector_areas(items, sectors, tr):
    """One "area" row per group of SECTOR_MIN_PLACES or more points that name one sector, each within
    SECTOR_LINK_M of another (sectors: name -> points), at the group's median, unless an area or
    residential place of that name is within SECTOR_COVERED_M. A point that most points around it
    disagree with (_locally_agreed) does not count. Returns how many were added."""
    have = {}
    for r, _ in items:
        if r[1] in AREA_KINDS or r[1] == "residential":
            have.setdefault(norm_key(r[0], tr), []).append((r[2], r[3]))
    agreed = _locally_agreed(sectors, SECTOR_AGREE_M)
    added = 0
    for name in sorted(agreed):
        mapped = have.get(norm_key(name, tr), ())
        for group in _linked(agreed[name], SECTOR_LINK_M):
            if len(group) < SECTOR_MIN_PLACES:
                continue
            lon = round(_median([pt[0] for pt in group]), 5)
            lat = round(_median([pt[1] for pt in group]), 5)
            if any(metres(lon, lat, x, y) <= SECTOR_COVERED_M for x, y in mapped):
                continue
            items.append((row(name, "area", lon, lat, SECTOR_RANK, tr), None))
            added += 1
    return added


def _locally_agreed(named_points, radius_m):
    """named_points (name -> points) without the points where fewer than half the points within radius_m
    (of any name, the point itself included) have its name."""
    flat = [(name, pt) for name, pts in named_points.items() for pt in pts]
    if not flat:
        return {}
    cell_y = radius_m / 110540.0
    cell_x = radius_m / (111320.0 * max(0.2, math.cos(math.radians(max(abs(pt[1]) for _, pt in flat)))))
    grid = {}
    for i, (_, (x, y)) in enumerate(flat):
        grid.setdefault((math.floor(x / cell_x), math.floor(y / cell_y)), []).append(i)
    out = {}
    for name, (x, y) in flat:
        cx, cy = math.floor(x / cell_x), math.floor(y / cell_y)
        same = total = 0
        for dx in (-1, 0, 1):
            for dy in (-1, 0, 1):
                for j in grid.get((cx + dx, cy + dy), ()):
                    other, pt = flat[j]
                    if metres(x, y, pt[0], pt[1]) <= radius_m:
                        total += 1
                        same += other == name
        if 2 * same >= total:
            out.setdefault(name, []).append([x, y])
    return out


def _linked(points, link_m):
    """The points in groups: two points within link_m of each other are in one group."""
    if not points:
        return []
    cell_y = link_m / 110540.0
    cell_x = link_m / (111320.0 * max(0.2, math.cos(math.radians(max(abs(y) for _, y in points)))))
    grid = {}
    for i, (x, y) in enumerate(points):
        grid.setdefault((math.floor(x / cell_x), math.floor(y / cell_y)), []).append(i)
    parent = list(range(len(points)))

    def root(i):
        while parent[i] != i:
            parent[i] = parent[parent[i]]
            i = parent[i]
        return i
    for (cx, cy), members in grid.items():
        for dx in (-1, 0, 1):
            for dy in (-1, 0, 1):
                for j in grid.get((cx + dx, cy + dy), ()):
                    for i in members:
                        if i < j and metres(*points[i], *points[j]) <= link_m:
                            parent[root(i)] = root(j)
    groups = {}
    for i in range(len(points)):
        groups.setdefault(root(i), []).append(points[i])
    return sorted(groups.values(), key=lambda g: (-len(g), g[0]))


def _median(values):
    s = sorted(values)
    mid = len(s) // 2
    return s[mid] if len(s) % 2 else (s[mid - 1] + s[mid]) / 2


def _first_of_list(v, limit):
    first = _clean(v.split(";")[0]) if isinstance(v, str) else ""
    return first if first and len(first) <= limit else ""


def _short(text, limit):
    """[text] cleaned and capped to [limit] characters, cut at a word boundary with an ellipsis; "" when empty."""
    s = _clean(text)
    if not s or limit <= 1:
        return ""
    if len(s) <= limit:
        return s
    cut = s[: limit - 1]
    sp = cut.rfind(" ")
    if sp >= limit // 2:
        cut = cut[:sp]
    return cut.rstrip() + "…"


def place_details(p, loc, descriptions=None):
    """The optional details object of a place's main row (see the module docs), or None.
    [loc] interns locality strings: a dict {string: index}. [descriptions] maps a Wikidata id to a
    short summary (load_descriptions), used for "d" when the feature has no OSM `description` tag."""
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
    # Wikidata / Wikipedia links, carried so the card can show a "Wikipedia" credit and (with a
    # descriptions file) a summary; the Wikidata id also keys the summary lookup.
    wd = _tag(p, "wikidata")
    if WIKIDATA.fullmatch(wd):
        d["wd"] = wd
    wk = _tag(p, "wikipedia")
    if wk and len(wk) <= MAX_WIKIPEDIA:
        d["wk"] = wk
    # A short offline description: the OSM tag first, else a Wikidata-keyed summary when one was passed.
    desc = _tag(p, "description:en", "description")
    if not desc and descriptions and d.get("wd"):
        desc = descriptions.get(d["wd"], "")
    desc = _short(desc, MAX_DESCRIPTION)
    if desc:
        d["d"] = desc
    line = address_line(p)
    if line and len(line) <= MAX_NAME:
        d["a"] = line
        locality = address_locality(p)
        if locality:
            d["l"] = loc.setdefault(locality, len(loc))
    return d or None


def drop_residential_named_like_areas(items, tr):
    """Removes residential rows named like a neighbourhood, village or town within AREA_RADIUS_M
    ("Sector 50" mapped as a place and again as a residential area): the area's row already finds
    it, and the list would show the name twice. Returns how many rows were removed."""
    areas = {}
    for r, _ in items:
        if r[1] in AREA_KINDS:
            areas.setdefault(norm_key(r[0], tr), []).append((r[2], r[3]))
    if not areas:
        return 0

    def named_like_area(r):
        return r[1] == "residential" and any(metres(r[2], r[3], lon, lat) <= AREA_RADIUS_M
                                             for lon, lat in areas.get(norm_key(r[0], tr), ()))

    kept = [it for it in items if not named_like_area(it[0])]
    dropped = len(items) - len(kept)
    items[:] = kept
    return dropped


def build(src, region, tr, overture=None, overture_max=OVERTURE_MAX_ROWS, descriptions=None):
    """overture: (header, records) of an overture_places.py file (read_overture), or None.
    descriptions: {wikidata id: short summary} for place descriptions (load_descriptions), or None."""
    langs, shared, localities = survey(src, tr)
    if langs:
        print(f"local name languages: {', '.join(langs)}", file=sys.stderr)
    # (row, tags); tags only on a place's main entry, None on its name variants
    items, seen, variants_added, unnamed_added, addresses_added, well_known = [], set(), 0, 0, 0, 0
    loc = {}  # locality string -> index in the "loc" list
    osm = PlaceGrid()  # OSM places (main entries), to match Overture's against
    residential_at = {}  # name key -> positions of residential entries with that name
    postcodes = {}  # postcode -> points of the features that carry it
    sectors = {}  # sector ("Sector 63") -> points of the features whose address names it
    for feat in read_features(src):
        p = feat.get("properties") or {}
        if area_outline(feat):
            continue
        code = postcode_of(p)
        if code:
            cpt = representative(feat["geometry"])
            if cpt:
                postcodes.setdefault(code, []).append(cpt)
        sector = sector_of(p) or sector_mentioned(p.get("name"), p.get("name:en"), p.get("addr:full"))
        if sector:
            spt = representative(feat["geometry"])
            if spt:
                sectors.setdefault(sector, []).append(spt)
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
            items.append((row(name, kind, lon, lat, rank, tr, place_details(p, loc, descriptions)), tags))
            osm.add_osm(items[-1], {key[0]}, p, tr, loose_keys(name, tr, localities))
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
        if kind == "residential":
            # A society drawn as several polygons, or across a cell edge, is one place.
            near = residential_at.setdefault(key[0], [])
            if any(metres(lon, lat, x, y) <= RESIDENTIAL_SAME_M for x, y in near):
                continue
            near.append((lon, lat))
        seen.add(key)
        raised = well_known_rank(p, kind, rank, shared)
        well_known += raised > rank
        rank = raised
        items.append((row(name, kind, lon, lat, rank, tr, place_details(p, loc, descriptions)), tags))
        main = items[-1]
        place_keys, place_loose = {key[0]}, loose_keys(name, tr, localities)
        for v in name_variants(p, name, rank, langs):
            vk = norm_key(v, tr)
            if not vk or vk in place_keys:
                continue
            place_keys.add(vk)
            place_loose |= loose_keys(v, tr, localities)
            if (vk,) + cell in seen:
                continue
            seen.add((vk,) + cell)
            items.append((row(v, kind, lon, lat, rank, tr), None))
            variants_added += 1
        osm.add_osm(main, place_keys, p, tr, place_loose)
    postcodes_added = add_postcode_areas(items, postcodes, tr)
    if overture is not None:
        # every Overture listing that names its sector says where that sector is, added to the index or not
        for rec in overture[1]:
            d = rec.get("d") if isinstance(rec.get("d"), dict) else {}
            sector = sector_mentioned(rec.get("n"), d.get("a"))
            if sector and isinstance(rec.get("x"), (int, float)) and isinstance(rec.get("y"), (int, float)):
                sectors.setdefault(sector, []).append([rec["x"], rec["y"]])
    sectors_added = add_sector_areas(items, sectors, tr)
    attribution, extra = ATTRIBUTION, {}
    if overture is not None:
        header, records = overture
        stats = merge_overture(items, osm, records, loc, tr, overture_max, localities, postcodes)
        print(f"Overture places {header.get('release') or '?'}: {len(records)} candidates, {stats['added']} added, "
              f"{stats['matched_osm']} were OSM places ({stats['filled']} of those got details), "
              f"{stats['duplicates']} duplicates of each other ({stats['loose']} of all those by a near-identical "
              f"name, {stats['address']} by the same address, {stats['variants']} names kept as variants; "
              f"e.g. {'; '.join(stats['loose_examples']) or '-'}), {stats['sites']} listings of one site put "
              f"elsewhere (same name or phone and postcode; e.g. {'; '.join(stats['site_examples']) or '-'}), "
              f"{stats['over_limit']} over the limit of {overture_max or 'none'}; {stats['lent']} places tagged "
              f"coworking from a matching Overture place; default confidences "
              f"{stats['blanket']}", file=sys.stderr)
        if stats["added"] or stats["filled"] or stats["variants"]:
            attribution = overture_attribution(header.get("release") or "", stats["datasets"],
                                               header.get("datasets") or {})
            extra = {"overture": header.get("release") or ""}
    residential_dropped = drop_residential_named_like_areas(items, tr)
    if residential_dropped:
        print(f"{residential_dropped} residential entries named like a nearby area left out", file=sys.stderr)
    sectors_mapped = residential_sectors_as_areas(items)
    if sectors_mapped:
        print(f"{sectors_mapped} residential areas named like a sector listed as areas", file=sys.stderr)
    items.sort(key=lambda x: -x[0][4])  # stable: a place's main name stays ahead of its variants
    # Every chip tag is listed, even with no place: the app then knows that this
    # file answers that chip (an empty list means none here, not an older builder).
    tag_index = {tag: [] for tag in CATEGORY_TAGS}
    for i, (_, tags) in enumerate(items):
        for tag in tags or ():
            tag_index.setdefault(tag, []).append(i)
    print(f"{len(items)} entries ({variants_added} name variants, {unnamed_added} unnamed by category, "
          f"{addresses_added} addresses, {postcodes_added} postcodes, {sectors_added} sectors from addresses, {sum(1 for v in tag_index.values() if v)} tags, "
          f"{len(loc)} localities, {well_known} well-known places ranked up)", file=sys.stderr)
    # "tags" and "loc" before "items": a streaming reader knows them when it reaches an entry.
    return {"v": INDEX_VERSION, "region": region, "attribution": attribution, **extra,
            "tags": dict(sorted(tag_index.items())), "loc": list(loc), "items": [r for r, _ in items]}


# --------------------------------------------------------------------------
# Overture places (--overture)
# --------------------------------------------------------------------------
def metres(lon1, lat1, lon2, lat2):
    dx = (lon2 - lon1) * 111320.0 * math.cos(math.radians((lat1 + lat2) / 2))
    dy = (lat2 - lat1) * 110540.0
    return math.hypot(dx, dy)


def is_atm(tags, name_key):
    return bool(tags and ("amenity=atm" in tags or "atm=yes" in tags)) or name_key == "atm" or name_key.endswith(" atm")


class PlaceGrid:
    """Places on a ~1 km grid, with their name keys (exact and loose_key), brand and Wikidata brand id."""

    def __init__(self):
        self.cells = {}
        self.by_key = {}  # name key -> the places that carry it

    def add(self, place):
        cell = (math.floor(place["lon"] / GRID_DEG), math.floor(place["lat"] / GRID_DEG))
        self.cells.setdefault(cell, []).append(place)
        for k in place["keys"]:
            self.by_key.setdefault(k, []).append(place)

    def add_osm(self, item, keys, p, tr, loose=()):
        r, tags = item
        brand = _tag(p, "brand")
        self.add({"item": item, "keys": set(keys), "loose": set(loose) - {""}, "kind": r[1], "lon": r[2], "lat": r[3],
                  "brand": norm_key(brand, tr) if brand else "", "bw": _tag(p, "brand:wikidata"),
                  "atm": is_atm(tags, norm_key(r[0], tr))})

    def near(self, lon, lat, radius):
        """[(metres, place)] within radius, nearest first."""
        dy = int(radius / (110540.0 * GRID_DEG)) + 1
        dx = int(radius / (111320.0 * GRID_DEG * max(0.05, math.cos(math.radians(lat))))) + 1
        cx, cy = math.floor(lon / GRID_DEG), math.floor(lat / GRID_DEG)
        out = []
        for x in range(cx - dx, cx + dx + 1):
            for y in range(cy - dy, cy + dy + 1):
                for place in self.cells.get((x, y), ()):
                    d = metres(lon, lat, place["lon"], place["lat"])
                    if d <= radius:
                        out.append((d, place))
        out.sort(key=lambda t: t[0])
        return out


def same_place(cand, place, d):
    """Is the Overture candidate, d metres from the place (an OSM place, or an Overture one kept
    before), that place? The same name, or the same brand (ATMs only with ATMs), close enough; or
    a near-identical name (loose_key) within LOOSE_RADIUS_M."""
    radius = BIG_RADIUS_M if (cand["kind"] in BIG_KINDS or place["kind"] in BIG_KINDS) else SMALL_RADIUS_M
    if d > radius:
        return False
    nk = cand["key"]
    if nk in place["keys"]:
        return True
    if cand["atm"] != place["atm"]:
        return False
    # not a stop, station, road or area named after the business ("Greater Noida Authority" bus stop)
    if d <= LOOSE_RADIUS_M and cand["loose"] & place["loose"] and place["kind"] not in NO_DETAILS_KINDS:
        cand["how"] = "loose"
        return True
    if cand["bw"] and cand["bw"] == place["bw"]:
        return True
    b = cand["brand"]
    return bool(b) and (b == place["brand"] or b in place["keys"] or (place["brand"] and place["brand"] == nk))


def same_address_key(d, tr):
    """The address line and locality of an Overture place's details, normalised, when the line says
    where the place is (ADDRESS_MIN_LEN characters or more, with a number: "Plot 7, Sector 44",
    not "1" or "Main Market"), else ""."""
    line = norm_key(d.get("a") or "", tr)
    if len(line) < ADDRESS_MIN_LEN or not any(c.isdigit() for c in line):
        return ""
    return f"{line} {norm_key(d.get('lc') or '', tr)}".strip()


def find_same(cand, grid, cand_counts):
    """The place in grid that the candidate is, or None. Besides same_place: a name that only one
    place in the region carries (and at most OVERTURE_SPECIFIC_MAX candidates) is that place
    within SPECIFIC_RADIUS_M, put elsewhere by the other source; and the same name with the same
    address line (Overture places only) is that place within SAME_ADDRESS_M."""
    cand["how"] = ""
    for d, place in grid.near(cand["lon"], cand["lat"], BIG_RADIUS_M):
        if same_place(cand, place, d):
            return place
    nk = cand["key"]
    same_name = grid.by_key.get(nk, ())
    addr = cand.get("addr")
    for place in same_name if addr else ():
        if place.get("addr") == addr and metres(cand["lon"], cand["lat"], place["lon"], place["lat"]) <= SAME_ADDRESS_M:
            cand["how"] = "address"
            return place
    for place in same_name:
        # "Defence Colony", "Sector 44": the neighbourhood itself, not a business in it
        if place["kind"] in AREA_KINDS and metres(cand["lon"], cand["lat"], place["lon"], place["lat"]) <= AREA_RADIUS_M:
            return place
    if len(nk) >= SPECIFIC_MIN_LEN and cand_counts.get(nk, 0) <= OVERTURE_SPECIFIC_MAX:
        if len(same_name) == 1:
            place = same_name[0]
            if metres(cand["lon"], cand["lat"], place["lon"], place["lat"]) <= SPECIFIC_RADIUS_M:
                return place
    # "myHQ Coworking Sec63" 560 m from "myHQ Coworking Sector 63 Noida": a near-identical name that says
    # which sector it is in names one place within the sector, not only within LOOSE_RADIUS_M
    sectored = {k for k in cand["loose"] if SECTOR_KEY.search(k)}
    if sectored:
        for d, place in grid.near(cand["lon"], cand["lat"], SPECIFIC_RADIUS_M):
            if sectored & place["loose"] and cand["atm"] == place["atm"] and place["kind"] not in NO_DETAILS_KINDS:
                cand["how"] = "loose"
                return place
    return None


def site_keys(c, tr):
    """The keys under which a candidate of a SITE_KINDS kind is one site even far from its point:
    its name's loose keys, and its phone with the first word of its name (a title like "Dr" aside),
    each with its kind and locality line; [] for other kinds and without a locality line with a
    postcode."""
    if c["kind"] not in SITE_KINDS or not c["pin"]:
        return []
    lc = norm_key((c["rec"].get("d") or {}).get("lc") or "", tr)
    keys = [("name", c["kind"], lc, k) for k in sorted(c["loose"])]
    lead = next((w for w in c["key"].split() if w not in TITLE_WORDS), "")
    if c.get("phone") and lead:
        keys.append(("phone", c["kind"], lc, c["phone"], lead))
    return keys


def postcode_in(d, tr):
    """The postcode in a details object's locality line ("Ghaziabad 201010" → "201010"), or ""."""
    return next((w for w in norm_key(d.get("lc") or "", tr).split() if POSTCODE.fullmatch(w)), "")


class PostcodePoints:
    """The points of the OSM features that carry each postcode, on a ~1 km grid."""

    def __init__(self, postcodes):
        self.cells = {}
        for code, pts in (postcodes or {}).items():
            if len(pts) < POSTCODE_MIN_PLACES:
                continue
            for lon, lat in pts:
                self.cells.setdefault((code, math.floor(lon / GRID_DEG), math.floor(lat / GRID_DEG)), []).append((lon, lat))
        self.codes = {k[0] for k in self.cells}

    def doubtful(self, code, lon, lat):
        """Is a point with this postcode further than POSTCODE_FAR_M from every OSM feature that carries
        it (a postcode POSTCODE_MIN_PLACES features carry; False for any other)?"""
        if code not in self.codes:
            return False
        dy = int(POSTCODE_FAR_M / (110540.0 * GRID_DEG)) + 1
        dx = int(POSTCODE_FAR_M / (111320.0 * GRID_DEG * max(0.05, math.cos(math.radians(lat))))) + 1
        cx, cy = math.floor(lon / GRID_DEG), math.floor(lat / GRID_DEG)
        for x in range(cx - dx, cx + dx + 1):
            for y in range(cy - dy, cy + dy + 1):
                for plon, plat in self.cells.get((code, x, y), ()):
                    if metres(lon, lat, plon, plat) <= POSTCODE_FAR_M:
                        return False
        return True


def phone_key(d):
    """The last ten digits of a details object's first phone number, or ""."""
    digits = "".join(ch for ch in (d.get("p") or "").split(";")[0] if ch.isdigit())
    return digits[-10:] if len(digits) >= 10 else ""


def fill_details(item, d, loc):
    """Give an OSM row the phone, website and address it lacks, from an Overture place's details."""
    r = item[0]
    have = r[-1] if isinstance(r[-1], dict) else None
    add = {}
    for k in ("p", "w"):
        if d.get(k) and not (have and have.get(k)):
            add[k] = d[k]
    if d.get("a") and not (have and (have.get("a") or "l" in have)):
        add["a"] = d["a"]
        if d.get("lc"):
            add["l"] = loc.setdefault(d["lc"], len(loc))
    if not add:
        return False
    if have is None:
        r.append(add)
    else:
        have.update(add)
    return True


def lend_tags(item, tags):
    """Give a kept row the LENT_TAGS chip tags a matching Overture place has; True when it got any."""
    have = item[1]
    new = [t for t in tags if t in LENT_TAGS and have is not None and t not in have]
    if new:
        have.extend(new)
    return bool(new)


def overture_details(d, loc):
    out = {k: d[k] for k in ("p", "w", "a") if d.get(k)}
    if d.get("a") and d.get("lc"):
        out["l"] = loc.setdefault(d["lc"], len(loc))
    out["s"] = "o"
    return out


def website_host(rec):
    """"www.awfis.com/x" → "awfis.com"; "" without a website."""
    w = (rec.get("d") or {}).get("w") or ""
    if w.startswith("http://"):
        w = w[len("http://"):]
    host = w.split("/", 1)[0].lower()
    host = host[4:] if host.startswith("www.") else host
    # pages on a platform many unrelated places use say nothing about a chain
    return "" if host in SHARED_HOSTS or host.endswith((".business.site", ".getmy.clinic")) else host


def blanket_confidences(records):
    """{(dataset, confidence to 0.01)} that one dataset gives to at least BLANKET_SHARE of its
    places (and BLANKET_MIN_PLACES), BLANKET_SPIKE times as many as either neighbouring value:
    a default, not a score. Delhi NCR, release 2026-11-18.0: 78 % of Microsoft's places have
    0.85 and 80 % of AllThePlaces' 0.8, against a few dozen at 0.84 or 0.86, while Meta's
    most common value covers 6 % of its places."""
    per = {}
    for rec in records:
        src = rec.get("s") or ()
        if len(src) == 1:
            values = per.setdefault(src[0], {})
            v = round(float(rec.get("c") or 0), 2)
            values[v] = values.get(v, 0) + 1
    out = set()
    for ds, values in per.items():
        total = sum(values.values())
        for v, n in values.items():
            around = max(values.get(round(v - 0.01, 2), 0), values.get(round(v + 0.01, 2), 0))
            if n >= BLANKET_MIN_PLACES and n >= BLANKET_SHARE * total and n >= BLANKET_SPIKE * around:
                out.add((ds, v))
    return out


def overture_score(c, blanket):
    """How much a candidate is worth a place in the index: its confidence (BLANKET_SCORE when that
    is its source's default), plus CHAIN_BONUS for a chain."""
    rec = c["rec"]
    conf = round(float(rec.get("c") or 0), 3)
    src = rec.get("s") or ()
    if len(src) == 1 and (src[0], round(conf, 2)) in blanket:
        conf = BLANKET_SCORE
    return round(conf + (CHAIN_BONUS if c.get("chain") else 0.0), 2)


def overture_priority(c):
    """Sort key, best first: score (overture_score, to 0.01), then the kind's rank, then how much
    the details say."""
    return (-c["score"], -RANK_OF_KIND[c["kind"]], -len(c["rec"].get("d") or ()), c["key"])


def spread_order(cands):
    """Sort the candidates best first for the row limit: by score, and among places of one score
    round-robin over SPREAD_CELL_DEG cells (each cell's best place, by overture_priority, before
    any cell's second), so a limit that cuts through a score cuts the densest blocks first instead
    of whatever sorts last by kind and name."""
    cands.sort(key=overture_priority)
    rounds = {}
    for c in cands:
        k = (c["score"], math.floor(c["lon"] / SPREAD_CELL_DEG), math.floor(c["lat"] / SPREAD_CELL_DEG))
        c["round"] = rounds.get(k, 0)
        rounds[k] = c["round"] + 1
    cands.sort(key=lambda c: (-c["score"], c["round"]) + overture_priority(c)[1:])


def merge_overture(items, osm, records, loc, tr, max_rows=OVERTURE_MAX_ROWS, localities=frozenset(),
                   postcodes=None):
    """Add the Overture candidates that are neither OSM places nor duplicates of each other to items,
    at most max_rows of them (0: no limit), best first (spread_order). postcodes: {postcode: points
    of the OSM features that carry it}, to tell a listing put far from its place (SITE_KINDS)."""
    stats = {"added": 0, "matched_osm": 0, "filled": 0, "duplicates": 0, "over_limit": 0, "datasets": set(),
             "loose": 0, "address": 0, "loose_examples": [], "variants": 0, "lent": 0, "sites": 0,
             "site_examples": []}
    added, variants = [], []

    def by_loose_name(c, place):
        """Counts a match by a near-identical name or the same address (with a few examples). The
        candidate's name becomes a name variant of the place (LOOSE_VARIANTS at most), so a search
        for "Smartworks" still finds "Smartwork Corporate Park" as well as an exact name would."""
        if not c["how"]:
            return
        stats[c["how"]] += 1
        r = place["item"][0]
        if len(stats["loose_examples"]) < LOOSE_EXAMPLES and c["rec"]["n"] != r[0]:
            stats["loose_examples"].append(f"{c['rec']['n']} → {r[0]}")
        if c["how"] == "loose" and c["key"] not in place["keys"] and place.get("variants", 0) < LOOSE_VARIANTS:
            place["keys"].add(c["key"])
            place["variants"] = place.get("variants", 0) + 1
            variants.append((row(c["rec"]["n"], r[1], r[2], r[3], r[4], tr), None))
            stats["variants"] += 1
            stats["datasets"].update(c["rec"].get("s") or ())
    cands = []
    for rec in records:
        name, kind = rec.get("n"), rec.get("k")
        if not isinstance(name, str) or not name or len(name) > MAX_NAME or kind not in RANK_OF_KIND:
            continue
        key = norm_key(name, tr)
        if not key:
            continue
        tags = [t for t in rec.get("t") or () if t in CATEGORY_TAGS]
        d = rec.get("d") or {}
        cands.append({"rec": rec, "key": key, "keys": {key}, "loose": loose_keys(name, tr, localities), "kind": kind,
                      "lon": round(float(rec["x"]), 5), "lat": round(float(rec["y"]), 5),
                      "brand": norm_key(rec["b"], tr) if rec.get("b") else "", "bw": rec.get("bw") or "",
                      "atm": is_atm(tags, key), "tags": tags,
                      "addr": same_address_key(d, tr), "phone": phone_key(d), "pin": postcode_in(d, tr)})
    counts, votes, sites = {}, {}, {}
    for c in cands:
        counts[c["key"]] = counts.get(c["key"], 0) + 1
        v = votes.setdefault(c["key"], {})
        v[c["kind"]] = v.get(c["kind"], 0.0) + float(c["rec"].get("c") or 0)
        c["site"] = website_host(c["rec"])
        if c["site"]:
            sites[c["site"]] = sites.get(c["site"], 0) + 1
    # A chain (a brand, or a website that CHAIN_MIN_BRANCHES places share: "awfis.com") is
    # looked up by name more than a one-off shop.
    blanket = blanket_confidences(records)
    stats["blanket"] = sorted(blanket)
    for c in cands:
        c["chain"] = bool(c["brand"] or c["bw"] or sites.get(c["site"], 0) >= CHAIN_MIN_BRANCHES)
        c["score"] = overture_score(c, blanket)
    # One kind per name: the branches of a chain are filed under different categories by
    # different sources (an office as "real estate" or "event planning"); the most confident wins.
    for c in cands:
        v = votes[c["key"]]
        if len(v) > 1:
            c["kind"] = max(sorted(v), key=v.get)
    phones, pins = {}, PostcodePoints(postcodes)
    for c in cands:
        c["sites"] = site_keys(c, tr)
        c["doubt"] = bool(c["sites"]) and pins.doubtful(c["pin"], c["lon"], c["lat"])
        for k in c["sites"]:
            if k[0] == "phone":
                phones[k] = phones.get(k, 0) + 1
    for c in cands:
        # a number that more places of the kind there carry is a chain's or a call centre's
        c["sites"] = [k for k in c["sites"] if k[0] != "phone" or phones[k] <= OVERTURE_SPECIFIC_MAX]
    # Most confident first: of two candidates that are one place, that one stays.
    spread_order(cands)
    # First the candidates that are OSM places, then the others (in the same order): a listing put
    # far away is then known to be the OSM place another listing of the same site matched (SITE_KINDS).
    site_of = {}
    rest = []
    for c in cands:
        rec = c["rec"]
        hit = find_same(c, osm, counts)
        if hit is None:
            rest.append(c)
            continue
        stats["matched_osm"] += 1
        by_loose_name(c, hit)
        # a business's phone is not a neighbourhood's or a station's
        if hit["kind"] not in NO_DETAILS_KINDS and fill_details(hit["item"], rec.get("d") or {}, loc):
            stats["filled"] += 1
            stats["datasets"].update(rec.get("s") or ())
        if hit["kind"] not in NO_DETAILS_KINDS and lend_tags(hit["item"], c["tags"]):
            stats["lent"] += 1
        if hit["kind"] == c["kind"] and not c["doubt"]:
            for k in c["sites"]:
                site_of.setdefault(k, hit)
    kept = PlaceGrid()
    for c in rest:
        rec = c["rec"]
        hit = next((site_of[k] for k in c["sites"] if c["doubt"] and k in site_of
                    and metres(c["lon"], c["lat"], site_of[k]["lon"], site_of[k]["lat"]) <= SITE_MAX_M), None)
        if hit is not None:
            stats["sites"] += 1
            if len(stats["site_examples"]) < LOOSE_EXAMPLES:
                stats["site_examples"].append(f"{rec['n']} → {hit['item'][0][0]}")
            if hit["kind"] not in NO_DETAILS_KINDS and fill_details(hit["item"], rec.get("d") or {}, loc):
                stats["datasets"].update(rec.get("s") or ())
            continue
        hit = find_same(c, kept, counts)
        if hit is not None:
            stats["duplicates"] += 1
            by_loose_name(c, hit)
            # the row kept is the more confident one; it takes the phone, website or address it lacks
            if fill_details(hit["item"], rec.get("d") or {}, loc):
                stats["datasets"].update(rec.get("s") or ())
            stats["lent"] += lend_tags(hit["item"], c["tags"])
            continue
        if max_rows and stats["added"] >= max_rows:
            stats["over_limit"] += 1
            continue
        top = RANK_OF_KIND[c["kind"]] - 1
        rank = min(int(rec.get("r") or top), top) if c["kind"] == rec["k"] else top
        c["item"] = (row(rec["n"], c["kind"], c["lon"], c["lat"], rank, tr, overture_details(rec.get("d") or {}, loc)),
                     c["tags"])
        added.append(c)
        kept.add(c)
        for k in c["sites"] if not c["doubt"] else ():
            site_of.setdefault(k, c)
        stats["added"] += 1
        stats["datasets"].update(rec.get("s") or ())
    # Rows in priority order, not in the spread order that chose them: similar names stay together
    # and the file compresses better (Delhi NCR, 30,000 rows: 2.45 instead of 2.55 MB gzip). A
    # name variant follows its place.
    items.extend(c["item"] for c in sorted(added, key=overture_priority))
    items.extend(variants)
    return stats


def overture_attribution(release, datasets, licences=None):
    """The index attribution with Overture's: the release, the datasets used and their licences
    (licences: {dataset: licence} from the places file; CDLA-Permissive-2.0 when not given).
    A licence other than CDLA-Permissive-2.0 names its datasets; Apache-2.0 (Foursquare) points
    to the NOTICE file its licence asks to be passed on."""
    licences = licences or {}
    used = sorted((d for d in datasets if d and d.lower() != "overture"), key=str.lower)
    names = sorted({OVERTURE_CREDIT.get(d, d) for d in used}, key=str.lower)
    by_licence = {}
    for d in used:
        by_licence.setdefault(licences.get(d) or "CDLA-Permissive-2.0", []).append(OVERTURE_CREDIT.get(d, d))
    parts = ["CDLA-Permissive-2.0"]
    for lic in sorted(by_licence):
        if lic == "CDLA-Permissive-2.0":
            continue
        note = ", ".join(by_licence[lic])
        if lic.startswith("Apache"):
            note += "; see NOTICE"
        parts.append(f"{lic} ({note})")
    via = f" with data from {', '.join(names)}" if names else ""
    return f"{ATTRIBUTION}; Overture Maps Foundation, overturemaps.org: places {release}{via} ({', '.join(parts)})"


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


def read_overture(path):
    """(header, records) of an overture_places.py file, or None (OSM only, with a warning) when it is unusable."""
    try:
        with open(path, encoding="utf-8") as f:
            header = json.loads(f.readline() or "null")
            records = [json.loads(line) for line in f if line.strip()]
    except (OSError, ValueError) as e:
        print(f"warning: Overture places not used ({path}: {e}); the index is built from OSM only", file=sys.stderr)
        return None
    if not isinstance(header, dict) or "release" not in header or not all(isinstance(r, dict) for r in records):
        print(f"warning: {path} is not an overture_places.py file; the index is built from OSM only", file=sys.stderr)
        return None
    return header, records


def load_descriptions(path):
    """{wikidata id: short summary} from a JSON object ({"Q42": "text", ...}) or a JSONL of
    {"wikidata": "Q42", "text": "..."}; {} (with a warning) when the file is unusable. Only rows with
    a valid Wikidata id and a non-empty text are kept (see DESCRIPTIONS_SOURCE)."""
    try:
        with open(path, encoding="utf-8") as f:
            text = f.read()
    except OSError as e:
        print(f"warning: descriptions not used ({path}: {e})", file=sys.stderr)
        return {}
    items = []
    whole = None
    try:
        whole = json.loads(text)
    except ValueError:
        whole = None
    try:
        if isinstance(whole, dict):
            # a JSON object {"Q42": "text", ...}
            items = list(whole.items())
        else:
            # JSONL: one {"wikidata"/"id": .., "text"/"description": ..} per line
            for line in text.splitlines():
                line = line.strip()
                if not line:
                    continue
                o = json.loads(line)
                items.append((o.get("wikidata") or o.get("id"), o.get("text") or o.get("description")))
    except (ValueError, AttributeError) as e:
        print(f"warning: descriptions not used ({path}: {e})", file=sys.stderr)
        return {}
    out = {}
    for k, v in items:
        if isinstance(k, str) and WIKIDATA.fullmatch(k) and isinstance(v, str) and v.strip():
            out[k] = v.strip()
    print(f"{len(out)} place descriptions loaded from {path}", file=sys.stderr)
    return out


def main(argv):
    if len(argv) >= 2 and argv[1] == "--self-test":
        return self_test(argv[2] if len(argv) > 2 else
                         str(DEFAULT_TABLE.parents[5] / "test" / "resources" / "translit-cases.tsv"))
    args, overture_path, overture_max, descriptions_path = list(argv[1:]), None, OVERTURE_MAX_ROWS, None
    if "--descriptions" in args:
        i = args.index("--descriptions")
        descriptions_path = args[i + 1] if i + 1 < len(args) else ""
        del args[i:i + 2]
        if not descriptions_path:
            print("--descriptions needs a file", file=sys.stderr)
            return 2
    if "--overture" in args:
        i = args.index("--overture")
        overture_path = args[i + 1] if i + 1 < len(args) else ""
        del args[i:i + 2]
        if not overture_path:
            print("--overture needs a file", file=sys.stderr)
            return 2
    if "--overture-max" in args:
        i = args.index("--overture-max")
        value = args[i + 1] if i + 1 < len(args) else ""
        del args[i:i + 2]
        if not value.isdigit():
            print("--overture-max needs a number of places (0: no limit)", file=sys.stderr)
            return 2
        overture_max = int(value)
    if len(args) < 2:
        print(__doc__, file=sys.stderr)
        return 2
    src, dst = args[0], args[1]
    region = args[2] if len(args) > 2 else ""
    overture = read_overture(overture_path) if overture_path else None
    descriptions = load_descriptions(descriptions_path) if descriptions_path else None
    index = build(src, region, load_transliterator(), overture, overture_max, descriptions)
    with open(dst, "w", encoding="utf-8") as f:
        json.dump(index, f, ensure_ascii=False, separators=(",", ":"))
    print(f"{len(index['items'])} entries → {dst}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
