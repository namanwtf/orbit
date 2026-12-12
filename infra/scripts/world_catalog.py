#!/usr/bin/env python3
"""World catalog: region profiles for every country on Earth, generated from
Geofabrik's extract index. Standard library only.

    build    --index index-v1.json --out-dir DIR [--polys DIR] [--sizes sizes.json]
             [--reserved infra/regions] [--strict]
             Turn the index into DIR/catalog.json and one profile per region,
             DIR/regions/<id>.env (the same settings as a hand-written
             infra/regions/<id>.env, read by config.sh).
    polys    --index index-v1.json --out DIR
             Download the .poly boundary of every catalog region whose index
             entry has no geometry (index-v1-nogeom.json, or a feature without
             one), and of every openstreetmap.fr part (OSMFR_SPLITS,
             OSMFR_SUBSPLITS), for build --polys. Network; CI only.
    borders  --opl BOUNDARIES.opl [--out infra/regions/borders] [--grid 0.001] [SPLIT…]
             Write the border .poly of every part of the BORDER_SPLITS entries
             (default: all) from the OpenStreetMap boundary relations in an
             OPL file (osmium getid -r EXTRACT r<id>… | osmium cat -f opl).
             The result is committed; build reads it. No network.
    sizes    --catalog catalog.json --out sizes.json [IDS…]
             Look up the size of each region's source extract (HTTP HEAD).
             Network; CI only. Sizes feed the plan's batching and the summary.
    plan     --scope "SCOPE…" [--catalog catalog.json] [--profiles infra/regions]
             [--manifest packs.json] [--today YYYY-MM-DD] [--max-jobs 256]
             [--sizes sizes.json] --out plan.json
             Resolve a scope into the regions to build and the build matrix.
    contains --region REGION.poly --extract A.poly [--extract B.poly…] [--tolerance-km 10]
             [--max-outside-fraction 0.12]
             Exit 0 when the extracts' polygons (together) contain the region's
             polygon: its boundary points at most --tolerance-km outside, except
             up to --max-outside-fraction of them (a region polygon reaching out
             over water); 1 otherwise. download-osm.sh checks an openstreetmap.fr fallback
             extract with it before downloading it. No network.
    osmfr-check --catalog catalog.json [--out osmfr-sizes.json] [IDS…]
             For each region's openstreetmap.fr fallback candidates: does the
             extract exist, how big is it, is its .poly there (HTTP HEAD).
             Network; run it where openstreetmap.fr is reachable.

Scope tokens (whitespace-separated, combined):
    <id>                      a hand-written profile (infra/regions/<id>.env) or a catalog region
    catalog:all               every catalog region
    catalog:<continent>       e.g. catalog:asia, catalog:europe (Russia counts as Europe)
    catalog:<source path>     a Geofabrik path and everything under it, e.g.
                              catalog:europe/germany, catalog:asia/india,
                              catalog:north-america/us/california, catalog:asia/china
    rotation                  published regions (in --manifest) whose weekday slot is
                              today's (UTC) and whose data is older than five days:
                              the daily scheduled run rebuilds the world over a week
    rotation:<0-6>            the same for another weekday (0 = Monday)

Rules (all in the tables below, none per region):
  * One region per country. Countries in SPLIT are replaced by their Geofabrik
    sub-regions (states, provinces, zones; applied again on a sub-region that is
    itself in SPLIT and has sub-regions), China by its provinces from
    openstreetmap.fr (OSMFR_SPLITS; Geofabrik has China as one extract).
    Regions too big for one pack: by openstreetmap.fr's smaller extracts
    (OSMFR_SUBSPLITS), or, where there are none (Japan's Kanto and Chubu,
    Canada's Nunavut), cut out of their own extract along OpenStreetMap's
    boundary relations (prefectures, Nunavut's three regions), committed
    under infra/regions/borders (BORDER_SPLITS).
  * Geofabrik's convenience groupings (DACH, Alps, Britain and Ireland, US
    census regions…) are skipped: every code they cover is also covered by an
    entry with fewer codes. Groupings without ISO codes in the index, which
    this cannot see, are listed in GROUPINGS (South-East Asia); `build` warns
    about any other entry without codes whose area lies in smaller extracts.
    Genuine multi-country extracts (GCC states, Malaysia-Singapore-Brunei,
    Senegal and Gambia…) are kept as one region.
  * Uninhabited territories without a road (NO_ROADS: Ashmore and Cartier,
    the Coral Sea Islands, Heard and McDonald, Clipperton) are left out: a
    pack needs routing tiles, and none can be built there.
  * id: the extract's path without the continent, slashes as dashes
    (europe/germany/bayern -> germany-bayern, asia/india/northern-zone ->
    india-northern-zone, north-america/us/california/norcal ->
    us-california-norcal). Paths are stable on Geofabrik, so ids are stable.
    An id that ends in the same segment group twice (kenya-kenya,
    india-southern-zone-southern-zone) is refused by build and plan; plan also
    checks that each catalog id it hands to the build jobs has its generated
    profile, regions/<id>.env, for the same extract as catalog.json.
  * BBOX from the extract's boundary polygon (index-v1.json geometry, or the
    .poly file next to the extract). A boundary that crosses the antimeridian
    keeps its larger side (pack bounding boxes cannot wrap); "antimeridian" is
    set on such regions.
  * DRIVING_SIDE from LEFT_HAND (ISO codes), MAP_LANGUAGES "en,<local>" from
    LANGUAGES ("en" alone when the country is not listed), COUNTRY_NAME as
    Valhalla's admin rules spell it (VALHALLA_NAMES; it decides the driving
    side, so left-hand countries must match Valhalla exactly).
  * Release: whole countries go to packs-<continent>, the regions of a split
    country to packs-<continent>-<country> (GitHub allows 1000 assets per
    release; a region publishes up to ASSETS_PER_REGION files).
  * Download fallback: every Geofabrik region gets its boundary polygon,
    polys/<id>.poly next to catalog.json (from the index geometry, or the
    .poly file given with --polys), and a list of openstreetmap.fr extracts
    that may contain it, smallest first (OSMFR_CANDIDATES), from
    infra/regions/osmfr-catalog.json: same-named sub-regions where known, then
    the country extract(s) of the region's ISO codes (a continent where
    openstreetmap.fr has no country extract; none for a code the table marks
    absent). Only paths in infra/regions/osmfr-paths.txt (openstreetmap.fr's
    directory listings) are used. download-osm.sh uses the
    first candidate whose own polygon contains the region's (`contains`) and
    cuts the region out of it along the region's polygon, so the pack covers
    the same area as from Geofabrik.
  * Polygon of an openstreetmap.fr region (OSMFR_SPLITS, OSMFR_SUBSPLITS):
    its extract's own .poly file from --polys, when there, is written to
    polys/<id>.poly and named in its profile (OSM_CLIP_POLY), so the pack's
    checks, its Overture places and its border gateways follow the area the
    extract covers, not its box. Dadra and Nagar Haveli and Daman and Diu is
    three enclaves in a box that is mostly Gujarat, Maharashtra and sea: judged
    by its box, 62 % of the box's cells with Overture places had no OSM data
    (2026-12-11) and its data check failed. Its extract is not cut along the
    polygon (CLIP=0): the extract is the region.
"""
import argparse
import datetime as dt
import hashlib
import json
import math
import os
import re
import sys
import urllib.parse
import urllib.request
from concurrent.futures import ThreadPoolExecutor

GEOFABRIK_INDEX_URL = "https://download.geofabrik.de/index-v1.json"
GEOFABRIK_INDEX_NOGEOM_URL = "https://download.geofabrik.de/index-v1-nogeom.json"
CATALOG_VERSION = 1
ID_RE = re.compile(r"^[a-z0-9]+(?:-[a-z0-9]+)*$")
# An id that ends in the same group of segments twice (kenya-kenya,
# india-southern-zone-southern-zone): a path joined onto an id that already
# ends with it. No Geofabrik or openstreetmap.fr path gives such an id, so it
# is refused (catalog build and plan) instead of being built and published.
REPEATED_TAIL_RE = re.compile(r"(?:^|-)((?:[a-z0-9]+-)*[a-z0-9]+)-\1$")
# Files a region can publish: map, search, features, routing, transit, the
# binary search index, .gz copies of search, features, routing and the index
# (PACK_GZIP in config.sh), and .xz copies of the index, features and routing
# (PACK_XZ).
ASSETS_PER_REGION = 13
MAX_ASSETS_PER_RELEASE = 1000
MAX_REGIONS_PER_RELEASE = MAX_ASSETS_PER_RELEASE // ASSETS_PER_REGION
# Files go up under names of their own content and those of the manifest a
# publish replaces are kept until the next one (release_assets.py prune), so a
# release can hold two builds of a region at once: past this many regions a
# release could pass the asset limit while a rebuild is published (a warning).
BUILDS_PER_RELEASE = 2
COMFORTABLE_REGIONS_PER_RELEASE = MAX_ASSETS_PER_RELEASE // (ASSETS_PER_REGION * BUILDS_PER_RELEASE)
# GitHub: at most 256 jobs per matrix. Larger scopes are batched.
MAX_MATRIX_JOBS = 256
# rotation: skip regions rebuilt in the last few days (e.g. by a manual run).
ROTATION_MIN_AGE_DAYS = 5

# Top-level Geofabrik entries that are countries (they carry an ISO code), and
# the continent their packs are listed under.
TOP_LEVEL_CONTINENT = {"russia": "europe"}

# Countries (Geofabrik ids) published as their sub-regions: extracts too big
# for one pack or one CI runner (> ~600 MB of OSM data), or far bigger than a
# phone needs at once. Applied again on sub-regions listed here that have
# sub-regions of their own. An id without sub-regions in the index (e.g.
# Australia today) stays one region.
SPLIT = {
    # Europe
    "germany", "bayern", "baden-wuerttemberg", "nordrhein-westfalen",
    "france", "italy", "great-britain", "united-kingdom", "england", "spain", "poland",
    # Measured 2026-11-29: the whole country was a 606 MB map + 324 MB routing
    # download; each of its 12 provinces is about 1/12 to 1/6 of it.
    "netherlands",
    # Russia (federal districts)
    "russia",
    # Americas
    "us", "us/california", "canada", "brazil",
    # Asia and Oceania
    "japan", "india", "indonesia", "australia",
}

# Countries Geofabrik serves as one extract that are split with
# openstreetmap.fr's extracts instead. BBOX from the extracts' .poly files
# (download.openstreetmap.fr/polygons/…, measured 2026-11-29; refresh with
# `polys`). Hong Kong and Macao are listed as their own countries (ISO HK and
# MO, left-hand traffic), not as part of China.
OSMFR_EXTRACTS = "https://download.openstreetmap.fr/extracts/"
OSMFR_POLYGONS = "https://download.openstreetmap.fr/polygons/"
# The openstreetmap.fr extracts that catalog regions fall back to when their
# Geofabrik extract cannot be downloaded (see the module docstring).
OSMFR_TABLE = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "regions",
                           "osmfr-catalog.json")
# How far (km) a point of a region's boundary may lie outside an
# openstreetmap.fr extract's polygon for the extract still to count as
# containing the region: Geofabrik's polygons run a few km past the borders
# they follow, openstreetmap.fr's are cut closer.
CONTAIN_TOLERANCE_KM = 10.0
# Share of a region's boundary points allowed further outside an extract (water margins).
CONTAIN_MAX_OUTSIDE_FRACTION = 0.12
OSMFR_SPLITS = {
    "china": {
        "path": "asia/china",
        "parts": [
            # osmfr name, display name, ISO 3166-1 override, bbox
            ("anhui", "Anhui", None, [114.85, 29.37, 119.67, 34.68]),
            ("beijing", "Beijing", None, [115.39, 39.42, 117.53, 41.08]),
            ("chongqing", "Chongqing", None, [105.26, 28.14, 110.22, 32.23]),
            ("fujian", "Fujian", None, [115.82, 23.18, 121.06, 28.34]),
            ("gansu", "Gansu", None, [92.26, 32.56, 108.75, 42.83]),
            ("guangdong", "Guangdong", None, [109.43, 20.1, 117.69, 25.54]),
            ("guangxi", "Guangxi", None, [104.43, 20.68, 112.08, 26.41]),
            ("guizhou", "Guizhou", None, [103.58, 24.6, 109.62, 29.25]),
            ("hainan", "Hainan", None, [108.35, 8.61, 118.09, 20.38]),
            ("hebei", "Hebei", None, [113.43, 36.02, 121.05, 42.64]),
            ("heilongjiang", "Heilongjiang", None, [121.14, 43.38, 134.82, 53.6]),
            ("henan", "Henan", None, [110.33, 31.36, 116.67, 36.39]),
            ("hong_kong", "Hong Kong", "HK", [113.81, 22.13, 114.51, 22.58]),
            ("hubei", "Hubei", None, [108.34, 29.01, 116.15, 33.3]),
            ("hunan", "Hunan", None, [108.76, 24.61, 114.28, 30.15]),
            ("inner_mongolia", "Inner Mongolia", None, [97.13, 37.36, 126.11, 53.37]),
            ("jiangsu", "Jiangsu", None, [116.33, 30.74, 122.41, 35.19]),
            ("jiangxi", "Jiangxi", None, [113.55, 24.46, 118.5, 30.1]),
            ("jilin", "Jilin", None, [121.6, 40.84, 131.34, 46.33]),
            ("liaoning", "Liaoning", None, [118.81, 38.35, 125.81, 43.51]),
            ("macau", "Macao", "MO", [113.52, 22.07, 113.64, 22.23]),
            ("ningxia", "Ningxia", None, [104.26, 35.21, 107.67, 39.41]),
            ("qinghai", "Qinghai", None, [89.36, 31.5, 103.11, 39.29]),
            ("shaanxi", "Shaanxi", None, [105.46, 31.68, 111.26, 39.61]),
            ("shandong", "Shandong", None, [114.79, 34.36, 122.98, 38.62]),
            ("shanghai", "Shanghai", None, [120.83, 30.64, 123.36, 31.9]),
            ("shanxi", "Shanxi", None, [110.2, 34.56, 114.59, 40.77]),
            ("sichuan", "Sichuan", None, [97.31, 26.01, 108.58, 34.35]),
            ("tianjin", "Tianjin", None, [116.68, 38.52, 118.09, 40.28]),
            ("tibet", "Tibet", None, [78.34, 27.27, 99.16, 36.53]),
            ("xinjiang", "Xinjiang", None, [73.45, 34.29, 96.43, 49.22]),
            ("yunnan", "Yunnan", None, [97.5, 21.13, 106.22, 29.27]),
            ("zhejiang", "Zhejiang", None, [118.0, 26.84, 123.42, 31.21]),
        ],
    },
}

