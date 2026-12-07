#!/usr/bin/env python3
"""Overture Maps places for a region's search index: a second source next to OSM.

OpenStreetMap misses many businesses (a coworking office on the 3rd floor of a
tower, a bank branch, a clinic), and Overture Maps' places theme lists many of
them. This script reads the places of one region from Overture's public
release and writes them as candidate rows for build_search_index.py
(--overture), which merges them with the OSM places: an Overture place that
OSM already has is dropped (OSM's row stays and only gets missing details),
the others become ordinary index rows, ranked just below OSM rows of the same
kind.

  overture_places.py fetch --bbox W,S,E,N [--poly FILE] [--release R] OUT.jsonl
  overture_places.py convert --bbox W,S,E,N [--poly FILE] [--release R] IN.parquet OUT.jsonl
  overture_places.py release               # print the newest release

fetch reads the release's places GeoParquet files over HTTPS (no credentials,
no other service): for each file it reads only the footer, keeps the row
groups whose bbox.xmin / bbox.ymin statistics overlap the region's box, reads
those row groups, and keeps the places inside the box, or inside the region's
polygon (--poly, an Osmosis .poly file: world-catalogue regions, the same
outline the OSM data is cut along) when there is one. A city takes ~15-20 s
and a few tens of MB of reads; convert does the same on a local Parquet file
(tests, or a copy made elsewhere).

Needs pyarrow (Apache-2.0); everything else is the standard library. The
mapping and filters below are plain Python and need nothing.

Which places are kept (measured on Delhi NCR, release 2026-11-18.0, against
OSM places of the same name: infra/README.md, "Overture places"):

  * confidence >= MIN_CONFIDENCE (0.8; OVERTURE_MIN_CONFIDENCE). Below it,
    fewer of the places are ones OSM also knows, and samples are dominated
    by home-based listings, people's names and mis-placed duplicates.
  * a category that is a place to go to: private homes, individual agents
    and freelancers, home services, astrologers, farms, and transit and
    natural features (OSM is the better source for those) are dropped
    (DROP_NODES), and names that are not a place's name (an agent's name,
    "best … near me", a generic "Home") are dropped.

Output: JSON Lines. The first line describes the run ({"release": "...",
"bbox": [...], "rows": n, "datasets": {"meta": "CDLA-Permissive-2.0", ...}}),
then one place per line:
  {"n": name, "k": kind, "r": rank, "x": lon, "y": lat, "t": [chip tags],
   "d": {"p": phone, "w": website, "a": address line, "lc": locality},
   "b": brand, "bw": brand wikidata id, "c": confidence, "s": [datasets]}

Data: Overture Maps Foundation, overturemaps.org, places theme (CDLA
Permissive 2.0, with data from Meta, Microsoft and others under CDLA
Permissive 2.0, Foursquare under Apache-2.0 and AllThePlaces under CC0 1.0;
see the NOTICE file at the repository root).
"""
import argparse
import http.client
import io
import json
import math
import os
import re
import sys
import time
import unicodedata
import urllib.error
import urllib.parse
import urllib.request

BASE_URL = os.environ.get("OVERTURE_BASE_URL") or "https://overturemaps-us-west-2.s3.us-west-2.amazonaws.com/"
MIN_CONFIDENCE = float(os.environ.get("OVERTURE_MIN_CONFIDENCE") or 0.8)
COLUMNS = ["id", "names", "confidence", "websites", "phones", "brand", "addresses", "sources",
           "operating_status", "basic_category", "taxonomy", "bbox"]
RELEASE_RE = re.compile(r"^(\d{4})-(\d{2})-(\d{2})\.(\d+)$")
MAX_NAME = 80
MAX_PHONE = 40
# Details are kept short: every place's details stay in the phone's memory while its pack
# is loaded. A longer website keeps only its home page (scheme and host); a longer address
# line is cut at a comma.
MAX_WEBSITE = 40
MAX_ADDRESS = 48
# Sites whose home page says nothing about the place: dropped when the page itself is too long.
PLATFORM_HOSTS = frozenset((
    "facebook.com", "m.facebook.com", "fb.com", "fb.me", "instagram.com", "wa.me", "api.whatsapp.com",
    "linktr.ee", "youtube.com", "youtu.be", "twitter.com", "x.com", "t.me", "linkedin.com", "in.linkedin.com",
    "google.com", "goo.gl", "maps.app.goo.gl", "g.page", "business.site", "sites.google.com", "tiktok.com"))
HTTP_TIMEOUT = 60
HTTP_TRIES = 4
# Bytes read per request at least (a file's footer; row groups are fetched whole).
READ_AHEAD = 1 << 20
# Row groups fetched at once (each one range request of a few MB).
PARALLEL_REQUESTS = 8

# --------------------------------------------------------------------------
# Categories: Overture's taxonomy (taxonomy.hierarchy, root first) → the
# index's kind and the app's category-chip tags (build_search_index.CATEGORY_TAGS)
# --------------------------------------------------------------------------
# The rank of an Overture row: OSM's rank for the same kind (build_search_index.
# classify) minus one, so an OSM place of the same kind comes first when the
# names match equally well. Landmarks are capped: an Overture "historic site" is
# a directory entry, not a mapped monument.
RANK = {"mall": 64, "landmark": 59, "hospital": 59, "park": 54, "education": 49, "fuel": 44,
        "worship": 44, "hotel": 39, "office": 34, "food": 29, "amenity": 24, "shop": 24, "building": 14}
# Kinds whose places are big sites (a campus, a tower, a park): matched against
# OSM within BIG_RADIUS_M instead of SMALL_RADIUS_M (build_search_index.py).
BIG_KINDS = ("mall", "landmark", "hospital", "park", "education", "worship", "hotel", "office", "building")