# Geofabrik regions without sub-regions of their own that are too big for one
# pack (an estimated > 300 MB download after slimming the map; infra/README.md,
# "Size and time"): published as openstreetmap.fr's smaller extracts instead,
# each a catalog region "<region id>-<osmfr name>" whose parent is the old
# region (packs_manifest.py merge --catalog then marks the old region's
# manifest entry "superseded_by" them, once all of them are published).
# All or nothing: the split is used only when every part's boundary polygon
# is in --polys (`polys` downloads them from
# download.openstreetmap.fr/polygons/<path>.poly; their boxes become the
# parts' BBOX); with one missing, the region stays whole and `build` warns.
# The parts must cover the region together: every state is listed. Paths
# marked "verified" were downloaded; the others follow openstreetmap.fr's
# naming and are checked by `polys` in every plan run. The Nordeste, Sul and
# Indian zone entries (2026-11-29) were taken from the directory listings of
# download.openstreetmap.fr/polygons/ and every polygon was downloaded. List
# the directory before adding an entry: never guess a path.
OSMFR_SUBSPLITS = {
    # Mexico: 764 MB map + 669 MB routing (2026-11-27); 31 states and the capital.
    "mexico": {"path": "north-america/mexico", "parts": [
        ("aguascalientes", "Aguascalientes"), ("baja_california", "Baja California"),
        ("baja_california_sur", "Baja California Sur"), ("campeche", "Campeche"), ("chiapas", "Chiapas"),
        ("chihuahua", "Chihuahua"), ("coahuila", "Coahuila"), ("colima", "Colima"), ("durango", "Durango"),
        ("guanajuato", "Guanajuato"), ("guerrero", "Guerrero"), ("hidalgo", "Hidalgo"), ("jalisco", "Jalisco"),
        ("mexico_city", "Mexico City"),  # verified
        ("michoacan", "Michoacán"), ("morelos", "Morelos"), ("nayarit", "Nayarit"), ("nuevo_leon", "Nuevo León"),
        ("oaxaca", "Oaxaca"), ("puebla", "Puebla"), ("queretaro", "Querétaro"), ("quintana_roo", "Quintana Roo"),
        ("san_luis_potosi", "San Luis Potosí"), ("sinaloa", "Sinaloa"), ("sonora", "Sonora"),
        ("state_of_mexico", "State of Mexico"),  # verified
        ("tabasco", "Tabasco"), ("tamaulipas", "Tamaulipas"), ("tlaxcala", "Tlaxcala"), ("veracruz", "Veracruz"),
        ("yucatan", "Yucatán"), ("zacatecas", "Zacatecas")]},
    # Brazil's Sudeste: 867 MB map + 448 MB routing. São Paulo alone stays big.
    "sudeste": {"path": "south-america/brazil/southeast", "parts": [
        ("sao-paulo", "São Paulo"),  # verified
        ("minas-gerais", "Minas Gerais"), ("rio-de-janeiro", "Rio de Janeiro"),
        ("espirito-santo", "Espírito Santo")]},
    # India's Southern Zone: 613 MB map + 500 MB routing.
    "southern-zone": {"path": "asia/india", "parts": [
        ("andaman_and_nicobar_islands", "Andaman and Nicobar Islands"), ("andhra_pradesh", "Andhra Pradesh"),
        ("karnataka", "Karnataka"), ("kerala", "Kerala"), ("lakshadweep", "Lakshadweep"),
        ("puducherry", "Puducherry"), ("tamil_nadu", "Tamil Nadu"), ("telangana", "Telangana")]},
    # Brazil's Nordeste: 719 MB to download (packs.json, 2026-11-29); its 9 states.
    "nordeste": {"path": "south-america/brazil/northeast", "parts": [
        ("alagoas", "Alagoas"), ("bahia", "Bahia"), ("ceara", "Ceará"), ("maranhao", "Maranhão"),
        ("paraiba", "Paraíba"), ("pernambuco", "Pernambuco"), ("piaui", "Piauí"),
        ("rio-grande-do-norte", "Rio Grande do Norte"), ("sergipe", "Sergipe")]},
    # Brazil's Sul: 609 MB; its 3 states.
    "sul": {"path": "south-america/brazil/south", "parts": [
        ("parana", "Paraná"), ("rio-grande-do-sul", "Rio Grande do Sul"), ("santa-catarina", "Santa Catarina")]},
    # India's Central Zone: 629 MB.
    "central-zone": {"path": "asia/india", "parts": [
        ("chhattisgarh", "Chhattisgarh"), ("madhya_pradesh", "Madhya Pradesh"),
        ("uttar_pradesh", "Uttar Pradesh"), ("uttarakhand", "Uttarakhand")]},
    # India's Northern Zone: 498 MB.
    "northern-zone": {"path": "asia/india", "parts": [
        ("chandigarh", "Chandigarh"), ("haryana", "Haryana"), ("himachal_pradesh", "Himachal Pradesh"),
        ("jammu_and_kashmir", "Jammu and Kashmir"), ("ladakh", "Ladakh"),
        ("national_capital_territory_of_delhi", "Delhi"), ("punjab", "Punjab"), ("rajasthan", "Rajasthan")]},
    # India's Eastern Zone: 429 MB.
    "eastern-zone": {"path": "asia/india", "parts": [
        ("bihar", "Bihar"), ("jharkhand", "Jharkhand"), ("odisha", "Odisha"), ("west_bengal", "West Bengal")]},
    # India's Western Zone: 437 MB. The union territory merged in 2020: its
    # pre-merger extracts (dadra_and_nagar_haveli, daman_and_diu) are still
    # listed on openstreetmap.fr and would overlap it.
    "western-zone": {"path": "asia/india", "parts": [
        ("dadra_and_nagar_haveli_and_daman_and_diu", "Dadra and Nagar Haveli and Daman and Diu"),
        ("goa", "Goa"), ("gujarat", "Gujarat"), ("maharashtra", "Maharashtra")]},
    # Not here: Japan's Kanto and Chubu. openstreetmap.fr has no prefecture
    # extracts or polygons for Japan (polygons/asia/japan/ lists only the 8
    # regions, kanto/ and chubu/ are 404s, checked 2026-11-29): see BORDER_SPLITS.
}

# Geofabrik regions too big for one pack for which no smaller extracts exist
# anywhere: published as parts cut out of the region's own Geofabrik extract
# along boundaries taken from OpenStreetMap itself (admin_level=4 boundary
# relations, or the level the entry names), committed as .poly files under
# infra/regions/borders/ (BORDERS_DIR; ODbL, © OpenStreetMap contributors).
# Each part is a catalog
# region "<region id>-<name>" whose parent is the old region, like an
# OSMFR_SUBSPLITS part, but its source is the parent's extract with CLIP=1
# and OSM_CLIP_POLY = its border: every part's job downloads the parent's
# extract and clip-region.sh cuts the part out of it. All or nothing: with a
# border file missing the region stays whole and `build` warns.
#
# Parts: (name, display name, code, OSM relation id). The code is the
# relation's ISO3166-2 tag, or the tag named by the entry's "code_tag" (its
# relations' admin_level is "admin_level", 4 by default). Codes and ids
# were read from the boundary relations in openstreetmap.fr's extracts
# (asia/japan 2026-11-29, north-america/canada/nunavut 2026-12-06), not
# looked up elsewhere; `borders` refuses a relation whose id differs from the
# table. Regenerate the files with `borders` (infra/README.md, "Region splits"). The parts must cover the region: every
# prefecture Geofabrik puts in it is listed (Chubu without Mie, which
# Geofabrik counts to Kansai).
BORDERS_DIR = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "regions", "borders")
# Coordinates of a border are snapped to this grid (degrees, ~110 m): the
# files stay small, and two prefectures that share a boundary way snap it to
# the same points, so neighbouring parts still meet without a gap.
BORDER_GRID = 0.001
BORDER_SPLITS = {
    # Japan's Kanto: 522 MB to download (packs.json, 2026-11-29).
    "kanto": {"region": "japan-kanto", "parts": [
        ("chiba", "Chiba", "JP-12", 2679957), ("gunma", "Gunma", "JP-10", 1851649),
        ("ibaraki", "Ibaraki", "JP-08", 2682940), ("kanagawa", "Kanagawa", "JP-14", 2689487),
        ("saitama", "Saitama", "JP-11", 1768185), ("tochigi", "Tochigi", "JP-09", 1800742),
        ("tokyo", "Tokyo", "JP-13", 1543125)],
        # Remote islands of Tokyo (Iwo To, Minami-Torishima, Okino-Torishima):
        # their boundary ways are outside openstreetmap.fr's Japan extract the
        # borders come from, so the rings of Kanto's polygon there go to Tokyo.
        "rest": "tokyo"},
    # Japan's Chubu: 491 MB.
    "chubu": {"region": "japan-chubu", "parts": [
        ("aichi", "Aichi", "JP-23", 3560336), ("fukui", "Fukui", "JP-18", 357112),
        ("gifu", "Gifu", "JP-21", 760746), ("ishikawa", "Ishikawa", "JP-17", 3794726),
        ("nagano", "Nagano", "JP-20", 3560284), ("niigata", "Niigata", "JP-15", 3559887),
        ("shizuoka", "Shizuoka", "JP-22", 3793581), ("toyama", "Toyama", "JP-16", 3793529),
        ("yamanashi", "Yamanashi", "JP-19", 3578391)]},
    # Canada's Nunavut: a 2.17 GB extract (Canada is in SPLIT, Nunavut has no
    # Geofabrik sub-regions and openstreetmap.fr only Nunavut itself). Its
    # map was 2.02 GiB in the world rebuild of 2026-12-05 (Actions run
    # 47534443466; 5642 search entries and a 3 MB routing tar), over
    # GitHub's 2 GiB asset limit: two million km² of lakes and coast at high
    # latitude. Split by its three regions (admin_level=5 relations, which
    # carry no ISO 3166-2 code, so they are matched by their wikidata id;
    # ids read from openstreetmap.fr's nunavut extract, 2026-12-06). The
    # islands in Hudson Bay and James Bay belong to Qikiqtaaluk: rings of
    # Nunavut's polygon no border reaches go there.
    "nunavut": {"region": "canada-nunavut", "admin_level": "5", "code_tag": "wikidata", "parts": [
        ("kitikmeot", "Kitikmeot", "Q1457954", 9486614), ("kivalliq", "Kivalliq", "Q1508363", 9489819),
        ("qikiqtaaluk", "Qikiqtaaluk", "Q1421013", 9493166)],
        "rest": "qikiqtaaluk"},
}
# The tags a BORDER_SPLITS part's code may be (the entry's "code_tag",
# ISO3166-2 by default), and the key catalog.json records it under.
BORDER_CODE_TAGS = {"ISO3166-2": "iso3166_2", "wikidata": "wikidata"}


def border_level(split):
    """The admin_level of a BORDER_SPLITS entry's boundary relations (4: states, prefectures)."""
    return split.get("admin_level", "4")


def border_code_tag(split):
    """The tag that identifies a BORDER_SPLITS entry's relations (ISO3166-2 by default)."""
    return split.get("code_tag", "ISO3166-2")


def border_split_key(gid, rid):
    """The BORDER_SPLITS key for a Geofabrik entry: its index id, or the
    entry whose "region" is its region id (the extract's path)."""
    if gid in BORDER_SPLITS:
        return gid
    return next((k for k, v in BORDER_SPLITS.items() if v.get("region") == rid), None)