DROP = None
# A taxonomy node → (kind, chip tag or None), or DROP. A place takes the entry
# of the most specific node of its hierarchy that is listed here.
CATEGORY = {
    # roots
    "food_and_drink": ("food", None),
    "lodging": ("hotel", None),
    "health_care": ("amenity", None),
    "education": ("amenity", None),
    "shopping": ("shop", None),
    "cultural_and_historic": ("landmark", None),
    "arts_and_entertainment": ("amenity", None),
    "sports_and_recreation": ("amenity", None),
    "travel_and_transportation": ("amenity", None),
    "community_and_government": ("office", None),
    "services_and_business": ("office", None),
    "lifestyle_services": ("shop", None),
    "geographic_entities": DROP,
    # food and drink
    "restaurant": ("food", "amenity=restaurant"),
    "diner": ("food", "amenity=restaurant"),
    "gastropub": ("food", "amenity=restaurant"),
    "fast_food_restaurant": ("food", "amenity=fast_food"),
    "sandwich_shop": ("food", "amenity=fast_food"),
    "food_stand": ("food", "amenity=fast_food"),
    "food_truck_stand": ("food", "amenity=fast_food"),
    "food_court": ("food", "amenity=food_court"),
    "cafe": ("food", "amenity=cafe"),
    "coffee_shop": ("food", "amenity=cafe"),
    "tea_room": ("food", "amenity=cafe"),
    "internet_cafe": ("amenity", None),
    "coffee_roastery": ("shop", "shop=coffee"),
    "bakery": ("shop", None),
    "candy_store": ("shop", None),
    "alcoholic_beverage_venue": ("amenity", None),
    # lodging
    "holiday_rental_home": DROP,
    "campground": ("amenity", None),
    "rv_park": ("amenity", None),
    # health
    "hospital": ("hospital", "amenity=hospital"),
    "emergency_or_urgent_care_facility": ("hospital", None),
    "pharmacy_and_drug_store": ("amenity", "amenity=pharmacy"),
    "pharmacy": ("amenity", "amenity=pharmacy"),
    "drugstore": ("amenity", "amenity=pharmacy"),
    "home_health_care": DROP,
    "medical_transportation": DROP,
    # education
    "school": ("education", None),
    "college_university": ("education", None),
    "preschool": ("amenity", None),
    "research_institute": ("office", None),
    "private_tutor": DROP,
    "college_counseling": DROP,
    # shopping
    "shopping_mall": ("mall", None),
    "supermarket": ("shop", "shop=supermarket"),
    "superstore": ("shop", "shop=supermarket"),
    "hypermarket": ("shop", "shop=supermarket"),
    # culture
    "place_of_worship": ("worship", None),
    "religious_organization": ("worship", None),
    "cultural_center": ("amenity", None),
    "spiritual_advising": DROP,
    # arts and entertainment
    "museum": ("landmark", None),
    "amusement_park": ("landmark", None),
    "animal_attraction": ("landmark", None),
    "science_attraction": ("landmark", None),
    "stadium_arena": ("park", None),
    # sports and recreation
    "park": ("park", None),
    "golf_course": ("park", None),
    "fitness_trainer": DROP,
    "sport_team": DROP,
    # travel and transportation: stations, stops, airports and rest areas come from OSM
    "fueling_station": ("fuel", None),
    "gas_station": ("fuel", "amenity=fuel"),
    "ev_charging_station": ("fuel", "amenity=charging_station"),
    "parking": ("amenity", "amenity=parking"),
    "vehicle_service": ("shop", None),
    "travel_service": ("office", None),
    "air_transport_facility_or_service": ("office", None),
    "airport": DROP,
    "airport_terminal": DROP,
    "heliport": DROP,
    "public_transit_facility_or_service": DROP,
    "rail_facility_or_service": DROP,
    "road_structures_and_service": DROP,
    "taxi_or_ride_share_service": DROP,
    "rental_service": ("shop", None),
    # community and government
    "police_station": ("amenity", "amenity=police"),
    "public_safety_service": ("amenity", None),
    "post_office": ("amenity", None),
    "community_center": ("amenity", None),
    "public_facility": ("amenity", None),
    "public_toilet": ("amenity", "amenity=toilets"),
    "military_site": DROP,
    # money
    "bank_or_credit_union": ("amenity", None),
    "money_transfer_service": ("amenity", None),
    "currency_exchange": ("amenity", None),
    "atm": ("amenity", "amenity=atm"),
    "insurance_agency": DROP,
    "broker": DROP,
    "financial_advising": DROP,
    "tax_service": DROP,
    "credit_and_debt_counseling": DROP,
    "collection_agency": DROP,
    "appraisal_service": DROP,
    "investing": DROP,
    "trusts": DROP,
    # business services (a coworking space is an office the Coworking chip lists)
    "coworking_space": ("office", "amenity=coworking_space"),
    "real_estate_agent": DROP,
    "property_management": DROP,
    "builder": ("building", None),
    "home_developer": ("building", None),
    "housing_or_property_service": ("building", None),
    "apartment": DROP,
    "condominium": DROP,
    "university_housing": DROP,
    "housing_cooperative": DROP,
    "home_organization": DROP,
    "senior_living_facility": ("amenity", None),
    "home_service": DROP,
    "cleaning_service": DROP,
    "e_commerce_service": DROP,
    "web_designer": DROP,
    "graphic_designer": DROP,
    "social_media_agency": DROP,
    "internet_marketing_service": DROP,
    "writing_service": DROP,
    "typing_service": DROP,
    "billing_service": DROP,
    "payroll_service": DROP,
    "bookkeeper": DROP,
    "talent_agency": DROP,
    "process_server": DROP,
    "private_investigation": DROP,
    "court_reporter": DROP,
    "it_service_and_computer_repair": ("shop", None),
    "electronics_repair_shop": ("shop", None),
    "bike_repair_maintenance": ("shop", None),
    "telecommunications_service": ("shop", None),
    "printing_service": ("shop", None),
    "laundry_service": ("shop", None),
    "storage_facility": ("amenity", None),
    "family_service": ("amenity", None),
    "agricultural_service": DROP,
    "farm": DROP,
    "photography_service": DROP,
    "media_news_website": DROP,
    "weather_station": DROP,
    # events: banquet halls and wedding venues stay; people hired for an event go
    "event_or_party_service": ("amenity", None),
    "caterer": DROP,
    "musician": DROP,
    "dj_service": DROP,
    "magician": DROP,
    "henna_artist": DROP,
    "videographer": DROP,
    "balloon_service": DROP,
    "party_equipment_rental": DROP,
    "audiovisual_equipment_rental": DROP,
    "event_technology_service": DROP,
    # personal services
    "personal_or_beauty_service": ("shop", None),
    "makeup_artist": DROP,
    "life_coach": DROP,
    "wellness_service": ("amenity", None),
    "animal_or_pet_service": ("amenity", None),
    "pet_sitting": DROP,
    "food_service": DROP,
}
# Places without a taxonomy (and without a basic category) are kept as "amenity" ("Place").
UNCATEGORISED = ("amenity", None)

# Names that are not a place's name.
GENERIC_NAMES = {"home", "my home", "house", "my house", "office", "my office", "shop", "my shop", "store",
                 "work", "workplace", "flat", "room", "pg", "godown", "warehouse", "site", "plot", "test"}
NOT_A_NAME = re.compile(
    r"\bagent\s*[:\-–]|\binsurance (agent|advisor)\b|\badvisor\s*[:\-–]|^\s*best\b|\bnear me\b|^oyo home\b",
    re.IGNORECASE)
SEO_SPLIT = re.compile(r"\s+\|\s+")
TRACKING_PARAM = re.compile(r"^(utm_[a-z]+|fbclid|gclid|y_source|hl)$", re.IGNORECASE)
# A coworking office filed under "real estate", "rental" or nothing is still an office.
COWORKING = re.compile(r"co-?work|work\s?space|office space|virtual office|business cent(er|re)", re.IGNORECASE)
# ...and listed under the Coworking chip when its name says so plainly ("… Coworking", "… Workspaces";
# not "business centre", which is also a mall's or a tower's name, nor "Workspace" alone, a product's).
COWORKING_CHIP = re.compile(r"co-?work|\bwork\s?spaces\b", re.IGNORECASE)
ATM_NAME = re.compile(r"\batm\b", re.IGNORECASE)


def categorise(taxonomy, basic_category=None):
    """(kind, chip tag or None) for an Overture place, or None when it is left out."""
    hierarchy = list((taxonomy or {}).get("hierarchy") or [])
    primary = (taxonomy or {}).get("primary")
    if primary and (not hierarchy or hierarchy[-1] != primary):
        hierarchy.append(primary)
    if not hierarchy and basic_category:
        hierarchy = [basic_category]
    if not hierarchy:
        return UNCATEGORISED
    # A dropped node anywhere in the hierarchy drops the place: "home_service/…/electrician".
    for node in hierarchy:
        if node in CATEGORY and CATEGORY[node] is DROP:
            return None
    for node in reversed(hierarchy):
        hit = CATEGORY.get(node)
        if hit:
            return hit
    return ("amenity", None)


def clean_name(name):
    """The name to index, or None when it is not one: NFKC (𝐃𝐋𝐅 → DLF), one line, no SEO tail."""
    if not isinstance(name, str):
        return None
    name = " ".join(unicodedata.normalize("NFKC", name).split())
    parts = SEO_SPLIT.split(name)
    if len(parts) > 1 and len(parts[0]) >= 3:
        name = parts[0]
    name = name.strip(" -–|,")
    if len(name) < 2 or len(name) > MAX_NAME or not any(c.isalpha() for c in name):
        return None
    if name.lower() in GENERIC_NAMES or NOT_A_NAME.search(name):
        return None
    return name


def _first(values, limit):
    for v in values or ():
        if isinstance(v, str):
            v = " ".join(v.split())
            if v and len(v) <= limit:
                return v
    return ""


def clean_website(url):
    """"https://www.wework.com/in-en?utm_source=…" → "www.wework.com/in-en" (as the OSM side writes it).
    A page longer than MAX_WEBSITE becomes its site's home page ("branch.axisbank.com"), or nothing
    when that is a social or link platform ("instagram.com/reel/…")."""
    if not isinstance(url, str) or not url.strip():
        return ""
    url = url.strip()
    try:
        parts = urllib.parse.urlsplit(url)
    except ValueError:
        return ""
    scheme, host = parts.scheme.lower(), parts.netloc.lower()
    if scheme not in ("http", "https") or not host or "@" in host:
        return ""
    query = urllib.parse.urlencode([(k, v) for k, v in urllib.parse.parse_qsl(parts.query, keep_blank_values=True)
                                    if not TRACKING_PARAM.match(k)])
    prefix = "" if scheme == "https" else "http://"
    page = (prefix + urllib.parse.urlunsplit(("", host, parts.path, query, ""))[2:]).rstrip("/")
    if len(page) <= MAX_WEBSITE:
        return page
    home = prefix + host
    bare = host[4:] if host.startswith("www.") else host
    if bare in PLATFORM_HOSTS or len(home) > MAX_WEBSITE:
        return ""
    return home


def _dedup_join(parts):
    seen, out = set(), []
    for p in parts:
        p = " ".join((p or "").split()).strip(" ,")
        if p and p.lower() not in seen:
            seen.add(p.lower())
            out.append(p)
    return out