# Geofabrik groupings the coverage rule may miss, and entries that duplicate
# another one (skipped only when the other one exists).
#   sea: "South-East Asia" (asia/sea, a 1.3 GB extract), an entry without ISO
#   codes in the index, so the coverage rule cannot see what it covers. It is
#   Myanmar, Thailand, Laos, Cambodia, Vietnam, Malaysia-Singapore-Brunei,
#   Indonesia, the Philippines and East Timor together, all of them regions
#   of their own here: in the world rebuild of 2026-12-05 (Actions run
#   47534443466) its extract had 551.7 million nodes against 558.2 million
#   for those extracts together (their polygons overlap at the borders), and
#   its bounding box was exactly the union of theirs. Built whole it was a
#   2.08 GiB map and a 2.07 GiB routing download, over GitHub's asset limit.
GROUPINGS = {"alps", "britain-and-ireland", "dach", "sea", "us-midwest", "us-northeast", "us-pacific", "us-south",
             "us-west"}
DUPLICATE_OF = {"great-britain": "united-kingdom"}

# Uninhabited territories without a road, left out of the catalog (by region
# id). Every pack has routing tiles (packs.json requires a "routing" file and
# the apps download it with every region), and there are none to build here:
# valhalla_build_tiles aborts on an extract with no routable way, and the
# routing check (check-routing.sh) finds no road near any place in the rest.
# Measured in the world rebuild of 2026-12-05 (Actions run 47534443466) and
# in openstreetmap.fr's extracts of that day. Only for places that truly have
# no road: never to hide a region whose build fails for another reason. `build`
# writes them to catalog.json under "left_out"; `plan` names them as such.
NO_ROADS = {
    "australia-ashmore-cartier": "Ashmore and Cartier Islands: uninhabited reefs, no routable way",
    "australia-coral-sea-islands": "Coral Sea Islands: uninhabited apart from the Willis Island weather "
                                   "station; one 5-node track and one footpath there, no road",
    "australia-heard-mcdonald": "Heard Island and McDonald Islands: uninhabited, no routable way",
    "ile-de-clipperton": "Clipperton Island: uninhabited atoll, no routable way",
}

# Countries and territories that drive on the left (ISO 3166-1 alpha-2).
# Each maps to the name Valhalla 3.9's admin rules (lua/admin.lua,
# drive_on_right) know it by: the stand-in country polygon carries this name,
# and a left-hand country under any other name would route on the right.
# CX, CC and NF are not in Valhalla's list; Australia's rules apply there.
# check-routing.sh verifies the side on every build.
LEFT_HAND = {
    "AG": "Antigua and Barbuda", "AI": "Anguilla", "AU": "Australia", "BB": "Barbados",
    "BD": "Bangladesh", "BM": "Bermuda", "BN": "Brunei Darussalam", "BS": "The Bahamas",
    "BT": "Bhutan", "BW": "Botswana", "CC": "Australia", "CK": "Cook Islands", "CX": "Australia",
    "CY": "Cyprus", "DM": "Dominica", "FJ": "Viti", "FK": "Falkland Islands", "GB": "United Kingdom",
    "GD": "Grenada", "GG": "Guernsey", "GY": "Guyana", "HK": "Hong Kong", "ID": "Indonesia",
    "IE": "Ireland", "IM": "Isle of Man", "IN": "India", "JE": "Jersey", "JM": "Jamaica",
    "JP": "Japan", "KE": "Kenya", "KI": "Kiribati", "KN": "Saint Kitts and Nevis",
    "KY": "Cayman Islands", "LC": "Saint Lucia", "LK": "Sri Lanka", "LS": "Lesotho",
    "MO": "Macao", "MS": "Montserrat", "MT": "Malta", "MU": "Mauritius", "MV": "Maldives",
    "MW": "Malawi", "MY": "Malaysia", "MZ": "Moçambique", "NA": "Namibia", "NF": "Australia",
    "NP": "Nepal", "NR": "Naoero", "NU": "Niue", "NZ": "New Zealand", "PG": "Papua Niugini",
    "PK": "Pakistan", "PN": "Pitcairn Islands", "SB": "Solomon Islands", "SC": "Sesel",
    "SG": "Singapore", "SH": "Saint Helena, Ascension and Tristan da Cunha", "SR": "Suriname",
    "SZ": "Swatini", "TC": "Turks and Caicos Islands", "TH": "Thailand", "TK": "Tokelau",
    "TL": "East Timor", "TO": "Tonga", "TT": "Trinidad and Tobago", "TV": "Tuvalu",
    "TZ": "Tanzania", "UG": "Uganda", "VC": "Saint Vincent and the Grenadines",
    "VG": "British Virgin Islands", "VI": "United States Virgin Islands", "WS": "Samoa",
    "ZA": "South Africa", "ZM": "Zambia", "ZW": "Zimbabwe",
}
# Right-hand countries whose Valhalla name matters: per-country access rules
# (US, Russia, Türkiye, …), named intersections (Japan above, the Koreas,
# Nicaragua). France: Valhalla drops an admin_level 2 boundary named "France"
# (it expects "Metropolitan France" at level 3), so the stand-in uses another
# name. Somalia: Valhalla lists "Soomaaliya" as left-hand; traffic there keeps
# to the right, so the English name is used.
VALHALLA_NAMES = {
    **LEFT_HAND,
    "AT": "Austria", "BE": "Belgium", "BR": "Brazil", "BY": "Belarus", "CH": "Switzerland",
    "CN": "China", "DE": "Germany", "DK": "Denmark", "ES": "Spain", "FI": "Finland",
    "FR": "Metropolitan France", "GR": "Greece", "HU": "Hungary", "IS": "Iceland", "IT": "Italy",
    "KP": "North Korea", "KR": "South Korea", "NI": "Nicaragua", "NL": "Netherlands", "NO": "Norway",
    "OM": "Oman", "PH": "Philippines", "PL": "Poland", "RO": "Romania", "RU": "Russia",
    "SE": "Sweden", "SK": "Slovakia", "SO": "Somalia", "TR": "Türkiye", "US": "United States",
}
# English display names where Geofabrik's entry name is not the country's.
DISPLAY_NAMES = {
    "GB": "United Kingdom", "US": "United States", "RU": "Russia", "CN": "China",
    "HK": "Hong Kong", "MO": "Macao", "KR": "South Korea", "KP": "North Korea",
}

# Local languages kept in the map tiles next to English (name:xx); countries
# not listed get "en" only. A few per country at most: every language adds to
# the tiles.
LANGUAGES = {code: langs.split(",") for code, langs in (item.split(":") for item in """
AD:ca AE:ar AF:fa,ps AL:sq AM:hy AO:pt AR:es AT:de AZ:az BA:bs,hr,sr BD:bn BE:nl,fr,de BG:bg
BH:ar BI:fr,rn BJ:fr BN:ms BO:es BR:pt BT:dz BY:be,ru CD:fr CF:fr CG:fr CH:de,fr,it CI:fr CL:es
CM:fr CN:zh CO:es CR:es CU:es CV:pt CY:el,tr CZ:cs DE:de DJ:fr,ar DK:da DO:es DZ:ar,fr EC:es
EE:et EG:ar EH:ar ER:ti,ar ES:es,ca,eu,gl ET:am FI:fi,sv FO:fo FR:fr GA:fr GE:ka GF:fr GL:kl
GN:fr GP:fr GQ:es,fr GR:el GT:es GW:pt HK:zh HN:es HR:hr HT:fr,ht HU:hu ID:id IL:he,ar IQ:ar,ku
IR:fa IS:is IT:it JO:ar JP:ja KG:ky,ru KH:km KM:fr,ar KP:ko KR:ko KW:ar KZ:kk,ru LA:lo LB:ar,fr
LI:de LK:si,ta LT:lt LU:lb,fr,de LV:lv LY:ar MA:ar,fr MC:fr MD:ro ME:sr MG:mg,fr MK:mk ML:fr
MM:my MN:mn MO:zh,pt MQ:fr MR:ar MX:es MY:ms MZ:pt NC:fr NE:fr NI:es NL:nl NO:nb,no NP:ne
OM:ar PA:es PE:es PF:fr PH:tl PK:ur PL:pl PS:ar PT:pt PY:es,gn QA:ar RE:fr RO:ro RS:sr RU:ru
RW:rw,fr SA:ar SD:ar SE:sv SI:sl SK:sk SM:it SN:fr SO:so,ar SR:nl SS:ar ST:pt SV:es SY:ar
TD:fr,ar TG:fr TH:th TJ:tg TL:pt TM:tk TN:ar,fr TR:tr TW:zh TZ:sw UA:uk UY:es UZ:uz VA:it
VE:es VN:vi YE:ar YT:fr KE:sw TO:to WS:sm UG:sw CA:fr IN:hi BD:bn PK:ur""".split())}
MAX_LANGUAGES = 4  # including English


# --- helpers ---------------------------------------------------------------

def slug(text):
    s = re.sub(r"[^a-z0-9]+", "-", text.lower()).strip("-")
    return s


def repeated_tail(rid):
    """The segment group an id ends with twice ("kenya" for kenya-kenya,
    "southern-zone" for india-southern-zone-southern-zone), or None."""
    m = REPEATED_TAIL_RE.search(rid or "")
    return m.group(1) if m else None


def id_problem(rid):
    """Why an id cannot be a region id, or None."""
    if not ID_RE.match(rid or ""):
        return f"{rid}: not a valid region id"
    tail = repeated_tail(rid)
    if tail:
        return (f"{rid}: the id ends with '{tail}' twice (a path joined onto an id that already ends "
                "with it); refusing to build or publish it")
    return None