def address_parts(addresses, name=""):
    """(address line, locality) from Overture's first address: "Tower B, 3rd Floor, Unitech Cyber Park, Sector 39",
    "Gurugram 122002". The line is cut at a comma to at most MAX_ADDRESS characters; a part that is
    the place's own name ("Windsor Chocolatier, 745") is left out."""
    a = next((x for x in addresses or () if isinstance(x, dict)), None)
    if not a:
        return "", ""
    locality = (a.get("locality") or "").strip()
    postcode = (a.get("postcode") or "").strip()
    loc = " ".join(p for p in (locality, postcode) if p)
    line, size = [], 0
    for part in _dedup_join((a.get("freeform") or "").split(",")):
        if part.lower() in (locality.lower(), postcode.lower(), loc.lower(), name.lower()):
            continue
        if size + len(part) + (2 if line else 0) > MAX_ADDRESS:
            break
        line.append(part)
        size += len(part) + (2 if len(line) > 1 else 0)
    return ", ".join(line), loc


def place_details(r, name=""):
    d = {}
    phone = _first(r.get("phones"), MAX_PHONE)
    if phone:
        d["p"] = phone
    for url in r.get("websites") or ():
        web = clean_website(url)
        if web:
            d["w"] = web
            break
    line, loc = address_parts(r.get("addresses"), name)
    if line:
        d["a"] = line
        if loc:
            d["lc"] = loc
    return d


def datasets_of(r):
    """{dataset: licence} of the sources the place itself comes from (not the confidence score)."""
    out = {}
    for s in r.get("sources") or ():
        if isinstance(s, dict) and not s.get("property") and s.get("dataset"):
            out[s["dataset"]] = s.get("license") or ""
    return out


def to_record(r, min_confidence=None):
    """One Overture place (a row as pyarrow's to_pylist gives it) → a candidate row, or None."""
    min_confidence = MIN_CONFIDENCE if min_confidence is None else min_confidence
    conf = r.get("confidence")
    if not isinstance(conf, (int, float)) or conf < min_confidence:
        return None
    if r.get("operating_status") in ("permanently_closed", "temporarily_closed", "closed"):
        return None
    name = clean_name((r.get("names") or {}).get("primary"))
    if not name:
        return None
    cat = categorise(r.get("taxonomy"), r.get("basic_category"))
    if (cat is None or cat[1] is None) and COWORKING.search(name):
        # "… Coworking Space" filed as a shop, an event venue or nothing
        cat = ("office", "amenity=coworking_space" if COWORKING_CHIP.search(name) else None)
    if not cat:
        return None
    kind, tag = cat
    bb = r.get("bbox") or {}
    lon, lat = bb.get("xmin"), bb.get("ymin")
    if not isinstance(lon, (int, float)) or not isinstance(lat, (int, float)):
        return None
    if tag is None and kind == "amenity" and ATM_NAME.search(name):
        tag = "amenity=atm"  # "Punjab National Bank ATM", filed as a bank
    rec = {"n": name, "k": kind, "r": RANK[kind], "x": round(lon, 5), "y": round(lat, 5),
           "t": [tag] if tag else [], "c": round(conf, 3)}
    d = place_details(r, name)
    if d:
        rec["d"] = d
    brand = r.get("brand") or {}
    bname = clean_name((brand.get("names") or {}).get("primary"))
    if bname:
        rec["b"] = bname
    if brand.get("wikidata"):
        rec["bw"] = brand["wikidata"]
    rec["s"] = sorted(datasets_of(r))
    return rec


# --------------------------------------------------------------------------
# The region: a box, or a polygon (border_gateways.Boundary) inside its box
# --------------------------------------------------------------------------
def parse_bbox(text):
    w, s, e, n = (float(v) for v in str(text).split(","))
    if not (w < e and s < n):
        raise ValueError(f"not a W,S,E,N box: {text}")
    return w, s, e, n


def _border_gateways():
    import importlib.util
    spec = importlib.util.spec_from_file_location(
        "border_gateways", os.path.join(os.path.dirname(os.path.abspath(__file__)), "border_gateways.py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def region_filter(bbox, poly=None):
    """(box, contains(lon, lat)): the region's polygon when there is a usable one, else its box."""
    w, s, e, n = bbox
    if poly:
        G = _border_gateways()
        boundary = G.Boundary(G.read_poly(poly))
        x0, y0, x1, y1 = boundary.bbox
        box = (max(w, x0), max(s, y0), min(e, x1), min(n, y1))
        return box, boundary.contains
    return bbox, lambda x, y: w <= x <= e and s <= y <= n


def row_group_overlaps(stats, box):
    """stats: (xmin_min, xmin_max, ymin_min, ymin_max) of a row group's bbox.xmin / bbox.ymin
    columns, or None (no statistics: read it). Places are points, so xmin/ymin is the place."""
    if stats is None or any(v is None for v in stats):
        return True
    x_lo, x_hi, y_lo, y_hi = stats
    w, s, e, n = box
    return x_hi >= w and x_lo <= e and y_hi >= s and y_lo <= n


# --------------------------------------------------------------------------
# Reading the release over HTTPS (range requests; standard library only)
# --------------------------------------------------------------------------
def _request(url, headers=None, tries=HTTP_TRIES):
    last = None
    for attempt in range(tries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "orbit-pack-builder", **(headers or {})})
            with urllib.request.urlopen(req, timeout=HTTP_TIMEOUT) as resp:
                return resp.read(), resp.headers
        except urllib.error.HTTPError as e:
            last = e
            if e.code not in (408, 429) and e.code < 500:
                raise
        except (urllib.error.URLError, OSError, http.client.HTTPException) as e:
            # HTTPException: a transfer cut off mid-body (IncompleteRead) is tried again too
            last = e
        if attempt + 1 < tries:
            time.sleep(2 ** attempt * 2)
    raise last


def list_prefixes(base, prefix):
    """Keys and common prefixes under prefix (S3 ListObjectsV2, all pages)."""
    keys, prefixes, token = [], [], None
    while True:
        q = {"list-type": "2", "prefix": prefix, "delimiter": "/"}
        if token:
            q["continuation-token"] = token
        body, _ = _request(base + "?" + urllib.parse.urlencode(q))
        text = body.decode("utf-8", "replace")
        keys += re.findall(r"<Key>([^<]+)</Key>", text)
        prefixes += re.findall(r"<CommonPrefixes>\s*<Prefix>([^<]+)</Prefix>", text)
        m = re.search(r"<NextContinuationToken>([^<]+)</NextContinuationToken>", text)
        if "<IsTruncated>true</IsTruncated>" not in text or not m:
            return keys, prefixes
        token = m.group(1)


def newest_release(prefixes):
    """The newest release id among "release/<id>/" prefixes ("2026-11-18.0"), or None."""
    best = None
    for p in prefixes:
        rid = p.rstrip("/").rsplit("/", 1)[-1]
        m = RELEASE_RE.match(rid)
        if m:
            key = tuple(int(g) for g in m.groups())
            if best is None or key > best[0]:
                best = (key, rid)
    return best[1] if best else None


def pick_release(base=BASE_URL, override=None):
    """OVERTURE_RELEASE (or override) when set, else the newest release in the bucket."""
    override = override or os.environ.get("OVERTURE_RELEASE")
    if override:
        if not RELEASE_RE.match(override):
            raise ValueError(f"not an Overture release id: {override!r} (expected e.g. 2026-11-18.0)")
        return override
    _, prefixes = list_prefixes(base, "release/")
    rid = newest_release(prefixes)
    if not rid:
        raise RuntimeError(f"no release listed under {base}release/")
    return rid


class HttpRangeFile(io.RawIOBase):
    """A read-only, seekable file over HTTP range requests (what pyarrow needs to read a footer and row groups)."""

    def __init__(self, url, size=None):
        super().__init__()
        self.url, self.pos, self.requests, self.bytes_read = url, 0, 0, 0
        self.cache_start, self.cache = 0, b""
        self.spans = []  # [(start, bytes)] fetched ahead by prefetch()
        if size is None:
            _, headers = _request(url, {"Range": "bytes=0-0"})
            total = (headers.get("Content-Range") or "").rsplit("/", 1)[-1]
            size = int(total) if total.isdigit() else int(headers.get("Content-Length") or 0)
        self.size = size

    def readable(self):
        return True

    def seekable(self):
        return True

    def tell(self):
        return self.pos

    def seek(self, offset, whence=io.SEEK_SET):
        base = {io.SEEK_SET: 0, io.SEEK_CUR: self.pos, io.SEEK_END: self.size}[whence]
        self.pos = max(0, base + offset)
        return self.pos

    def readinto(self, buf):
        n = min(len(buf), self.size - self.pos)
        if n <= 0:
            return 0
        end = self.pos + n
        for start, data in self.spans:
            if start <= self.pos and end <= start + len(data):
                self.cache_start, self.cache = start, data
                break
        if not (self.cache_start <= self.pos and end <= self.cache_start + len(self.cache)):
            start = self.pos
            stop = min(self.size, max(end, start + READ_AHEAD)) - 1
            data, _ = _request(self.url, {"Range": f"bytes={start}-{stop}"})
            self.requests += 1
            self.bytes_read += len(data)
            self.cache_start, self.cache = start, data
        off = self.pos - self.cache_start
        chunk = self.cache[off:off + n]
        buf[:len(chunk)] = chunk
        self.pos += len(chunk)
        return len(chunk)

    def prefetch(self, ranges, workers=PARALLEL_REQUESTS):
        """Fetch byte ranges [(start, end)] at once (in parallel), so reading them needs no more requests."""
        from concurrent.futures import ThreadPoolExecutor

        def get(r):
            data, _ = _request(self.url, {"Range": f"bytes={r[0]}-{r[1] - 1}"})
            return r[0], data
        with ThreadPoolExecutor(max_workers=workers) as pool:
            self.spans = list(pool.map(get, ranges))
        self.requests += len(ranges)
        self.bytes_read += sum(len(d) for _, d in self.spans)
        self.cache_start, self.cache = 0, b""

    def drop_prefetched(self):
        self.spans = []
        self.cache_start, self.cache = 0, b""


def _stats(md, rg, xi, yi):
    sx, sy = md.row_group(rg).column(xi).statistics, md.row_group(rg).column(yi).statistics
    if sx is None or sy is None or not sx.has_min_max or not sy.has_min_max:
        return None
    return sx.min, sx.max, sy.min, sy.max


def _span(md, g):
    """(start, end) of row group g's bytes in the file (all its column chunks)."""
    rg = md.row_group(g)
    starts, ends = [], []
    for c in range(rg.num_columns):
        col = rg.column(c)
        start = col.data_page_offset
        if col.has_dictionary_page and col.dictionary_page_offset is not None:
            start = min(start, col.dictionary_page_offset)
        starts.append(start)
        ends.append(start + col.total_compressed_size)
    return min(starts), max(ends)


def read_places(sources, box, contains, log=None):
    """Rows (dicts) of the places inside the region, from Parquet files (paths or file objects)."""
    import pyarrow.parquet as pq  # only here: the mapping above needs no third-party module
    for src in sources:
        f = pq.ParquetFile(src)
        md = f.metadata
        paths = [md.schema.column(i).path for i in range(md.num_columns)]
        if "bbox.xmin" not in paths or "bbox.ymin" not in paths:
            raise RuntimeError("the places file has no bbox.xmin / bbox.ymin column")
        xi, yi = paths.index("bbox.xmin"), paths.index("bbox.ymin")
        groups = [g for g in range(md.num_row_groups) if row_group_overlaps(_stats(md, g, xi, yi), box)]
        if log and groups:
            log(f"{getattr(src, 'url', src)}: {len(groups)} of {md.num_row_groups} row groups overlap the region")
        if not groups:
            continue
        names = set(f.schema_arrow.names)
        cols = [c for c in COLUMNS if c in names]
        for i in range(0, len(groups), PARALLEL_REQUESTS):
            batch = groups[i:i + PARALLEL_REQUESTS]
            if hasattr(src, "prefetch"):
                src.prefetch([_span(md, g) for g in batch])
            for g in batch:
                for r in f.read_row_group(g, columns=cols).to_pylist():
                    bb = r.get("bbox") or {}
                    x, y = bb.get("xmin"), bb.get("ymin")
                    if x is not None and y is not None and contains(x, y):
                        yield r
            if hasattr(src, "drop_prefetched"):
                src.drop_prefetched()


def convert(rows, min_confidence=None):
    """Candidate records and {dataset: licence} of the kept ones, plus counts of what was dropped."""
    out, datasets, dropped = [], {}, {"confidence": 0, "category_or_name": 0, "closed": 0}
    min_confidence = MIN_CONFIDENCE if min_confidence is None else min_confidence
    for r in rows:
        conf = r.get("confidence")
        if not isinstance(conf, (int, float)) or conf < min_confidence:
            dropped["confidence"] += 1
            continue
        if r.get("operating_status") in ("permanently_closed", "temporarily_closed", "closed"):
            dropped["closed"] += 1
            continue
        rec = to_record(r, min_confidence)
        if rec is None:
            dropped["category_or_name"] += 1
            continue
        out.append(rec)
        datasets.update(datasets_of(r))
    return out, datasets, dropped


def write(path, release, bbox, records, datasets, dropped):
    tmp = path + ".part"
    with open(tmp, "w", encoding="utf-8") as f:
        head = {"release": release, "bbox": list(bbox), "rows": len(records),
                "min_confidence": MIN_CONFIDENCE, "datasets": dict(sorted(datasets.items())), "dropped": dropped}
        f.write(json.dumps(head, ensure_ascii=False) + "\n")
        for rec in records:
            f.write(json.dumps(rec, ensure_ascii=False, separators=(",", ":")) + "\n")
    os.replace(tmp, path)


def read(path):
    """(header, records) of a file written by write()."""
    with open(path, encoding="utf-8") as f:
        head = json.loads(f.readline() or "{}")
        return head, [json.loads(line) for line in f if line.strip()]


def log(msg):
    print(f"overture: {msg}", file=sys.stderr)


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    sub = ap.add_subparsers(dest="cmd", required=True)
    sub.add_parser("release", help="print the newest release id")
    for name in ("fetch", "convert"):
        p = sub.add_parser(name)
        p.add_argument("--bbox", required=True, help="W,S,E,N")
        p.add_argument("--poly", default="", help="the region's .poly outline (optional)")
        p.add_argument("--release", default="", help="release id (default: OVERTURE_RELEASE, else the newest)")
        if name == "convert":
            p.add_argument("parquet", nargs="+")
        p.add_argument("out")
    a = ap.parse_args(argv)
    if a.cmd == "release":
        print(pick_release())
        return 0
    bbox = parse_bbox(a.bbox)
    poly = a.poly if a.poly and os.path.isfile(a.poly) else None
    box, contains = region_filter(bbox, poly)
    t0 = time.time()
    if a.cmd == "convert":
        release = a.release or os.environ.get("OVERTURE_RELEASE") or ""
        sources = a.parquet
    else:
        try:
            import pyarrow  # noqa: F401
        except ImportError:
            log("pyarrow is not installed (pip install -r infra/scripts/requirements-overture.txt)")
            return 3
        release = pick_release(override=a.release or None)
        prefix = f"release/{release}/theme=places/type=place/"
        keys, _ = list_prefixes(BASE_URL, prefix)
        keys = [k for k in keys if k.endswith(".parquet")]
        if not keys:
            raise RuntimeError(f"no places files under {BASE_URL}{prefix}")
        log(f"release {release}: {len(keys)} places files; region box {','.join(str(v) for v in box)}"
            + (f", polygon {poly}" if poly else ""))
        sources = [HttpRangeFile(BASE_URL + urllib.parse.quote(k)) for k in keys]
    seen = [0]

    def counted(rows):
        # streamed: a country's raw rows would not fit in memory, its kept records do
        for r in rows:
            seen[0] += 1
            yield r

    records, datasets, dropped = convert(counted(read_places(sources, box, contains, log)))
    write(a.out, release, bbox, records, datasets, dropped)
    fetched = sum(getattr(s, "bytes_read", 0) for s in sources)
    log(f"{seen[0]} places in the region, {len(records)} kept (dropped: {dropped}); "
        + (f"{fetched / 1e6:.1f} MB read, " if fetched else "") + f"{time.time() - t0:.0f} s → {a.out}")
    return 0


def _exit(code):
    """Leave without the interpreter's teardown once the work is done and written.

    pyarrow keeps native thread pools; at interpreter shutdown one of them can still be
    joinable, and the C++ runtime then aborts the process ("terminate called without an
    active exception", exit -6) after the output file was already written in full. The
    output is replaced atomically before this, so skipping the teardown loses nothing.
    """
    sys.stdout.flush()
    sys.stderr.flush()
    os._exit(code)


if __name__ == "__main__":
    try:
        rc = main()
    except SystemExit as e:  # argparse errors and --help
        rc = e.code if isinstance(e.code, int) or e.code is None else 1
        if rc == 1 and not isinstance(e.code, int):
            print(e.code, file=sys.stderr)
    except Exception as e:  # noqa: BLE001 — the caller falls back to OSM only, and says why
        log(f"failed: {type(e).__name__}: {e}")
        rc = 1
    _exit(rc or 0)