def load_json(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def write_json(path, obj, indent=1):
    tmp = path + ".part"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(obj, f, ensure_ascii=False, indent=indent)
        f.write("\n")
    os.replace(tmp, path)


def shell_quote(value):
    """A double-quoted bash string (profiles are sourced by bash)."""
    return '"' + re.sub(r'([\\"$`])', r"\\\1", str(value)) + '"'


def read_profile(path):
    """KEY="value" lines of a region profile (hand-written profiles are simple
    assignments; this reads the ones the plan needs without running bash)."""
    out = {}
    with open(path, encoding="utf-8") as f:
        for line in f:
            m = re.match(r'^\s*([A-Z_][A-Z0-9_]*)=(?:"((?:[^"\\]|\\.)*)"|\'([^\']*)\'|(\S*))\s*(?:#.*)?$', line)
            if m:
                val = m.group(2) if m.group(2) is not None else (m.group(3) if m.group(3) is not None else m.group(4))
                out[m.group(1)] = re.sub(r"\\(.)", r"\1", val) if m.group(2) is not None else val
    return out


def source_path(url):
    """download.geofabrik.de/europe/germany/bayern-latest.osm.pbf -> europe/germany/bayern."""
    path = urllib.parse.urlparse(url).path.strip("/")
    for suffix in ("-latest.osm.pbf", ".osm.pbf"):
        if path.endswith(suffix):
            path = path[: -len(suffix)]
            break
    if path.startswith("extracts/"):  # openstreetmap.fr
        path = path[len("extracts/"):]
    return path


# --- bounding boxes --------------------------------------------------------

def bbox_of_points(lons, lats):
    """[w, s, e, n] of points on the globe, and whether the smallest interval
    of longitudes covering them crosses the antimeridian. A wrapped extent
    keeps the side with more points (pack boxes cannot wrap)."""
    if not lons:
        return None, False
    xs = sorted(set(lons))
    # Largest gap between consecutive longitudes, the wrap-around gap included.
    gap, start = xs[0] + 360 - xs[-1], 0
    for i in range(1, len(xs)):
        if xs[i] - xs[i - 1] > gap:
            gap, start = xs[i] - xs[i - 1], i
    s, n = min(lats), max(lats)
    if gap < 90:  # points all around the globe (Antarctica): the full width
        return [-180.0, s, 180.0, n], False
    if start == 0:  # the largest gap is the one across ±180: no wrap
        return [xs[0], s, xs[-1], n], False
    east = [(x, y) for x, y in zip(lons, lats) if x >= xs[start]]   # w .. 180
    west = [(x, y) for x, y in zip(lons, lats) if x < xs[start]]    # -180 .. e
    keep = east if len(east) >= len(west) else west
    ks = [p[0] for p in keep]
    kl = [p[1] for p in keep]
    return [min(ks), min(kl), max(ks), max(kl)], True


def geometry_points(geom):
    lons, lats = [], []

    def walk(c):
        if isinstance(c, (list, tuple)) and len(c) >= 2 and all(isinstance(v, (int, float)) for v in c[:2]):
            lons.append(float(c[0]))
            lats.append(float(c[1]))
        elif isinstance(c, (list, tuple)):
            for x in c:
                walk(x)

    if geom and geom.get("type") in ("Polygon", "MultiPolygon"):
        walk(geom.get("coordinates"))
    return lons, lats


def poly_points(text):
    """Points of an Osmosis .poly file (outer and hole rings alike)."""
    lons, lats = [], []
    for line in text.splitlines():
        parts = line.split()
        if len(parts) >= 2:
            try:
                x, y = float(parts[0]), float(parts[1])
            except ValueError:
                continue
            lons.append(x)
            lats.append(y)
    return lons, lats


def round_bbox(b):
    """Outward to 0.01° (~1 km): stable across small boundary edits."""
    w, s, e, n = b
    r = lambda v, f: round(f(round(v * 100, 6)) / 100, 2)  # noqa: E731
    return [max(-180.0, r(w, math.floor)), max(-90.0, r(s, math.floor)),
            min(180.0, r(e, math.ceil)), min(90.0, r(n, math.ceil))]


# --- polygons ----------------------------------------------------------------

def poly_rings(text):
    """Rings of an Osmosis .poly file: [(is_hole, [(lon, lat), …]), …]."""
    rings, cur, hole = [], None, False
    lines = [line.strip() for line in text.splitlines()]
    for line in lines[1:]:  # the first line is the polygon's name
        if not line:
            continue
        if cur is None:
            if line == "END":
                break
            cur, hole = [], line.startswith("!")
            continue
        if line == "END":
            if len(cur) >= 3:
                rings.append((hole, cur))
            cur = None
            continue
        parts = line.split()
        try:
            cur.append((float(parts[0]), float(parts[1])))
        except (IndexError, ValueError):
            raise ValueError(f"not a .poly coordinate line: {line!r}") from None
    return rings


def geometry_rings(geom):
    """Rings of a GeoJSON Polygon or MultiPolygon, as poly_rings returns them."""
    if not geom or geom.get("type") not in ("Polygon", "MultiPolygon"):
        return []
    polys = geom["coordinates"] if geom["type"] == "MultiPolygon" else [geom["coordinates"]]
    rings = []
    for poly in polys:
        for i, ring in enumerate(poly):
            pts = [(float(c[0]), float(c[1])) for c in ring]
            if len(pts) >= 3:
                rings.append((i > 0, pts))
    return rings


def poly_text(name, rings, compact=False):
    """An Osmosis .poly file (osmium extract --polygon reads it). compact:
    coordinates without trailing zeros (snapped borders)."""
    def num(v):
        s = f"{v:.7f}"
        return (s.rstrip("0").rstrip(".") or "0") if compact else s

    out = [name]
    for i, (hole, pts) in enumerate(rings, 1):
        out.append(("!" if hole else "") + str(i))
        out += [f"\t{num(x)}\t{num(y)}" for x, y in pts]
        out.append("END")
    out.append("END")
    return "\n".join(out) + "\n"


# --- borders from OpenStreetMap boundary relations ---------------------------

def _opl_unescape(text):
    """OPL escapes: %<hex>% is one character."""
    return re.sub(r"%([0-9a-fA-F]+)%", lambda m: chr(int(m.group(1), 16)), text)


def read_opl(lines, relation_ids=None):
    """Nodes {id: (lon, lat)}, ways {id: [node ids]} and relations
    {id: {"tags": {…}, "members": [(type, id, role), …]}} of an OPL file
    (`osmium cat -f opl`). Only the relations in relation_ids when given."""
    nodes, ways, rels = {}, {}, {}
    for line in lines:
        if not line or line[0] not in "nwr":
            continue
        fields = line.rstrip("\n").split(" ")
        kind, oid = fields[0][0], int(fields[0][1:])
        rest = {f[0]: f[1:] for f in fields[1:] if f}
        if kind == "n":
            if rest.get("x") and rest.get("y"):
                nodes[oid] = (float(rest["x"]), float(rest["y"]))
        elif kind == "w":
            refs = []
            for ref in filter(None, rest.get("N", "").split(",")):
                m = re.match(r"^n(\d+)(?:x(-?[\d.]+)y(-?[\d.]+))?$", ref)
                if not m:
                    raise ValueError(f"not an OPL node reference: {ref!r}")
                refs.append(int(m.group(1)))
                if m.group(2):  # osmium add-locations-to-ways
                    nodes[int(m.group(1))] = (float(m.group(2)), float(m.group(3)))
            ways[oid] = refs
        elif relation_ids is None or oid in relation_ids:
            tags = {}
            for kv in filter(None, rest.get("T", "").split(",")):
                k, _, v = kv.partition("=")
                tags[_opl_unescape(k)] = _opl_unescape(v)
            members = []
            for m in filter(None, rest.get("M", "").split(",")):
                ref, _, role = m.partition("@")
                members.append((ref[0], int(ref[1:]), _opl_unescape(role)))
            rels[oid] = {"tags": tags, "members": members}
    return nodes, ways, rels


def relation_rings(rel, nodes, ways):
    """Rings of a boundary relation, as poly_rings returns them, joined from
    its outer and inner member ways. A ring that does not close (member ways
    or nodes missing from the extract) is left out and reported: (rings,
    [descriptions of what was left out])."""
    rings, skipped = [], []
    for hole in (False, True):
        roles = ("inner",) if hole else ("outer", "")
        chains, missing = [], []
        for kind, wid, role in rel["members"]:
            if kind != "w" or role not in roles:
                continue
            refs = ways.get(wid)
            if not refs or any(n not in nodes for n in refs):
                missing.append(wid)
            elif len(refs) >= 2:
                chains.append(list(refs))
        if missing:
            skipped.append(f"{len(missing)} {'inner' if hole else 'outer'} way(s) not in the extract "
                           f"(e.g. w{missing[0]})")
        # Join ways that share end nodes into rings.
        by_end = {}
        for i, c in enumerate(chains):
            by_end.setdefault(c[0], []).append(i)
            by_end.setdefault(c[-1], []).append(i)
        used = [False] * len(chains)
        for i, c in enumerate(chains):
            if used[i]:
                continue
            used[i] = True
            ring = list(c)
            while ring[0] != ring[-1]:
                nxt = next((j for j in by_end.get(ring[-1], ()) if not used[j]), None)
                if nxt is None:
                    break
                used[nxt] = True
                part = chains[nxt] if chains[nxt][0] == ring[-1] else chains[nxt][::-1]
                ring += part[1:]
            if ring[0] != ring[-1] or len(ring) < 4:
                skipped.append(f"an open {'inner' if hole else 'outer'} chain of {len(ring)} nodes "
                               f"(n{ring[0]} … n{ring[-1]})")
                continue
            rings.append((hole, [nodes[n] for n in ring[:-1]]))
    return rings, skipped


def snap_ring(pts, grid):
    """A ring's points on a grid of `grid` degrees: repeated points and
    there-and-back spikes dropped. None when fewer than 3 points remain."""
    out = []
    for x, y in pts:
        p = (round(round(x / grid) * grid, 7), round(round(y / grid) * grid, 7))
        if out and out[-1] == p:
            continue
        if len(out) >= 2 and out[-2] == p:
            out.pop()
            continue
        out.append(p)
    while len(out) >= 2 and out[0] == out[-1]:
        out.pop()
    return out if len(out) >= 3 else None


def border_rings(rel, nodes, ways, grid=BORDER_GRID):
    """The rings of a boundary relation snapped to the grid (a ring that would
    collapse, a tiny islet, keeps its own points), and what was left out."""
    rings, skipped = relation_rings(rel, nodes, ways)
    out = []
    for hole, pts in rings:
        snapped = snap_ring(pts, grid) if grid else pts
        out.append((hole, snapped or pts))
    return out, skipped


def border_name(region_id, name, iso, relation_id):
    """The first line of a border .poly file: where the boundary came from."""
    return (f"{region_id}: {name} ({iso}), OpenStreetMap relation {relation_id}; "
            "(c) OpenStreetMap contributors, ODbL 1.0")


KM_PER_DEG_LAT = 110.574
KM_PER_DEG_LON = 111.320


class Area:
    """Polygon rings with their edges binned by latitude, for fast
    point-in-polygon tests and distances to the boundary."""
    BAND = 0.1  # degrees of latitude per bin

    def __init__(self, rings):
        self.holes = [hole for hole, _pts in rings]
        self.bands = {}
        for ri, (_hole, pts) in enumerate(rings):
            for a, b in zip(pts, pts[1:] + pts[:1]):
                if a == b:
                    continue
                for k in range(math.floor(min(a[1], b[1]) / self.BAND), math.floor(max(a[1], b[1]) / self.BAND) + 1):
                    self.bands.setdefault(k, []).append((ri, a, b))

    def inside(self, x, y):
        odd = {}
        for ri, (ax, ay), (bx, by) in self.bands.get(math.floor(y / self.BAND), ()):
            if (ay > y) != (by > y) and ax + (y - ay) * (bx - ax) / (by - ay) > x:
                odd[ri] = not odd.get(ri, False)
        return (any(v and not self.holes[ri] for ri, v in odd.items())
                and not any(v and self.holes[ri] for ri, v in odd.items()))

    def distance_km(self, x, y, limit_km):
        """Distance from (x, y) to the nearest edge, or inf beyond limit_km."""
        kx = KM_PER_DEG_LON * math.cos(math.radians(y))
        reach = limit_km / KM_PER_DEG_LAT
        best = math.inf
        for k in range(math.floor((y - reach) / self.BAND), math.floor((y + reach) / self.BAND) + 1):
            for _ri, (ax, ay), (bx, by) in self.bands.get(k, ()):
                # Local plane in km around (x, y).
                px, py = (ax - x) * kx, (ay - y) * KM_PER_DEG_LAT
                qx, qy = (bx - x) * kx, (by - y) * KM_PER_DEG_LAT
                dx, dy = qx - px, qy - py
                t = 0.0 if dx == dy == 0 else max(0.0, min(1.0, -(px * dx + py * dy) / (dx * dx + dy * dy)))
                d = math.hypot(px + t * dx, py + t * dy)
                if d < best:
                    best = d
        return best if best <= limit_km else math.inf


def boundary_points(rings, step=0.05):
    """Points along the outer rings, at most `step` degrees apart."""
    out = []
    for hole, pts in rings:
        if hole:
            continue
        for (x0, y0), (x1, y1) in zip(pts, pts[1:] + pts[:1]):
            n = max(1, math.ceil(max(abs(x1 - x0), abs(y1 - y0)) / step))
            out += [(x0 + (x1 - x0) * i / n, y0 + (y1 - y0) * i / n) for i in range(n)]
    return out


def containment(region_rings, extract_rings, tolerance_km=CONTAIN_TOLERANCE_KM, max_outside_fraction=0.0):
    """(contained, points checked, points outside by more than the tolerance,
    worst distance outside in km, an example point) for a region polygon and
    the polygons of one or several extracts merged together.

    A region's Geofabrik polygon often runs out over open water (India's
    Eastern Zone reaches 100 km into the Bay of Bengal) where no country's
    extract has anything to offer: up to `max_outside_fraction` of the
    boundary points may lie further than the tolerance outside. Anything
    larger means a real part of the region is missing."""
    areas = [Area(r) for r in extract_rings]
    points = boundary_points(region_rings)
    bad, worst, example = 0, 0.0, None
    for x, y in points:
        if any(a.inside(x, y) for a in areas):
            continue
        d = min(a.distance_km(x, y, max(tolerance_km, 1.0) * 20) for a in areas)
        if d > tolerance_km:
            bad += 1
            if d > worst or example is None:
                worst, example = d, (round(x, 4), round(y, 4))
    ok = bool(points) and (bad == 0 or bad <= max_outside_fraction * len(points))
    return ok, len(points), bad, worst, example


# --- the catalog ------------------------------------------------------------

class Index:
    def __init__(self, data):
        feats = data.get("features") if isinstance(data, dict) else None
        if not isinstance(feats, list):
            raise ValueError("not a Geofabrik index (no features)")
        self.entries = {}
        self.order = []
        for f in feats:
            p = (f or {}).get("properties") or {}
            gid = p.get("id")
            if not gid or not (p.get("urls") or {}).get("pbf"):
                continue
            self.entries[gid] = {"props": p, "geometry": f.get("geometry")}
            self.order.append(gid)
        self.children = {}
        for gid in self.order:
            parent = self.entries[gid]["props"].get("parent")
            if parent in self.entries:
                self.children.setdefault(parent, []).append(gid)

    def props(self, gid):
        return self.entries[gid]["props"]

    def codes(self, gid):
        return [c.upper() for c in self.props(gid).get("iso3166-1:alpha2") or []]

    def codes2(self, gid):
        return [c.upper() for c in self.props(gid).get("iso3166-2") or []]

    def ancestors(self, gid):
        chain = []
        p = self.props(gid).get("parent")
        while p in self.entries and p not in chain:
            chain.append(p)
            p = self.props(p).get("parent")
        return chain[::-1]  # top-level first

    def is_continent(self, gid):
        return not self.props(gid).get("parent") and not self.codes(gid)

    def is_grouping(self, gid):
        # GROUPINGS names the index id or the region id (the extract's path:
        # asia/sea/sea-latest.osm.pbf is "sea" whatever the index calls it).
        if gid in GROUPINGS or (self.props(gid).get("parent") and geofabrik_id(self, gid)[0] in GROUPINGS):
            return True
        dup = DUPLICATE_OF.get(gid)
        if dup and dup in self.entries:
            return True
        for codes_of in (self.codes, self.codes2):
            mine = codes_of(gid)
            if len(mine) < 2:
                continue
            covered = all(any(other != gid and c in codes_of(other) and len(codes_of(other)) < len(mine)
                              for other in self.order) for c in mine)
            if covered:
                return True
        return False


def rings_area(rings):
    """Area of polygon rings (outer minus holes) in square degrees of
    longitude scaled by the cosine of the latitude: only for comparing."""
    total = 0.0
    for hole, pts in rings:
        k = math.cos(math.radians(sum(y for _x, y in pts) / len(pts)))
        a = abs(sum(x0 * y1 - x1 * y0 for (x0, y0), (x1, y1) in zip(pts, pts[1:] + pts[:1]))) / 2 * k
        total += -a if hole else a
    return total


def entry_rings(index, gid, polys_dir=None):
    """An index entry's boundary polygon: its geometry, or polys/<region id>.poly."""
    cache = index.__dict__.setdefault("_rings", {})
    if gid not in cache:
        rings = geometry_rings(index.entries[gid]["geometry"])
        if not rings and polys_dir:
            pf = os.path.join(polys_dir, geofabrik_id(index, gid)[0] + ".poly")
            if os.path.isfile(pf):
                with open(pf, encoding="utf-8") as f:
                    rings = poly_rings(f.read())
        cache[gid] = rings
    return cache[gid]


# aggregate_cover: share of an entry's area that must lie in smaller extracts.
AGGREGATE_COVERED = 0.95


def aggregate_cover(index, gid, polys_dir=None, grid=30):
    """The smaller index entries that together cover an entry's area, when it
    is an aggregate of them, else []. For entries without ISO codes, which
    the coverage rule (Index.is_grouping) cannot judge: Geofabrik's
    South-East Asia is all of Thailand, Vietnam, Indonesia… An entry inside a
    larger one (the Azores in Portugal) is no aggregate: only entries smaller
    than it count, and at least two of them. Points on a grid over the entry's
    box that fall inside it are tested; AGGREGATE_COVERED of them must lie in
    one of the smaller entries."""
    own = entry_rings(index, gid, polys_dir)
    if not own:
        return []
    own_area = rings_area(own)
    outer = [p for hole, pts in own if not hole for p in pts]
    w, s = min(x for x, _y in outer), min(y for _x, y in outer)
    e, n = max(x for x, _y in outer), max(y for _x, y in outer)
    area = Area(own)
    points = [(w + (e - w) * (i + 0.5) / grid, s + (n - s) * (j + 0.5) / grid)
              for i in range(grid) for j in range(grid)]
    points = [p for p in points if area.inside(*p)]
    if not points:
        return []
    skip = {gid, *index.ancestors(gid)}
    others = []
    for g in index.order:
        if g in skip or index.is_continent(g) or index.is_grouping(g) or gid in index.ancestors(g):
            continue
        rings = entry_rings(index, g, polys_dir)
        pts = [p for hole, ring in rings if not hole for p in ring]
        if not pts or max(x for x, _y in pts) < w or min(x for x, _y in pts) > e \
                or max(y for _x, y in pts) < s or min(y for _x, y in pts) > n:
            continue
        if rings_area(rings) < own_area:
            others.append((g, Area(rings)))
    hits, covered = set(), 0
    for x, y in points:
        inside = [g for g, a in others if a.inside(x, y)]
        if inside:
            covered += 1
            hits.update(inside)
    # The outermost entries only (a country, not also its states).
    top = sorted(g for g in hits if not any(a in hits for a in index.ancestors(g)))
    return top if covered >= AGGREGATE_COVERED * len(points) and len(top) >= 2 else []


def leaves(index, gid):
    """The catalog regions an index entry stands for."""
    kids = [k for k in index.children.get(gid, []) if not index.is_grouping(k)]
    if gid in OSMFR_SPLITS:
        return [("osmfr", gid, part) for part in OSMFR_SPLITS[gid]["parts"]]
    if index.is_continent(gid) and kids:
        return [leaf for k in kids for leaf in leaves(index, k)]
    if gid in SPLIT and kids:
        return [leaf for k in kids for leaf in leaves(index, k)]
    return [("geofabrik", gid, None)]


def country_codes(index, gid):
    for g in [gid] + index.ancestors(gid)[::-1]:
        if index.codes(g):
            return index.codes(g)
    return []


def driving_side(codes):
    sides = {"left" if c in LEFT_HAND else "right" for c in codes}
    return sides.pop() if len(sides) == 1 else ""


def languages(codes):
    out = ["en"]
    for c in codes:
        for lang in LANGUAGES.get(c, []):
            if lang not in out:
                out.append(lang)
    return ",".join(out[:MAX_LANGUAGES])


def load_osmfr_table(path=None):
    """The fallback table, with "paths": the set of openstreetmap.fr extracts
    in osmfr-paths.txt next to it (from openstreetmap.fr's directory listings)."""
    path = path or OSMFR_TABLE
    table = load_json(path)
    for key in ("countries", "absent", "regions", "prefixes"):
        if not isinstance(table.get(key), dict):
            raise ValueError(f"{path}: no '{key}' object")
    both = sorted(set(table["countries"]) & set(table["absent"]))
    if both:
        raise ValueError(f"{path}: {' '.join(both)} both in 'countries' and 'absent'")
    with open(os.path.join(os.path.dirname(os.path.abspath(path)), "osmfr-paths.txt"), encoding="utf-8") as f:
        table["paths"] = {l.strip() for l in f if l.strip() and not l.startswith("#")}
    return table


def merged(paths):
    """A set of extracts merged together, in order, without repeats or paths
    inside another of the set (several countries falling back to one continent)."""
    out = []
    for p in paths:
        if p not in out:
            out.append(p)
    return [p for p in out if not any(p.startswith(q + "/") for q in out)]


def osmfr_country(codes, table):
    """The country-level candidate of a region: the extracts of all its codes,
    merged. None when a code is missing from the table or marked absent."""
    if not codes or any(c not in table["countries"] for c in codes):
        return None
    return merged([p for c in codes for p in table["countries"][c].split()])


def osmfr_candidates(r, table):
    """openstreetmap.fr extracts that may contain a Geofabrik region, smallest
    first: each a list of paths merged together. The country level (the
    extracts of every ISO code of the region) comes last and is always there
    when every code is in the table's countries. Also returns the codes the
    table lacks (in neither 'countries' nor 'absent')."""
    alts = [alt.split() for alt in table["regions"].get(r["id"], [])]
    path = r["source"]["path"]
    for gf, frs in sorted(table["prefixes"].items(), key=lambda kv: -len(kv[0])):
        if not (path + "/").startswith(gf):
            continue
        rest = path[len(gf):].split("/") if len(path) > len(gf) else []
        for fr in frs:
            if not fr.endswith("/"):
                alts.append([fr])
                continue
            # A directory: the region's own path under it, then each shorter
            # one, then the directory's own extract; only those listed.
            for k in range(len(rest), -1, -1):
                for name in dict.fromkeys(["/".join(rest[:k]).replace("-", "_"), "/".join(rest[:k])]):
                    cand = (fr + name).rstrip("/")
                    if cand in table["paths"]:
                        alts.append([cand])
        break
    missing = [c for c in r["countries"] if c not in table["countries"] and c not in table["absent"]]
    country = osmfr_country(r["countries"], table)
    out = []
    for alt in alts:
        if alt and alt not in out and alt != country:
            out.append(alt)
    if country:
        out.append(country)
    return out, missing


def region_rings(index, r, polys_dir):
    """The boundary polygon of a Geofabrik region: the index geometry, or its
    .poly file (the same source as its bbox)."""
    if r.get("_rings"):  # a BORDER_SPLITS part: its border
        return r["_rings"]
    rings = geometry_rings(index.entries[r["source"]["id"]]["geometry"])
    if not rings and polys_dir:
        pf = os.path.join(polys_dir, r["id"] + ".poly")
        if os.path.isfile(pf):
            with open(pf, encoding="utf-8") as f:
                rings = poly_rings(f.read())
    return rings


def fallback(r, osmfr_table, problems):
    """Set where a Geofabrik region falls back to when its extract cannot be
    downloaded: the first openstreetmap.fr candidate whose polygon contains
    the region's (checked when it is used), cut along the region's polygon.
    A code the table marks absent (openstreetmap.fr has no extract for it, or
    only one too big to download) is known: no warning, no country level."""
    cands, missing = osmfr_candidates(r, osmfr_table)
    if missing:
        problems.append(f"{r['id']}: no openstreetmap.fr extract for {' '.join(missing)} in "
                        "infra/regions/osmfr-catalog.json (no download fallback)")
    elif not cands and not r["countries"]:
        problems.append(f"{r['id']}: no openstreetmap.fr fallback (no country code)")
    # The country-level extract (every ISO code of the region): by Geofabrik's own tree
    # the region lies inside its country, so its containment check is the loose one.
    country = osmfr_country(r["countries"], osmfr_table)
    r["fallback"] = {"provider": "openstreetmap.fr", "candidates": cands, "country": country,
                     "poly": f"polys/{r['id']}.poly"} if cands else None


def build_catalog(index, polys_dir=None, sizes=None, reserved=(), strict=False, osmfr_table=None,
                  borders_dir=BORDERS_DIR):
    if osmfr_table is None:
        osmfr_table = load_osmfr_table()
    regions, problems = [], []
    tops = [g for g in index.order if not index.props(g).get("parent")]
    for top in tops:
        if index.is_grouping(top):
            continue
        continent = TOP_LEVEL_CONTINENT.get(top, slug(top))
        for provider, gid, part in leaves(index, top):
            try:
                r = osmfr_region(index, gid, part, continent) if provider == "osmfr" else \
                    geofabrik_region(index, gid, continent, polys_dir)
            except ValueError as e:
                problems.append(str(e))
                continue
            if provider == "osmfr":
                # Its extract's polygon (`polys`), when there: OSM_CLIP_POLY.
                r["_rings"] = read_rings(polys_dir, r["id"])
            if provider == "geofabrik" and gid in OSMFR_SUBSPLITS:
                parts, missing = subsplit_regions(r, gid, polys_dir)
                if parts:
                    for part in parts:
                        if sizes and part["source"]["url"] in sizes:
                            part["source"]["bytes"] = sizes[part["source"]["url"]]
                    regions += parts
                    continue
                problems.append(f"{r['id']}: not split into its {len(OSMFR_SUBSPLITS[gid]['parts'])} openstreetmap.fr "
                                f"parts, no boundary polygon for {', '.join(missing)} in --polys (run `polys`); "
                                "kept whole")
            if sizes and r["source"]["url"] in sizes:
                r["source"]["bytes"] = sizes[r["source"]["url"]]
            if provider == "geofabrik" and not r["countries"]:
                cover = aggregate_cover(index, gid, polys_dir)
                if cover:
                    ids = [geofabrik_id(index, g)[0] for g in cover]
                    problems.append(f"{r['id']}: no ISO code in the index, and its area lies in {len(ids)} smaller "
                                    f"extracts ({' '.join(ids)}) that are regions too: one of Geofabrik's groupings? "
                                    "Built, it repeats their data; list it in GROUPINGS in world_catalog.py")
            parts = None
            bkey = border_split_key(gid, r["id"]) if provider == "geofabrik" else None
            if bkey and borders_dir:
                # Its parts and their problems, or None and the parts without a border.
                try:
                    parts, more = border_regions(r, bkey, borders_dir, region_rings(index, r, polys_dir))
                except ValueError as e:
                    parts, more = None, []
                    problems.append(str(e))
                if parts:
                    problems += more
                elif more:
                    problems.append(f"{r['id']}: not split into its {len(BORDER_SPLITS[bkey]['parts'])} parts, "
                                    f"no border for {', '.join(more)} in {borders_dir} (see `borders`); kept whole")
            for part in parts or [r]:
                if provider == "geofabrik":
                    fallback(part, osmfr_table, problems)
                else:
                    part["fallback"] = None  # the region's own extract is on openstreetmap.fr already
                regions.append(part)
    seen = {}
    for r in regions:
        bad = id_problem(r["id"])
        if bad:
            problems.append(f"{bad} (source {r['source']['url']})")
        if r["id"] in seen:
            problems.append(f"{r['id']}: duplicate id ({seen[r['id']]} and {r['source']['url']})")
        if r["id"] in reserved:
            problems.append(f"{r['id']}: clashes with a hand-written profile in infra/regions/")
        seen[r["id"]] = r["source"]["url"]
    per_release = {}
    for r in regions:
        per_release[r["release"]] = per_release.get(r["release"], 0) + 1
    for rel, n in sorted(per_release.items()):
        if n > MAX_REGIONS_PER_RELEASE:
            problems.append(f"release {rel}: {n} regions, more than {MAX_REGIONS_PER_RELEASE} "
                            f"({MAX_ASSETS_PER_RELEASE} assets / {ASSETS_PER_REGION} per region)")
        elif n > COMFORTABLE_REGIONS_PER_RELEASE:
            # Not fatal (no "release" in the text): uploads past the limit fail and keep the old files.
            problems.append(f"{rel}: {n} regions, more than {COMFORTABLE_REGIONS_PER_RELEASE}; with "
                            f"{BUILDS_PER_RELEASE} builds of each kept while a rebuild is published it can pass "
                            f"GitHub's {MAX_ASSETS_PER_RELEASE}-asset limit: split it")
    fatal = [p for p in problems if strict or "duplicate" in p or "clashes" in p or "release" in p
             or "valid region id" in p or "twice" in p]
    regions.sort(key=lambda r: r["id"])
    return regions, problems, fatal


def leave_out_roadless(regions, no_roads=None):
    """The regions without those in NO_ROADS, and those as [{"id", "name", "reason"}]."""
    no_roads = NO_ROADS if no_roads is None else no_roads
    kept = [r for r in regions if r["id"] not in no_roads]
    left = [{"id": r["id"], "name": r["name"], "reason": no_roads[r["id"]]} for r in regions if r["id"] in no_roads]
    return kept, left


def geofabrik_id(index, gid):
    """Region id from the extract's path, without the continent:
    europe/germany/bayern -> germany-bayern; russia/ural-fed-district ->
    russia-ural-fed-district (Russia is a top-level country on Geofabrik).
    A segment that only repeats the start of the next one is dropped from the
    id: us/us-virgin-islands -> us-virgin-islands, not us-us-virgin-islands.
    The returned segments stay the full path (the parent id is built from them)."""
    segs = source_path(index.props(gid)["urls"]["pbf"]).split("/")
    anc = index.ancestors(gid)
    top = anc[0] if anc else gid
    if index.is_continent(top) and len(segs) > 1:
        segs = segs[1:]
    # A segment equal to the next one is a directory named like its file
    # (".../kenya/kenya-latest.osm.pbf"): keep it once. The doubled ids of a
    # cancelled run (kenya-kenya, india-southern-zone-southern-zone) had
    # exactly this shape.
    segs = [s for i, s in enumerate(segs) if i + 1 == len(segs) or segs[i + 1] != s]
    named = [s for i, s in enumerate(segs) if i + 1 == len(segs) or not segs[i + 1].startswith(s + "-")]
    return slug("-".join(named)), segs


def geofabrik_region(index, gid, continent, polys_dir):
    p = index.props(gid)
    url = p["urls"]["pbf"]
    path = source_path(url)
    rid, segs = geofabrik_id(index, gid)
    anc = index.ancestors(gid)
    # The ancestors between the continent and the region, e.g. Germany > Bayern.
    between = [a for a in anc if not index.is_continent(a)]
    codes = country_codes(index, gid)
    country_entry = between[0] if between else gid
    split = bool(between)

    def display(g):
        own = index.codes(g)
        return (DISPLAY_NAMES.get(own[0]) if len(own) == 1 else None) or index.props(g).get("name", g).strip()

    # The country's name: of the nearest entry that carries the region's codes
    # (a US territory with its own ISO code is its own country).
    holder = next((g for g in [gid] + anc[::-1] if index.codes(g)), country_entry)
    country_name = display(holder)
    lons, lats = geometry_points(index.entries[gid]["geometry"])
    bbox_from = "index"
    if not lons and polys_dir:
        pf = os.path.join(polys_dir, rid + ".poly")
        if os.path.isfile(pf):
            with open(pf, encoding="utf-8") as f:
                lons, lats = poly_points(f.read())
            bbox_from = "poly"
    box, wrapped = bbox_of_points(lons, lats)
    if not box:
        raise ValueError(f"{rid}: no boundary in the index and no {rid}.poly (run `polys`)")
    box = round_bbox(box)
    if not (box[0] < box[2] and box[1] < box[3]):
        raise ValueError(f"{rid}: degenerate bbox {box}")
    # The extract this one is cut from on Geofabrik (the country of a state,
    # the continent of a country): download-osm.sh clips the region from it
    # when the region's own extract cannot be downloaded, but only from a copy
    # already on disk (OSM_FALLBACK=parent).
    parent_gid = p.get("parent")
    parent_url = index.props(parent_gid)["urls"]["pbf"] if parent_gid in index.entries else ""
    parent_id = None
    if split:
        parent_segs = segs[:-1]
        parent_id = slug("-".join(parent_segs)) if parent_segs else None
    country_slug = slug(source_path(index.props(country_entry)["urls"]["pbf"]).split("/")[-1])
    return finish({
        "id": rid,
        "name": p.get("name", gid).strip(),
        "continent": continent,
        "codes": codes,
        "country_name": country_name,
        "parent": parent_id,
        "path": [display(a) for a in between],
        "source": {"provider": "geofabrik", "id": gid, "path": path, "url": url,
                   "poly": re.sub(r"-latest\.osm\.pbf$", ".poly", url), "parent_url": parent_url},
        "bbox": box,
        "bbox_from": bbox_from,
        "antimeridian": wrapped,
        "release": f"packs-{continent}-{country_slug}" if split else f"packs-{continent}",
    })


def osmfr_part_id(gid, part):
    """Region id of an OSMFR_SPLITS part: its own name for a part listed as a country
    (hong-kong), else "<country>-<part>" (china-anhui)."""
    name_osmfr, _name, iso, _box = part
    return slug(name_osmfr) if iso is not None else slug(f"{gid}-{name_osmfr}")


def osmfr_part_poly_url(gid, part):
    return f"{OSMFR_POLYGONS}{OSMFR_SPLITS[gid]['path']}/{part[0]}.poly"


def read_rings(polys_dir, rid):
    """The rings of polys_dir/<rid>.poly, or [] when there is no such (readable) file."""
    pf = os.path.join(polys_dir, rid + ".poly") if polys_dir else ""
    if not (pf and os.path.isfile(pf)):
        return []
    try:
        with open(pf, encoding="utf-8") as f:
            rings = poly_rings(f.read())
    except (OSError, ValueError) as e:
        print(f"warning: {pf}: {e}", file=sys.stderr)
        return []
    return rings if any(not hole and len(pts) >= 3 for hole, pts in rings) else []


def osmfr_region(index, gid, part, continent):
    name_osmfr, name, iso, box = part
    split = OSMFR_SPLITS[gid]
    path = f"{split['path']}/{name_osmfr}"
    country_entry = index.props(gid)
    own_country = iso is not None
    codes = [iso] if own_country else index.codes(gid)
    rid = osmfr_part_id(gid, part)
    country_name = DISPLAY_NAMES.get(codes[0]) if codes else name
    return finish({
        "id": rid,
        "name": name,
        "continent": continent,
        "codes": codes,
        "country_name": country_name or country_entry.get("name", gid),
        "parent": None if own_country else slug(gid),
        "path": [] if own_country else [DISPLAY_NAMES.get(codes[0], country_entry.get("name", gid))],
        "source": {"provider": "openstreetmap.fr", "id": name_osmfr, "path": path,
                   "url": f"{OSMFR_EXTRACTS}{path}.osm.pbf", "poly": f"{OSMFR_POLYGONS}{path}.poly",
                   "parent_url": ""},
        "bbox": round_bbox(box),
        "bbox_from": "table",
        "antimeridian": False,
        "release": f"packs-{continent}" if own_country else f"packs-{continent}-{slug(gid)}",
    })


def subsplit_id(region_id, name_osmfr):
    return slug(f"{region_id}-{name_osmfr}")


def subsplit_parts(index, gid):
    """[(part id, polygon URL)] of a Geofabrik region in OSMFR_SUBSPLITS."""
    split = OSMFR_SUBSPLITS[gid]
    rid = geofabrik_id(index, gid)[0]
    return [(subsplit_id(rid, name), f"{OSMFR_POLYGONS}{split['path']}/{name}.poly") for name, _ in split["parts"]]


def subsplit_regions(r, gid, polys_dir):
    """The openstreetmap.fr parts that replace Geofabrik region r (built by
    geofabrik_region), or (None, the parts without a polygon in polys_dir)."""
    split = OSMFR_SUBSPLITS[gid]
    boxes, missing = {}, []
    for name, _display in split["parts"]:
        pid = subsplit_id(r["id"], name)
        pf = os.path.join(polys_dir, pid + ".poly") if polys_dir else ""
        lons = lats = None
        text = ""
        if pf and os.path.isfile(pf):
            with open(pf, encoding="utf-8") as f:
                text = f.read()
            lons, lats = poly_points(text)
        box, wrapped = bbox_of_points(lons or [], lats or [])
        if not box or not (box[0] < box[2] and box[1] < box[3]):
            missing.append(pid)
            continue
        boxes[name] = (round_bbox(box), wrapped, read_rings(polys_dir, pid))
    if missing:
        return None, missing
    # The parts of a whole country go to the country's own release, like the
    # sub-regions of a split country; a split region's parts stay in its release.
    release = r["release"] if r["parent"] else f"{r['release']}-{slug(r['id'])}"
    out = []
    for name, display in split["parts"]:
        path = f"{split['path']}/{name}"
        box, wrapped, rings = boxes[name]
        out.append(finish({
            "id": subsplit_id(r["id"], name),
            "name": display,
            "continent": r["continent"],
            "codes": list(r["countries"]),
            "country_name": r["country_name"],
            "parent": r["id"],
            "path": r["path"] + [r["name"]],
            "source": {"provider": "openstreetmap.fr", "id": name, "path": path,
                       "url": f"{OSMFR_EXTRACTS}{path}.osm.pbf", "poly": f"{OSMFR_POLYGONS}{path}.poly",
                       "parent_url": ""},
            "bbox": box,
            "bbox_from": "poly",
            "antimeridian": wrapped,
            "release": release,
            "fallback": None,
            # catalog:<the Geofabrik path> still selects the parts.
            "scope_path": f"{r['source']['path']}/{slug(name)}",
            # The extract's own polygon, for polys/<id>.poly and OSM_CLIP_POLY (not in catalog.json).
            "_rings": rings,
        }))
    return out, []


def border_path(borders_dir, part_id):
    return os.path.join(borders_dir or "", part_id + ".poly")


def outlying_rings(region_rings_, part_rings):
    """The outer rings of a region's polygon that no part reaches: none of the
    parts' points lies inside the ring and none of its points inside a part
    (Geofabrik's boxes around remote islands whose boundary ways the source
    of the borders lacks, e.g. Tokyo's Minami-Torishima)."""
    parts = [Area(r) for r in part_rings]
    pts = [p for rings in part_rings for hole, ring in rings if not hole for p in ring]
    out = []
    for hole, ring in region_rings_:
        if hole:
            continue
        area = Area([(False, ring)])
        if any(area.inside(x, y) for x, y in pts) or any(a.inside(x, y) for a in parts for x, y in ring):
            continue
        out.append((False, ring))
    return out


def border_regions(r, gid, borders_dir, region_rings_=()):
    """The parts that replace Geofabrik region r (BORDER_SPLITS), each cut out
    of r's own extract along its border, or (None, the parts without a border
    file in borders_dir). region_rings_: r's own polygon; its outer rings that
    no border reaches go to the split's "rest" part, so the parts still cover
    everything r's extract has. Also returns the problems found."""
    split = BORDER_SPLITS[gid]
    if split.get("region") != r["id"]:
        raise ValueError(f"{r['id']}: not split, BORDER_SPLITS[{gid!r}] is for {split.get('region')}; kept whole")
    found, missing = {}, []
    for name, _display, _iso, _rel in split["parts"]:
        pid = subsplit_id(r["id"], name)
        pf = border_path(borders_dir, pid)
        rings = []
        if borders_dir and os.path.isfile(pf):
            with open(pf, encoding="utf-8") as f:
                rings = poly_rings(f.read())
        if not any(not hole for hole, _pts in rings):
            missing.append(pid)
            continue
        found[name] = rings
    if missing:
        return None, missing
    rest = outlying_rings(region_rings_, list(found.values())) if region_rings_ else []
    notes = []
    if rest and split.get("rest") in found:
        found[split["rest"]] = found[split["rest"]] + rest
        print(f"{r['id']}: {len(rest)} ring(s) of its polygon reached by no border, given to "
              f"{subsplit_id(r['id'], split['rest'])}", file=sys.stderr)
    elif rest:
        notes.append(f"{r['id']}: {len(rest)} ring(s) of its polygon reached by no border and no \"rest\" part: "
                     "their data is in no part")
    out = []
    for name, display, iso, rel in split["parts"]:
        rings = found[name]
        outer = [p for hole, pts in rings if not hole for p in pts]
        box, wrapped = bbox_of_points([p[0] for p in outer], [p[1] for p in outer])
        source = dict(r["source"])
        source.pop("bytes", None)  # the parent's extract: its size is not the part's
        # The part is cut out of the parent's extract along its border (CLIP=1).
        source.update({"border": f"borders/{subsplit_id(r['id'], name)}.poly", "relation": rel,
                       BORDER_CODE_TAGS[border_code_tag(split)]: iso})
        part = dict(r)
        part.update({
            "id": subsplit_id(r["id"], name),
            "name": display,
            "parent": r["id"],
            "path": r["path"] + [r["name"]],
            "source": source,
            # Of everything the part is cut along (Planetiler's bounds too).
            "bbox": round_bbox(box),
            "bbox_from": "border",
            "antimeridian": wrapped,
            "clip": True,
            # The parts of a whole country go to the country's own release,
            # as in subsplit_regions.
            "release": r["release"] if r["parent"] else f"{r['release']}-{slug(r['id'])}",
            "scope_path": f"{r['source']['path']}/{slug(name)}",
            "_rings": rings,  # for build's polys/<id>.poly; not written to catalog.json
        })
        out.append(part)
    return out, notes


def finish(r):
    codes = r.pop("codes")
    side = driving_side(codes)
    country = codes[0] if len(codes) == 1 else ""
    # Several countries in one extract: no manifest country, but a stand-in
    # country for routing rules when they all drive on the same side.
    admin = country or (next((c for c in codes if driving_side([c]) == side), "") if side else "")
    r.update({
        "country": country,
        "countries": codes,
        "valhalla_name": VALHALLA_NAMES.get(admin) or (r["country_name"] if admin else ""),
        "admin_country": admin,
        "driving_side": side,
        "languages": languages(codes),
    })
    return r


def profile_text(r):
    w, s, e, n = r["bbox"]
    lines = [
        f"# {' > '.join(r['path'] + [r['name']])}"
        f"{'' if r['country_name'] in r['path'] + [r['name']] else ' (' + (r['country_name'] or 'several countries') + ')'}"
        " — written by infra/scripts/world_catalog.py from the extract index; do not edit.",
        f"REGION_NAME={shell_quote(r['name'])}",
        f"BBOX={shell_quote(f'{w},{s},{e},{n}')}",
        f"OSM_EXTRACT_URL={shell_quote(r['source']['url'])}",
    ]
    fb = r.get("fallback")
    if r["source"]["provider"] == "geofabrik":
        # When the extract cannot be downloaded, download-osm.sh clips the
        # region from its parent extract if a verified copy is on disk, else
        # from the first openstreetmap.fr candidate (smallest first, "|"
        # between candidates) whose polygon contains the region's polygon,
        # cut along that polygon (OSM_CLIP_POLY, relative to this file).
        lines += [
            'OSMFR_PATHS=""',
            f"OSMFR_CANDIDATES={shell_quote('|'.join(' '.join(alt) for alt in fb['candidates']) if fb else '')}",
            f"OSMFR_COUNTRY_CANDIDATE={shell_quote(' '.join(fb['country']) if fb and fb.get('country') else '')}",
            f"OSM_FALLBACK={shell_quote('parent osmfr' if fb else 'parent')}",
            f"OSM_PARENT_EXTRACT_URL={shell_quote(r['source'].get('parent_url', ''))}",
            f"OSM_CLIP_POLY={shell_quote('../polys/' + r['id'] + '.poly')}",
        ]
    else:
        # The extract is on openstreetmap.fr already (OSM_SOURCE=osmfr takes
        # it from there too); there is nothing to fall back to.
        lines += [
            f"OSMFR_PATHS={shell_quote(r['source']['path'])}",
            'OSMFR_CANDIDATES=""',
            'OSMFR_COUNTRY_CANDIDATE=""',
            'OSM_FALLBACK="none"',
            'OSM_PARENT_EXTRACT_URL=""',
        ]
        if r.get("_rings"):
            # The area the extract covers (its own .poly): the pack's checks, its
            # Overture places and its border gateways follow it instead of BBOX.
            lines.append(f"OSM_CLIP_POLY={shell_quote('../polys/' + r['id'] + '.poly')}")
    lines += [
        f"COUNTRY={shell_quote(r['country'])}",
        f"COUNTRY_NAME={shell_quote(r['valhalla_name'] if r['country'] else '')}",
        f"DRIVING_SIDE={shell_quote(r['driving_side'])}",
        f"MAP_LANGUAGES={shell_quote(r['languages'])}",
        # The source extract is the region: no clip needed (clip-region.sh
        # still cuts a fallback source along OSM_CLIP_POLY, or BBOX).
        # A BORDER_SPLITS part is cut out of its parent's extract along its
        # border (OSM_CLIP_POLY): CLIP="1".
        f"CLIP={shell_quote('1' if r.get('clip') else '0')}",
        f"PACK_RELEASE={shell_quote(r['release'])}",
        f"REGION_CONTINENT={shell_quote(r['continent'])}",
        f"REGION_PARENT={shell_quote(r['parent'] or '')}",
        f"REGION_PATH={shell_quote('|'.join(r['path']))}",
        f"REGION_COUNTRIES={shell_quote(' '.join(r['countries']))}",
    ]
    if not r["driving_side"]:
        # No country (Antarctica) or mixed sides: nothing for the routing check
        # to compare, and the box may hold no road near any probe point.
        lines.append('CHECK_ROUTING="0"')
    if not r["country"] and r["admin_country"]:
        lines.append(f"ADMIN_COUNTRY={shell_quote(r['admin_country'])}")
        lines.append(f"ADMIN_COUNTRY_NAME={shell_quote(r['valhalla_name'])}")
    return "\n".join(lines) + "\n"


def cmd_build(a):
    index = Index(load_json(a.index))
    sizes = load_json(a.sizes) if a.sizes else None
    reserved = set()
    if a.reserved and os.path.isdir(a.reserved):
        reserved = {f[:-4] for f in os.listdir(a.reserved) if f.endswith(".env")}
    regions, problems, fatal = build_catalog(index, a.polys, sizes, reserved, a.strict,
                                             load_osmfr_table(a.osmfr_table),
                                             BORDERS_DIR if a.borders is None else a.borders)
    for p in problems:
        print(("error: " if p in fatal else "warning: ") + p, file=sys.stderr)
    if fatal:
        sys.exit(1)
    regions, left_out = leave_out_roadless(regions)
    for r in left_out:
        print(f"left out: {r['id']}, no roads to route on ({r['reason']})", file=sys.stderr)
    os.makedirs(os.path.join(a.out_dir, "regions"), exist_ok=True)
    for f in os.listdir(os.path.join(a.out_dir, "regions")):
        if f.endswith(".env"):
            os.remove(os.path.join(a.out_dir, "regions", f))
    for r in regions:
        with open(os.path.join(a.out_dir, "regions", r["id"] + ".env"), "w", encoding="utf-8") as f:
            f.write(profile_text(r))
    # Each Geofabrik region's boundary polygon, for the openstreetmap.fr
    # fallback (download-osm.sh checks the extract against it, clip-region.sh
    # cuts the region along it).
    polys_out = os.path.join(a.out_dir, "polys")
    os.makedirs(polys_out, exist_ok=True)
    for f in os.listdir(polys_out):
        if f.endswith(".poly"):
            os.remove(os.path.join(polys_out, f))
    for r in regions:
        if r["source"]["provider"] != "geofabrik":
            # An openstreetmap.fr region: its extract's polygon, when `polys` got it.
            if r.get("_rings"):
                with open(os.path.join(polys_out, r["id"] + ".poly"), "w", encoding="utf-8") as f:
                    f.write(poly_text(r["id"], r["_rings"]))
            continue
        rings = region_rings(index, r, a.polys)
        with open(os.path.join(polys_out, r["id"] + ".poly"), "w", encoding="utf-8") as f:
            f.write(poly_text(r["id"], rings))
    catalog = {
        "v": CATALOG_VERSION,
        "generated": dt.datetime.now(dt.timezone.utc).replace(microsecond=0).isoformat().replace("+00:00", "Z"),
        "source": a.index_url or GEOFABRIK_INDEX_URL,
        "regions": [{k: v for k, v in r.items() if not k.startswith("_")} for r in regions],
        # Not regions: territories without a road (NO_ROADS), for `plan` to name.
        "left_out": left_out,
    }
    write_json(os.path.join(a.out_dir, "catalog.json"), catalog)
    by_cont = {}
    for r in regions:
        by_cont[r["continent"]] = by_cont.get(r["continent"], 0) + 1
    print(f"{len(regions)} regions → {a.out_dir}: " + ", ".join(f"{k} {v}" for k, v in sorted(by_cont.items())),
          file=sys.stderr)


def _fetch(url, timeout=60):
    req = urllib.request.Request(url, headers={"User-Agent": "orbit-packs/1"})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return resp.read()


def poly_downloads(index):
    """[(region id, .poly URL)] that `polys` downloads (see the module docstring)."""
    wanted = []
    for top in [g for g in index.order if not index.props(g).get("parent")]:
        if index.is_grouping(top):
            continue
        for provider, gid, part in leaves(index, top):
            if provider == "osmfr":
                # The polygon of its openstreetmap.fr extract: OSM_CLIP_POLY.
                wanted.append((osmfr_part_id(gid, part), osmfr_part_poly_url(gid, part)))
                continue
            if provider == "geofabrik" and gid in OSMFR_SUBSPLITS:
                # The boundaries of its openstreetmap.fr parts: with all of
                # them, `build` splits the region (OSMFR_SUBSPLITS).
                wanted += subsplit_parts(index, gid)
            if provider != "geofabrik" or geometry_points(index.entries[gid]["geometry"])[0]:
                continue
            url = index.props(gid)["urls"]["pbf"]
            wanted.append((geofabrik_id(index, gid)[0], re.sub(r"-latest\.osm\.pbf$", ".poly", url)))
    return wanted


def cmd_polys(a):
    index = Index(load_json(a.index))
    os.makedirs(a.out, exist_ok=True)
    wanted = poly_downloads(index)

    def get(item):
        rid, url = item
        try:
            data = _fetch(url)
            with open(os.path.join(a.out, rid + ".poly"), "wb") as f:
                f.write(data)
            return None
        except OSError as e:
            return f"{rid}: {url}: {e}"

    with ThreadPoolExecutor(8) as ex:
        errors = [e for e in ex.map(get, wanted) if e]
    for e in errors:
        print("warning: " + e, file=sys.stderr)
    print(f"{len(wanted) - len(errors)} of {len(wanted)} boundaries → {a.out}", file=sys.stderr)


def border_files(opl_lines, splits, grid=BORDER_GRID):
    """{part id: .poly text} for the BORDER_SPLITS entries `splits`, from the
    boundary relations in an OPL extract, and the problems found. A relation
    is found by its tags (boundary=administrative, the split's admin_level and
    the part's code in the split's code tag: ISO3166-2, or wikidata where the
    parts have no ISO code) and must have the table's id: nothing is guessed."""
    wanted = {rel for key in splits for *_x, rel in BORDER_SPLITS[key]["parts"]}
    nodes, ways, rels = read_opl(opl_lines)
    by_code = {}
    for rid, rel in rels.items():
        t = rel["tags"]
        if t.get("boundary") == "administrative":
            for tag in BORDER_CODE_TAGS:
                if t.get(tag):
                    by_code.setdefault((t.get("admin_level"), tag, t[tag]), []).append(rid)
    out, problems = {}, []
    for key in splits:
        split = BORDER_SPLITS[key]
        level, tag = border_level(split), border_code_tag(split)
        for name, display, iso, rel_id in split["parts"]:
            pid = subsplit_id(split["region"], name)
            found = by_code.get((level, tag, iso), [])
            if found != [rel_id]:
                problems.append(f"{pid}: {iso} is relation {' '.join(map(str, found)) or 'nowhere'} in the extract, "
                                f"the table says {rel_id}" + ("" if rel_id in rels else " (not in the extract)"))
                continue
            rings, skipped = border_rings(rels[rel_id], nodes, ways, grid)
            for s in skipped:
                print(f"warning: {pid}: left out {s}", file=sys.stderr)
            if not any(not hole for hole, _pts in rings):
                problems.append(f"{pid}: relation {rel_id} has no complete outer ring in the extract")
                continue
            out[pid] = poly_text(border_name(pid, display, iso, rel_id), rings, compact=True)
    unknown = wanted - set(rels)
    if unknown:
        print(f"warning: relations not in the extract: {' '.join(map(str, sorted(unknown)))}", file=sys.stderr)
    return out, problems


def cmd_borders(a):
    splits = a.splits or sorted(BORDER_SPLITS)
    bad = [s for s in splits if s not in BORDER_SPLITS]
    if bad:
        sys.exit(f"error: not in BORDER_SPLITS: {' '.join(bad)}")
    with open(a.opl, encoding="utf-8") as f:
        files, problems = border_files(f, splits, a.grid)
    for p in problems:
        print("error: " + p, file=sys.stderr)
    if problems:
        sys.exit(1)
    os.makedirs(a.out, exist_ok=True)
    for pid, text in sorted(files.items()):
        with open(os.path.join(a.out, pid + ".poly"), "w", encoding="utf-8") as f:
            f.write(text)
        rings = poly_rings(text)
        print(f"{pid}: {len(rings)} ring(s), {sum(len(p) for _h, p in rings)} points", file=sys.stderr)
    print(f"{len(files)} borders → {a.out}", file=sys.stderr)


def cmd_sizes(a):
    catalog = load_json(a.catalog)
    regions = [r for r in catalog["regions"] if not a.ids or r["id"] in a.ids]
    sizes = load_json(a.out) if os.path.isfile(a.out) else {}

    def head(r):
        url = r["source"]["url"]
        try:
            req = urllib.request.Request(url, method="HEAD", headers={"User-Agent": "orbit-packs/1"})
            with urllib.request.urlopen(req, timeout=30) as resp:
                n = resp.headers.get("Content-Length")
                return url, int(n) if n else None
        except (OSError, ValueError):
            return url, None

    # A few requests at a time: Geofabrik asks heavy users to limit parallel
    # requests (HEAD requests are cheap, but a world scope sends ~470).
    with ThreadPoolExecutor(4) as ex:
        for url, n in ex.map(head, regions):
            if n:
                sizes[url] = n
    write_json(a.out, sizes)
    print(f"{len(sizes)} sizes → {a.out}", file=sys.stderr)


def cmd_contains(a):
    def rings_of(path):
        with open(path, encoding="utf-8") as f:
            rings = poly_rings(f.read())
        if not any(not hole for hole, _pts in rings):
            sys.exit(f"error: {path}: no polygon")
        return rings

    region = rings_of(a.region)
    ok, n, bad, worst, example = containment(region, [rings_of(p) for p in a.extract], a.tolerance_km,
                                             a.max_outside_fraction)
    names = " + ".join(os.path.basename(p) for p in a.extract)
    if ok:
        extra = ""
        if bad:
            extra = (f"; {bad} lie further outside (up to {worst:.1f} km, e.g. at {example[0]},{example[1]}), "
                     f"within the {a.max_outside_fraction:.0%} allowed for regions that reach out over water")
        print(f"{names} contains {os.path.basename(a.region)} ({n} boundary points checked, "
              f"tolerance {a.tolerance_km:g} km{extra})", file=sys.stderr)
        return
    far = f"{worst:.1f} km" if math.isfinite(worst) else f"more than {max(a.tolerance_km, 1.0) * 20:g} km"
    print(f"{names} does not contain {os.path.basename(a.region)}: {bad} of {n} boundary points lie more than "
          f"{a.tolerance_km:g} km outside, up to {far} (e.g. at {example[0]},{example[1]}); at most "
          f"{a.max_outside_fraction:.0%} may", file=sys.stderr)
    sys.exit(1)


def cmd_osmfr_check(a):
    catalog = load_json(a.catalog)
    regions = [r for r in catalog["regions"] if (not a.ids or r["id"] in a.ids) and r.get("fallback")]
    paths = sorted({p for r in regions for alt in r["fallback"]["candidates"] for p in alt})

    def head(path):
        out = {}
        for kind, url in (("bytes", f"{OSMFR_EXTRACTS}{path}.osm.pbf"), ("poly", f"{OSMFR_POLYGONS}{path}.poly")):
            try:
                req = urllib.request.Request(url, method="HEAD", headers={"User-Agent": "orbit-packs/1"})
                with urllib.request.urlopen(req, timeout=30) as resp:
                    n = resp.headers.get("Content-Length")
                    out[kind] = int(n) if n and kind == "bytes" else True
            except (OSError, ValueError) as e:
                out[kind] = None
                out.setdefault("error", f"{url}: {e}")
        return path, out

    # A few requests at a time, as for Geofabrik.
    with ThreadPoolExecutor(4) as ex:
        found = dict(ex.map(head, paths))
    for r in regions:
        for alt in r["fallback"]["candidates"]:
            sizes = [found[p].get("bytes") for p in alt]
            state = "missing" if any(found[p].get("poly") is None or found[p].get("bytes") is None for p in alt) \
                else f"{sum(n for n in sizes if isinstance(n, int)) / 1e6:.0f} MB"
            print(f"{r['id']}\t{' + '.join(alt)}\t{state}")
    if a.out:
        write_json(a.out, found)


# --- plan ---------------------------------------------------------------------

def weekday_slot(rid):
    return int(hashlib.sha256(rid.encode()).hexdigest()[:8], 16) % 7


def resolve_scope(tokens, catalog_regions, profiles, manifest, today):
    """Region ids for scope tokens, in a stable order, and the problems found."""
    by_id = {r["id"]: r for r in catalog_regions}
    groups = {}
    for r in catalog_regions:
        if r.get("parent"):
            groups.setdefault(r["parent"], []).append(r["id"])
    picked, problems = [], []

    def add(rid):
        if rid not in picked:
            picked.append(rid)

    for tok in tokens:
        if tok.startswith("catalog:"):
            what = tok[len("catalog:"):].strip("/")
            hits = [r["id"] for r in catalog_regions if what == "all" or what == r["continent"]
                    or any(p == what or p.startswith(what + "/")
                           for p in (r["source"]["path"], r.get("scope_path") or r["source"]["path"]))]
            if not catalog_regions:
                problems.append(f"{tok}: the catalog is not available")
            elif not hits:
                problems.append(f"{tok}: matches no catalog region")
            for rid in hits:
                add(rid)
        elif tok == "rotation" or tok.startswith("rotation:"):
            day = today.weekday() if tok == "rotation" else int(tok.split(":", 1)[1])
            if not 0 <= day <= 6:
                problems.append(f"{tok}: weekday must be 0-6")
                continue
            cutoff = (today - dt.timedelta(days=ROTATION_MIN_AGE_DAYS)).strftime("%Y%m%d")
            for r in (manifest or {}).get("regions", []):
                rid = r.get("id")
                if weekday_slot(rid) != day or str(r.get("version", "")) > cutoff:
                    continue
                if rid in profiles or rid in by_id:
                    add(rid)
                else:
                    print(f"warning: published region {rid} has no profile any more; not rebuilt", file=sys.stderr)
        elif tok in profiles or tok in by_id:
            add(tok)
        elif tok in groups:
            # A split region's old id (netherlands, mexico): its parts.
            for rid in groups[tok]:
                add(rid)
        elif tok in NO_ROADS:
            problems.append(f"{tok}: left out of the catalog, it has no roads to route on "
                            f"({NO_ROADS[tok]}; NO_ROADS in world_catalog.py)")
        elif not catalog_regions:
            problems.append(f"{tok}: not a hand-made region, and the world catalog is not available "
                            f"(Geofabrik's index could not be read), so catalog regions cannot be planned")
        else:
            problems.append(f"unknown region '{tok}'")
    return picked, problems


def catalog_profiles_dir(catalog):
    """regions/ next to catalog.json (world_catalog.py build writes both)."""
    if not catalog:
        return None
    d = os.path.join(os.path.dirname(os.path.abspath(catalog)), "regions")
    return d if os.path.isdir(d) else None


def plan_problems(ids, by_id, profiles, catalog_dir):
    """Checks of the ids a plan hands to the build jobs (IDS): each a valid id
    that does not end in a repeated segment group, and each catalog id backed
    by its generated profile, <catalog dir>/regions/<id>.env, for the same
    extract as catalog.json (package-region.sh builds what that file says)."""
    problems = []
    for rid in ids:
        bad = id_problem(rid)
        if bad:
            problems.append(bad)
            continue
        if rid in profiles or rid not in by_id or not catalog_dir:
            continue
        f = os.path.join(catalog_dir, rid + ".env")
        if not os.path.isfile(f):
            problems.append(f"{rid}: no generated profile {f} (rebuild the catalog)")
            continue
        url = read_profile(f).get("OSM_EXTRACT_URL", "")
        if url != by_id[rid]["source"]["url"]:
            problems.append(f"{rid}: its profile builds {url or 'nothing'}, catalog.json says "
                            f"{by_id[rid]['source']['url']} (rebuild the catalog)")
    return problems


def batches(ids, sizes_of, max_jobs):
    """Matrix entries: one region per job, or, when there are more regions than
    a matrix may have jobs, the smallest regions share jobs (largest first into
    the least loaded job)."""
    if len(ids) <= max_jobs:
        groups = [[rid] for rid in ids]
    else:
        order = sorted(ids, key=lambda rid: (-(sizes_of(rid) or 0), rid))
        groups = [[] for _ in range(max_jobs)]
        load = [0] * max_jobs
        for rid in order:
            i = min(range(max_jobs), key=lambda k: (load[k], len(groups[k]), k))
            groups[i].append(rid)
            load[i] += sizes_of(rid) or 1
        groups = [sorted(g) for g in groups if g]
        groups.sort()
    return groups


def cmd_plan(a):
    catalog_regions = load_json(a.catalog)["regions"] if a.catalog and os.path.isfile(a.catalog) else []
    profiles = {}
    if a.profiles and os.path.isdir(a.profiles):
        for f in sorted(os.listdir(a.profiles)):
            if f.endswith(".env"):
                profiles[f[:-4]] = read_profile(os.path.join(a.profiles, f))
    manifest = load_json(a.manifest) if a.manifest and os.path.isfile(a.manifest) else None
    today = dt.date.fromisoformat(a.today) if a.today else dt.datetime.now(dt.timezone.utc).date()
    tokens = a.scope.split()
    ids, problems = resolve_scope(tokens, catalog_regions, profiles, manifest, today)
    # A region that is the parent of published regions has been split
    # (OSMFR_SUBSPLITS, SPLIT): when the catalog has it whole again for a run
    # (its parts' polygons could not be downloaded), it is not rebuilt and
    # published whole next to its parts.
    split_parents = {r.get("parent") for r in (manifest or {}).get("regions", []) if isinstance(r, dict)}
    held = [rid for rid in ids if rid in split_parents]
    if held:
        print(f"warning: not building {' '.join(held)}: split into regions that are published already "
              "(the catalog has them whole this run; see `build`'s warnings)", file=sys.stderr)
        ids = [rid for rid in ids if rid not in split_parents]
    by_id = {r["id"]: r for r in catalog_regions}
    problems += plan_problems(ids, by_id, profiles, catalog_profiles_dir(a.catalog))
    if problems:
        print("\n".join("error: " + p for p in problems), file=sys.stderr)
        sys.exit(1)
    sizes = load_json(a.sizes) if a.sizes and os.path.isfile(a.sizes) else {}

    def url_of(rid):
        return profiles[rid].get("OSM_EXTRACT_URL", "") if rid in profiles else by_id[rid]["source"]["url"]

    def size_of(rid):
        if rid in by_id and by_id[rid]["source"].get("bytes"):
            return by_id[rid]["source"]["bytes"]
        return sizes.get(url_of(rid))

    groups = batches(ids, size_of, a.max_jobs)
    matrix = []
    for g in groups:
        urls = sorted({url_of(rid) for rid in g})
        key = hashlib.sha256("\n".join(urls).encode()).hexdigest()[:16]
        name = g[0] if len(g) == 1 else f"{g[0]} +{len(g) - 1}"
        # key: the download cache, shared by jobs with the same extract (the
        # parts of a BORDER_SPLITS region); artifact: the job's own packs.
        artifact = hashlib.sha256(" ".join(g).encode()).hexdigest()[:16]
        matrix.append({"name": name, "ids": " ".join(g), "key": key, "artifact": artifact})
    # Each extract once: the parts of a BORDER_SPLITS region share theirs.
    by_url = {}
    for rid in ids:
        by_url.setdefault(url_of(rid), size_of(rid))
    known = list(by_url.values())
    plan = {
        "regions": ids,
        "batches": matrix,
        "catalog": [rid for rid in ids if rid in by_id and rid not in profiles],
        "source_bytes": sum(n for n in known if n),
        "source_bytes_unknown": sum(1 for n in known if not n),
    }
    if a.out:
        write_json(a.out, plan, indent=None)
    print(f"{len(ids)} regions in {len(matrix)} jobs", file=sys.stderr)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    b = sub.add_parser("build")
    b.add_argument("--index", required=True, help="Geofabrik index-v1.json (or -nogeom with --polys)")
    b.add_argument("--index-url", help="where the index came from (recorded in catalog.json)")
    b.add_argument("--out-dir", required=True)
    b.add_argument("--polys", help="directory of <id>.poly boundaries for entries without geometry")
    b.add_argument("--sizes", help="sizes.json from `sizes` (source extract bytes by URL)")
    b.add_argument("--reserved", help="directory of hand-written profiles whose ids the catalog must not use")
    b.add_argument("--strict", action="store_true", help="fail on any problem, e.g. a region without boundary")
    b.add_argument("--osmfr-table", help="openstreetmap.fr fallback table (default infra/regions/osmfr-catalog.json; "
                   "osmfr-paths.txt is read from its directory)")
    b.add_argument("--borders", help="directory of BORDER_SPLITS part borders (default infra/regions/borders; "
                                     "an empty value: no border splits)")
    p = sub.add_parser("polys")
    p.add_argument("--index", required=True)
    p.add_argument("--out", required=True)
    bd = sub.add_parser("borders")
    bd.add_argument("--opl", required=True, help="OPL of the boundary relations with their ways and nodes "
                                                 "(osmium getid -r … | osmium cat -f opl)")
    bd.add_argument("--out", default=BORDERS_DIR)
    bd.add_argument("--grid", type=float, default=BORDER_GRID, help="snap to this grid (degrees; 0: no snapping)")
    bd.add_argument("splits", nargs="*", help="BORDER_SPLITS keys (default: all)")
    s = sub.add_parser("sizes")
    s.add_argument("--catalog", required=True)
    s.add_argument("--out", required=True)
    s.add_argument("ids", nargs="*")
    pl = sub.add_parser("plan")
    pl.add_argument("--scope", required=True)
    pl.add_argument("--catalog")
    pl.add_argument("--profiles")
    pl.add_argument("--manifest", help="the published packs.json (for rotation)")
    pl.add_argument("--today", help="YYYY-MM-DD (default: today, UTC)")
    pl.add_argument("--sizes")
    pl.add_argument("--max-jobs", type=int, default=MAX_MATRIX_JOBS)
    pl.add_argument("--out")
    c = sub.add_parser("contains")
    c.add_argument("--region", required=True, help="the region's .poly")
    c.add_argument("--extract", required=True, action="append", help="an extract's .poly (repeat for a merge)")
    c.add_argument("--tolerance-km", type=float, default=CONTAIN_TOLERANCE_KM)
    c.add_argument("--max-outside-fraction", type=float, default=CONTAIN_MAX_OUTSIDE_FRACTION)
    o = sub.add_parser("osmfr-check")
    o.add_argument("--catalog", required=True)
    o.add_argument("--out")
    o.add_argument("ids", nargs="*")
    a = ap.parse_args()
    {"build": cmd_build, "polys": cmd_polys, "borders": cmd_borders, "sizes": cmd_sizes, "plan": cmd_plan,
     "contains": cmd_contains, "osmfr-check": cmd_osmfr_check}[a.cmd](a)


if __name__ == "__main__":
    main()
