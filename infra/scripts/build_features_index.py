#!/usr/bin/env python3
"""Road features for navigation (cameras, tolls, services, exits, parking, fuel, EV charging,
traffic signals, average-speed check zones).

Input:  GeoJSONSeq from `osmium export` of the filtered features, and optionally an OSM XML
        file (`osmium cat -f osm`) of the type=enforcement relations with their members.
Output: JSON {"v":1,"kinds":[...],"items":[[kind, lon, lat, label, extra], ...]}
        label = name/ref; extra = short tags string (e.g. "fee,underground" for parking,
        "maxspeed=60" for cameras). © OpenStreetMap contributors, ODbL.
        "kinds" lists every kind this builder writes (KINDS), whether or not the region has
        one, so a reader can tell "no traffic signals mapped here" from "built before
        signals". Readers ignore kinds and top-level keys they do not know.

Traffic signals (kind "signals", label and extra ""): highway=traffic_signals and
pedestrian lights (highway=crossing + crossing=traffic_signals), without
traffic_signals=emergency or blinker. A node within SIGNAL_MERGE_M of one already
written is left out, so a junction mapped with one node per approach is about one row.

Average-speed check zones: a relation type=enforcement + enforcement=average_speed
becomes two rows, "avgspeed_start" at its `from` member and "avgspeed_end" at its
`to` member (without from and to, the first and last `device` members in member
order, when there are two or more). Both rows carry the same extra:

    zone=123        the relation id, pairing the two ends
    maxspeed=80     the relation's maxspeed (else a device's), when numeric
    unit=mph        only when that limit is in mph (km/h otherwise)

e.g. "zone=123;maxspeed=80". A zone is one-directional: the app uses it only when
the route passes its start before its end. Speed cameras tagged
enforcement=average_speed get ";enforcement=average_speed" after their maxspeed
field; a camera row alone does not make a zone (its other end is unknown).
A camera's own limit is written as for zones: "maxspeed=50", or "maxspeed=30;unit=mph"
(indexes built before this carry the raw OSM value, e.g. "maxspeed=30 mph", which the
app also reads); a maxspeed that is not a number (none, signals, RU:urban) is left out.

Service areas (kinds "services" and "rest_area") carry what they offer in
"extra", as `;`-separated `key=value` fields (empty when nothing is known):

    a=pfctrsh       amenities, one letter each, always in this order:
                    p parking, f fuel, c EV charging, t toilets,
                    r food (restaurant, fast food, café, food court), s shop, h hotel
    fuel=Sinopec    fuel brand (else operator); two different ones joined by " / "
    ev=State Grid   charging operator (else brand), the same way

e.g. "a=pfctrs;fuel=Sinopec;ev=State Grid". Fields that are not known are left
out, unknown keys are to be ignored by readers, and values never contain ";"
or "=". The amenities come from the area's own tags (toilets=yes, fuel=yes, …)
and from the OSM objects inside the area (or within SERVICE_RADIUS_M of a
service area mapped as a node): amenity=fuel, charging_station, toilets,
restaurant, fast_food, cafe, food_court, parking; shop=*; tourism=hotel, motel.
Indexes built before this format have "" there, which readers treat as
"amenities unknown". Toll booths (barrier=toll_booth) are kind "toll" with
their name as the label.

Charging stations (kind "charging", label = name) say what OSM says of them in
"extra", as `;`-separated `key=value` fields, each only when tagged:

    c=4                     capacity: how many vehicles can charge at once
    op=Tata Power           operator (else brand)
    s=type2_combo,chademo   socket types: the OSM socket:<type> keys tagged with a
                            count or yes, in the order of SOCKETS

e.g. "c=4;op=Tata Power;s=type2_combo,type2". Power output, prices and opening
hours are not written. Indexes built before this format have the bare capacity
tag there ("4"), which readers still take as the capacity.

Landmarks for directions (kind "landmark", label = name, extra = category): prominent named
places a person can point at, for "turn left after the HDFC Bank". extra is the category code,
then `;b` when the place is a brand or well known (it has brand, wikidata or wikipedia tags;
stations always):

    bank atm temple mosque church gurdwara worship metro rail hospital school college
    mall police post restaurant

e.g. "bank;b", "temple". Only named places go in; an ATM needs a brand or operator, a
restaurant a brand. Petrol pumps with a brand are the existing "fuel" rows. Two rows of one
category and name within LANDMARK_MERGE_M are one (a node and its building). All of them are
stored, not just those near a junction: a pack has no road graph at this step, and the
app only looks at the ones within 50 m of a turn of the route, so the cost is size alone
(about 50 bytes a row, see test_landmark_rows_are_compact). Readers ignore unknown categories.

Station gates (kind "gate", label = the entrance's name, extra "ref=3"): railway=subway_entrance
nodes, as mapped for metro stations. Needs a ref or a name. "exit" is added to the extra for
an exit-only entrance (entrance=exit or exit=yes), e.g. "ref=3;exit".

Walking features (kinds "steps", "footbridge", "underpass", "level_crossing", label = name,
extra "len=45" in metres, "n=24" for a counted flight of steps): highway=steps, a footway/path/
pedestrian way/cycleway on a bridge (a footbridge) or in a tunnel (an underpass), and
railway=level_crossing or railway=crossing nodes. The position is the middle of the way.
A level crossing's extra says which: "road" (railway=level_crossing, a road over the tracks)
or "foot" (railway=crossing, a footpath over them), so a car warning skips the footpaths.
Packs built before this have extra "" on both.

Speed breakers (kind "bump", label ""): traffic_calming nodes that make a car slow down over
them, with the OSM subtype as the extra: "bump", "hump", "table", "cushion", "rumble_strip",
"mini_bumps", "yes" (unspecified)... A value that is not a bump in the road (island, choker,
chicane, planter, painted_table and other narrowings or markings) and traffic_calming=no give
no row, nor do ways. Two rows at the same place (to about 1 m) are one; nearby bumps are all
kept, since the one on the other carriageway is only metres away and the app matches each to
the route line. Packs built before this have no "bump" rows and do not list the kind.

Closed lanes (kind "lane_closed", label ""): one row per way and direction of
travel where OSM says some, but not all, of its lanes may not be used by a
private car. The position is the way's last point in that direction (where the
lanes lead); "extra" is

    lanes=-xb-      one letter per lane, left to right as the driver sees them:
                    - open, x no access for cars (access/vehicle/motor_vehicle/
                    motorcar:lanes = no, private, delivery, agricultural,
                    forestry), b reserved for buses (bus/psv:lanes = designated
                    or only, cars not explicitly allowed), h reserved for
                    high-occupancy vehicles (hov:lanes = designated or only;
                    Orbit assumes a lone driver)
    line=…          the way in that direction, Google encoded polyline at 1e-5°

e.g. "lanes=--b;line=_ibE_seK…". `:lanes` values count left to right in the
direction of travel; on a two-way road only `:lanes:forward` and
`:lanes:backward` are read. A direction with time-dependent rules
(`…:lanes…:conditional`) or lane lists of different lengths gets no row: the
app should rather show nothing than a ✕ that is wrong half the day. The app
uses a row only where its lane count matches the router's lane list at the
maneuver.

Border gateways (kind "gateway", from border_gateways.py, passed as the fourth
argument): points on major roads where a road crosses the region's boundary,
for routing across two downloaded regions. label is the road's ref or name,
"extra" is `hw=<road class>;d=out|in|both;b=<bearing out of the region>`.
Readers that do not know the kind skip the rows.
"""
import json
import math
import sys
from collections import Counter

#: A service area mapped as a single node: amenities within this distance belong to it.
SERVICE_RADIUS_M = 150.0
#: Slack around a service area's outline (mapping is rarely exact at the edges).
AREA_SLACK_M = 30.0
#: Order of the amenity letters in "a=…".
AMENITY_ORDER = "pfctrsh"
FOOD = ("restaurant", "fast_food", "cafe", "food_court")
GRID_DEG = 0.01  # ~1 km cells for the service-area lookup
#: A traffic-signal node closer than this to one already written belongs to the same junction.
SIGNAL_MERGE_M = 30.0
SIGNAL_GRID_DEG = 0.001  # ~100 m cells for the signal merge
#: Every kind this builder writes (the index's "kinds").
KINDS = ("camera", "toll", "services", "rest_area", "exit", "parking", "fuel", "charging",
         "signals", "avgspeed_start", "avgspeed_end", "lane_closed",
         "landmark", "gate", "steps", "footbridge", "underpass", "level_crossing", "gateway", "bump")
#: traffic_calming values that are a bump a car drives over (the "bump" rows' extra). Anything else
#: (island, choker, chicane, planter, painted_table, no...) narrows or marks the road, or is not one.
BUMPS = ("yes", "bump", "hump", "table", "cushion", "rumble_strip", "mini_bumps", "speed_bump", "speed_hump")
#: OSM socket types (socket:<type>) a charging row names, in this order (see the module doc).
SOCKETS = ("type2_combo", "type1_combo", "chademo", "type2", "type2_cable", "type1",
           "tesla_supercharger", "nacs", "gb_dc", "gb_ac", "type3c", "schuko")
#: Two landmark rows of one category and name closer than this are one place.
LANDMARK_MERGE_M = 60.0
#: Ways a person walks on: a bridge of these is a footbridge, a tunnel an underpass.
WALKWAYS = ("footway", "path", "pedestrian", "cycleway", "corridor")
WORSHIP = {"hindu": "temple", "muslim": "mosque", "christian": "church", "sikh": "gurdwara"}
METRO_STATIONS = ("subway", "light_rail", "monorail")
#: Per-lane keys saying whether a private car may use a lane, most specific first.
CAR_KEYS = ("motorcar", "motor_vehicle", "vehicle", "access")
CAR_CLOSED = {"no", "private", "delivery", "agricultural", "forestry"}
CAR_OPEN = {"yes", "designated", "permissive", "destination", "customers"}
#: Per-lane keys of lanes reserved for other traffic, with the letter they get in "lanes=".
RESERVED_KEYS = (("bus", "b"), ("psv", "b"), ("hov", "h"))
RESERVED = {"designated", "only"}
#: Every key the lane rows read (build-search-index.sh filters ways on these).
LANE_KEYS = tuple(f"{k}:lanes{d}" for k in CAR_KEYS + tuple(k for k, _ in RESERVED_KEYS) for d in ("", ":forward", ":backward"))


def centre(geom):
    t, c = geom["type"], geom["coordinates"]
    if t == "Point":
        return c
    ring = c[0] if t == "Polygon" else c[0][0] if t == "MultiPolygon" else c if t == "LineString" else None
    if not ring:
        return None
    xs = [p[0] for p in ring]
    ys = [p[1] for p in ring]
    return [(min(xs) + max(xs)) / 2, (min(ys) + max(ys)) / 2]


def outer_rings(geom):
    """The outlines of an area: polygon outer rings, or a closed line (a way exported as a line)."""
    t, c = geom["type"], geom["coordinates"]
    if t == "Polygon":
        return [c[0]] if c else []
    if t == "MultiPolygon":
        return [p[0] for p in c if p]
    if t == "LineString" and len(c) >= 4 and c[0] == c[-1]:
        return [c]
    return []


def is_signal(p):
    """A traffic light a driver stops at (not an emergency or a flashing one)."""
    if p.get("traffic_signals") in ("emergency", "blinker"):
        return False
    return p.get("highway") == "traffic_signals" or (p.get("highway") == "crossing" and p.get("crossing") == "traffic_signals")


CARDINALS = ("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW")


def camera_direction(p):
    """The direction of the traffic a speed camera checks, whole degrees 0..359, from its
    `direction` tag (degrees or a compass point), else None. "forward"/"backward" (relative to a
    way the row does not keep), "both" and lists say nothing the app can use. The app drops a
    camera whose direction is against the route (the other carriageway's)."""
    v = (p.get("direction") or "").strip().upper()
    if not v:
        return None
    if v in CARDINALS:
        return CARDINALS.index(v) * 45 // 2
    try:
        d = float(v)
    except ValueError:
        return None
    if not math.isfinite(d):
        return None
    return int(round(d)) % 360


def camera_speed_fields(v):
    """A speed camera's limit as extra fields: "maxspeed=50", or "maxspeed=30" + "unit=mph" in mph
    (the zone rows' form). A value that is not a number of km/h or mph (none, signals, RU:urban)
    gives no field. The app also reads the raw values older packs carry ("maxspeed=30 mph")."""
    speed = speed_value(v)
    if not speed:
        return []
    fields = [f"maxspeed={speed[0]}"]
    if speed[1]:
        fields.append(f"unit={speed[1]}")
    return fields


def classify(p):
    if p.get("highway") == "speed_camera" or p.get("enforcement") in ("maxspeed", "average_speed"):
        bits = camera_speed_fields(p.get("maxspeed"))
        if p.get("enforcement") == "average_speed":
            bits.append("enforcement=average_speed")
        d = camera_direction(p)
        if d is not None:
            bits.append(f"direction={d}")
        return "camera", ";".join(bits)
    if is_signal(p):
        return "signals", ""
    if p.get("barrier") == "toll_booth":
        return "toll", ""
    if p.get("highway") in ("services", "rest_area"):
        return p["highway"], ""
    if p.get("highway") == "motorway_junction":
        return "exit", p.get("ref", "")
    if p.get("amenity") == "parking" and p.get("access") not in ("private", "no"):
        bits = []
        if p.get("fee") == "yes":
            bits.append("fee")
        if p.get("fee") == "no":
            bits.append("free")
        if p.get("parking") in ("underground", "multi-storey"):
            bits.append(p["parking"])
        if p.get("capacity"):
            bits.append(f"capacity={p['capacity']}")
        return "parking", ",".join(bits)
    if p.get("amenity") == "fuel":
        return "fuel", p.get("brand", "")
    if p.get("amenity") == "charging_station":
        return "charging", charging_extra(p)
    return None, ""


def charging_extra(p):
    """A charging station's extra: capacity, operator and socket types, each only when tagged (see the module doc)."""
    bits = []
    cap = str(p.get("capacity", "")).strip()
    if cap.isdigit() and int(cap) > 0:
        bits.append(f"c={int(cap)}")
    op = clean(p.get("operator") or p.get("brand") or "")
    if op:
        bits.append(f"op={op}")
    sockets = [s for s in SOCKETS if socket_tagged(p.get(f"socket:{s}"))]
    if sockets:
        bits.append("s=" + ",".join(sockets))
    return ";".join(bits)


def socket_tagged(v):
    """socket:<type>=2 or =yes: the station has it; no, 0 or untagged: not known to."""
    v = str(v or "").strip().lower()
    return v == "yes" or (v.isdigit() and int(v) > 0)


def name_of(p):
    return " ".join((p.get("name:en") or p.get("name") or "").split())[:60]


def known(p):
    """A brand or a well-known place (it has brand, wikidata or wikipedia tags)."""
    return any(p.get(k) for k in ("brand", "brand:wikidata", "wikidata", "wikipedia", "operator:wikidata"))


def landmark_of(p):
    """(category, name, prominent) of a place worth naming in directions, else None (see the module doc)."""
    a = p.get("amenity")
    if p.get("railway") == "station" and not p.get("disused") and not p.get("abandoned"):
        name = name_of(p)
        if not name or p.get("station") in ("tram", "bus"):
            return None
        metro = p.get("station") in METRO_STATIONS or p.get("subway") == "yes"
        return ("metro" if metro else "rail"), name, True
    if a == "bank":
        name = name_of(p) or clean(p.get("brand", ""), 60)
        return ("bank", name, known(p)) if name else None
    if a == "atm":
        # Only a branded or operated machine is something people name.
        name = name_of(p) or clean(p.get("brand") or p.get("operator") or "", 60)
        return ("atm", name, known(p)) if name and (p.get("brand") or p.get("operator")) else None
    if a == "place_of_worship":
        name = name_of(p)
        return (WORSHIP.get(p.get("religion"), "worship"), name, known(p)) if name else None
    if a in ("hospital", "school", "police", "post_office") or p.get("shop") == "mall":
        name = name_of(p)
        cat = {"hospital": "hospital", "school": "school", "police": "police", "post_office": "post"}.get(a, "mall")
        return (cat, name, known(p)) if name else None
    if a in ("college", "university"):
        name = name_of(p)
        return ("college", name, known(p)) if name else None
    if a in ("restaurant", "fast_food") and (p.get("brand") or p.get("brand:wikidata")):
        name = name_of(p) or clean(p.get("brand", ""), 60)
        return ("restaurant", name, True) if name else None
    return None


def gate_of(p):
    """(label, extra) of a station entrance (railway=subway_entrance) that has a ref or a name, else None."""
    if p.get("railway") != "subway_entrance":
        return None
    ref = clean(p.get("ref") or p.get("ref:en") or "", 12)
    name = name_of(p)
    if not ref and not name:
        return None
    bits = [f"ref={ref}"] if ref else []
    if p.get("entrance") == "exit" or p.get("exit") == "yes":
        bits.append("exit")
    return name, ";".join(bits)


def line_length(coords):
    return sum(metres(coords[i], coords[i + 1]) for i in range(len(coords) - 1))


def line_middle(coords):
    """The point half way along a line (not the middle of its box, which a curve leaves)."""
    half = line_length(coords) / 2
    run = 0.0
    for i in range(len(coords) - 1):
        seg = metres(coords[i], coords[i + 1])
        if seg > 0 and run + seg >= half:
            t = (half - run) / seg
            return [coords[i][0] + (coords[i + 1][0] - coords[i][0]) * t, coords[i][1] + (coords[i + 1][1] - coords[i][1]) * t]
        run += seg
    return coords[-1]


def walk_of(p, geom):
    """(kind, position, extra) of a step, footbridge, underpass or level crossing, else None."""
    t = geom.get("type")
    if t == "Point":
        if p.get("railway") == "level_crossing":
            return "level_crossing", geom["coordinates"], "road"
        if p.get("railway") == "crossing":
            return "level_crossing", geom["coordinates"], "foot"
        return None
    if t != "LineString" or len(geom["coordinates"]) < 2:
        return None
    hw = p.get("highway")
    if hw == "steps":
        kind = "steps"
    elif hw in WALKWAYS and p.get("bridge") not in (None, "", "no"):
        kind = "footbridge"
    elif hw in WALKWAYS and p.get("tunnel") in ("yes", "building_passage"):
        kind = "underpass"
    else:
        return None
    coords = geom["coordinates"]
    bits = [f"len={int(round(line_length(coords)))}"]
    if kind == "steps" and (p.get("step_count") or "").isdigit():
        bits.append(f"n={p['step_count']}")
    return kind, line_middle(coords), ";".join(bits)


def bump_of(p, geom):
    """The extra ("bump", "hump", "table"...) of a speed breaker node, else None (see the module doc)."""
    if geom.get("type") != "Point":
        return None
    v = (p.get("traffic_calming") or "").strip().lower()
    return v if v in BUMPS else None


class PlaceMerge:
    """One landmark row per place: the same category and name within LANDMARK_MERGE_M is dropped."""

    def __init__(self):
        self.seen = {}

    def keep(self, cat, name, pt):
        pts = self.seen.setdefault((cat, name.lower()), [])
        if any(metres(pt, q) < LANDMARK_MERGE_M for q in pts):
            return False
        pts.append(pt)
        return True


def yes(v):
    return v not in (None, "", "no", "none")


def own_amenities(p):
    """Amenity letters that a service area's own tags state (toilets=yes, fuel=yes…)."""
    out = set()
    if yes(p.get("parking")) or p.get("amenity") == "parking":
        out.add("p")
    if yes(p.get("fuel")) or p.get("amenity") == "fuel":
        out.add("f")
    if yes(p.get("charging_station")) or yes(p.get("charging")) or p.get("amenity") == "charging_station":
        out.add("c")
    if yes(p.get("toilets")) or p.get("amenity") == "toilets":
        out.add("t")
    if yes(p.get("restaurant")) or yes(p.get("food")) or p.get("amenity") in FOOD:
        out.add("r")
    if yes(p.get("shop")):
        out.add("s")
    if yes(p.get("hotel")) or yes(p.get("motel")):
        out.add("h")
    return out


def amenity_of(p):
    """What one OSM object offers a service area it stands in: (letters, fuel brand, charging operator)."""
    if p.get("highway") in ("services", "rest_area"):
        return set(), "", ""
    letters = set()
    fuel = ev = ""
    a = p.get("amenity")
    if a == "fuel":
        letters.add("f")
        fuel = p.get("brand") or p.get("operator") or ""
    elif a == "charging_station":
        letters.add("c")
        ev = p.get("operator") or p.get("brand") or ""
    elif a == "toilets":
        letters.add("t")
    elif a in FOOD:
        letters.add("r")
    elif a == "parking" and p.get("access") not in ("private", "no"):
        letters.add("p")
    if yes(p.get("shop")):
        letters.add("s")
    if p.get("tourism") in ("hotel", "motel"):
        letters.add("h")
    if yes(p.get("toilets")):
        letters.add("t")
    return letters, fuel, ev


def clean(v, limit=40):
    """A value for extra: one line, no field separators."""
    return " ".join(str(v).replace(";", " ").replace("=", " ").replace("|", " ").split())[:limit]


def encode_extra(letters, fuel, ev):
    """The service-area extra string (see the module doc)."""
    fields = []
    a = "".join(ch for ch in AMENITY_ORDER if ch in letters)
    if a:
        fields.append("a=" + a)
    for key, names in (("fuel", fuel), ("ev", ev)):
        # the most common names first; ties keep the order they were found in
        top = [n for n, _ in Counter(c for c in (clean(n) for n in names) if c).most_common(2)]
        if top:
            fields.append(key + "=" + " / ".join(top))
    return ";".join(fields)


def metres_to_deg(m, lat):
    dlat = m / 111_320.0
    dlon = m / (111_320.0 * max(0.1, math.cos(math.radians(lat))))
    return dlon, dlat


def inside(pt, ring):
    """Ray casting: is pt inside the ring (lon/lat, small areas)."""
    x, y = pt
    n = len(ring)
    hit = False
    j = n - 1
    for i in range(n):
        xi, yi = ring[i][0], ring[i][1]
        xj, yj = ring[j][0], ring[j][1]
        if (yi > y) != (yj > y) and x < (xj - xi) * (y - yi) / ((yj - yi) or 1e-12) + xi:
            hit = not hit
        j = i
    return hit


def near_ring(pt, ring, m):
    """Is pt within m metres of the ring's edge (equirectangular, fine at this scale)?"""
    k = math.cos(math.radians(pt[1]))
    px, py = pt[0] * k * 111_320.0, pt[1] * 111_320.0
    best = float("inf")
    for i in range(len(ring) - 1):
        ax, ay = ring[i][0] * k * 111_320.0, ring[i][1] * 111_320.0
        bx, by = ring[i + 1][0] * k * 111_320.0, ring[i + 1][1] * 111_320.0
        dx, dy = bx - ax, by - ay
        L = dx * dx + dy * dy
        t = 0.0 if L == 0 else max(0.0, min(1.0, ((px - ax) * dx + (py - ay) * dy) / L))
        best = min(best, math.hypot(px - (ax + t * dx), py - (ay + t * dy)))
    return best <= m


def metres(a, b):
    k = math.cos(math.radians((a[1] + b[1]) / 2))
    return math.hypot((a[0] - b[0]) * k, a[1] - b[1]) * 111_320.0


class ServiceArea:
    """A service area or rest area and what was found in it."""

    def __init__(self, pt, rings, props):
        self.pt = pt
        self.rings = rings
        self.letters = own_amenities(props)
        self.fuel = []
        self.ev = []
        if props.get("amenity") == "fuel":
            self.fuel.append(props.get("brand") or props.get("operator") or "")
        if rings:
            xs = [p[0] for r in rings for p in r]
            ys = [p[1] for r in rings for p in r]
            dlon, dlat = metres_to_deg(AREA_SLACK_M, pt[1])
            self.bbox = (min(xs) - dlon, min(ys) - dlat, max(xs) + dlon, max(ys) + dlat)
        else:
            dlon, dlat = metres_to_deg(SERVICE_RADIUS_M, pt[1])
            self.bbox = (pt[0] - dlon, pt[1] - dlat, pt[0] + dlon, pt[1] + dlat)

    def contains(self, q):
        x0, y0, x1, y1 = self.bbox
        if not (x0 <= q[0] <= x1 and y0 <= q[1] <= y1):
            return False
        if not self.rings:
            return metres(self.pt, q) <= SERVICE_RADIUS_M
        return any(inside(q, r) or near_ring(q, r, AREA_SLACK_M) for r in self.rings)

    def add(self, letters, fuel, ev):
        self.letters |= letters
        if fuel:
            self.fuel.append(fuel)
        if ev:
            self.ev.append(ev)

    def extra(self):
        return encode_extra(self.letters, self.fuel, self.ev)


def speed_value(v):
    """maxspeed "80" -> (80, ""), "50 mph" -> (50, "mph"); anything else (none, signals, RU:urban) -> None."""
    if not v:
        return None
    t = str(v).strip().lower()
    unit = ""
    if t.endswith("mph"):
        unit, t = "mph", t[:-3].strip()
    elif t.endswith("km/h"):
        t = t[:-4].strip()
    return (int(t), unit) if t.isdigit() and 0 < int(t) < 300 else None


def zone_extra(rid, speed):
    """The extra of both rows of a zone (see the module doc)."""
    fields = [f"zone={rid}"]
    if speed:
        fields.append(f"maxspeed={speed[0]}")
        if speed[1]:
            fields.append(f"unit={speed[1]}")
    return ";".join(fields)


def read_osm(path):
    """Nodes, ways and relations of a small OSM XML file (the filtered enforcement relations)."""
    import xml.etree.ElementTree as ET
    nodes, ways, rels = {}, {}, []
    for _, el in ET.iterparse(path, events=("end",)):
        if el.tag == "node":
            tags = {t.get("k"): t.get("v") for t in el.iter("tag")}
            nodes[el.get("id")] = ([float(el.get("lon")), float(el.get("lat"))], tags)
            el.clear()
        elif el.tag == "way":
            ways[el.get("id")] = [nd.get("ref") for nd in el.iter("nd")]
            el.clear()
        elif el.tag == "relation":
            tags = {t.get("k"): t.get("v") for t in el.iter("tag")}
            members = [(m.get("type"), m.get("ref"), m.get("role") or "") for m in el.iter("member")]
            rels.append((el.get("id"), tags, members))
            el.clear()
    return nodes, ways, rels


def member_point(kind, ref, nodes, ways):
    """Where a member is: a node's position, else a way's middle node."""
    if kind == "node" and ref in nodes:
        return nodes[ref][0]
    if kind == "way" and ref in ways:
        pts = [nodes[n][0] for n in ways[ref] if n in nodes]
        if pts:
            return pts[len(pts) // 2]
    return None


def average_speed_zones(path):
    """Start and end rows for the type=enforcement + enforcement=average_speed relations in an OSM XML file."""
    nodes, ways, rels = read_osm(path)
    rows = []
    for rid, tags, members in rels:
        if tags.get("type") != "enforcement" or tags.get("enforcement") != "average_speed":
            continue

        def role(r):
            return [p for p in (member_point(k, ref, nodes, ways) for k, ref, ro in members if ro == r) if p]

        start, end, devices = role("from"), role("to"), role("device")
        if start and end:
            a, b = start[0], end[0]
        elif not start and not end and len(devices) >= 2:
            a, b = devices[0], devices[-1]
        else:
            continue
        if metres(a, b) < 50:
            continue
        speed = speed_value(tags.get("maxspeed"))
        if not speed:
            for k, ref, ro in members:
                if ro == "device" and k == "node" and ref in nodes:
                    speed = speed_value(nodes[ref][1].get("maxspeed"))
                    if speed:
                        break
        label = (tags.get("name:en") or tags.get("name") or "")[:60]
        extra = zone_extra(rid, speed)
        rows.append(["avgspeed_start", round(a[0], 5), round(a[1], 5), label, extra])
        rows.append(["avgspeed_end", round(b[0], 5), round(b[1], 5), label, extra])
    return rows


class SignalMerge:
    """One traffic-signal row per junction: a node within SIGNAL_MERGE_M of a kept one is dropped."""

    def __init__(self):
        self.grid = {}

    def keep(self, pt):
        cx, cy = math.floor(pt[0] / SIGNAL_GRID_DEG), math.floor(pt[1] / SIGNAL_GRID_DEG)
        for dx in (-1, 0, 1):
            for dy in (-1, 0, 1):
                for q in self.grid.get((cx + dx, cy + dy), ()):
                    if metres(pt, q) < SIGNAL_MERGE_M:
                        return False
        self.grid.setdefault((cx, cy), []).append(pt)
        return True


def encode_polyline(points, precision=5):
    """Google's encoded polyline algorithm (lat, lon order) at 10^-precision; never contains ";" or "="."""
    factor = 10 ** precision
    out = []
    plat = plon = 0
    for lon, lat in points:
        ilat, ilon = int(round(lat * factor)), int(round(lon * factor))
        for v in (ilat - plat, ilon - plon):
            v = ~(v << 1) if v < 0 else v << 1
            while v >= 0x20:
                out.append(chr((0x20 | (v & 0x1F)) + 63))
                v >>= 5
            out.append(chr(v + 63))
        plat, plon = ilat, ilon
    return "".join(out)


def oneway_of(p):
    """1 the way is one-way forward, -1 backward, 0 two-way."""
    v = p.get("oneway")
    if v in ("yes", "true", "1"):
        return 1
    if v in ("-1", "reverse"):
        return -1
    if v == "no":
        return 0
    return 1 if p.get("highway") == "motorway" or p.get("junction") in ("roundabout", "circular") else 0


def lane_letters(p, direction, oneway):
    """The "lanes=" letters of one direction ("forward"/"backward") of a way, or None when it has no usable rule."""
    if oneway and direction != ("forward" if oneway == 1 else "backward"):
        return None

    def values(key):
        v = p.get(f"{key}:lanes:{direction}")
        if v is None and oneway:
            v = p.get(f"{key}:lanes")
        return None if v is None else [x.strip() for x in v.split("|")]

    for key in CAR_KEYS + tuple(k for k, _ in RESERVED_KEYS):
        for k in (f"{key}:lanes:{direction}:conditional", f"{key}:lanes:conditional" if oneway else None):
            if k and k in p:
                return None
    car = [values(k) for k in CAR_KEYS]
    reserved = [(values(k), letter) for k, letter in RESERVED_KEYS]
    lists = [v for v in car if v is not None] + [v for v, _ in reserved if v is not None]
    if not lists:
        return None
    n = len(lists[0])
    if n < 2 or any(len(v) != n for v in lists):
        return None
    out = []
    for i in range(n):
        says = next((v[i] for v in car if v is not None and v[i]), "")
        if says in CAR_CLOSED:
            out.append("x")
        elif says in CAR_OPEN:
            out.append("-")
        else:
            out.append(next((letter for v, letter in reserved if v is not None and v[i] in RESERVED), "-"))
    letters = "".join(out)
    # No lane closed: nothing to say; every lane closed: the road is, and that is the router's business.
    if "-" not in letters or set(letters) == {"-"}:
        return None
    return letters


def lane_rows(feat):
    """The "lane_closed" rows of one exported way (see the module doc)."""
    p = feat.get("properties") or {}
    geom = feat.get("geometry") or {}
    if not p.get("highway") or geom.get("type") != "LineString" or not any(k in p for k in LANE_KEYS):
        return []
    coords = [[round(c[0], 5), round(c[1], 5)] for c in geom["coordinates"]]
    if len(coords) < 2:
        return []
    oneway = oneway_of(p)
    rows = []
    for direction in ("forward", "backward"):
        letters = lane_letters(p, direction, oneway)
        if not letters:
            continue
        line = coords if direction == "forward" else coords[::-1]
        end = line[-1]
        rows.append(["lane_closed", end[0], end[1], "", f"lanes={letters};line={encode_polyline(line)}"])
    return rows


def cells(bbox):
    x0, y0, x1, y1 = bbox
    for cx in range(math.floor(x0 / GRID_DEG), math.floor(x1 / GRID_DEG) + 1):
        for cy in range(math.floor(y0 / GRID_DEG), math.floor(y1 / GRID_DEG) + 1):
            yield cx, cy


def read(src):
    with open(src, encoding="utf-8") as f:
        for line in f:
            line = line.strip().lstrip("\x1e")
            if line:
                yield json.loads(line)


def gateway_rows(path):
    """The rows border_gateways.py wrote ("gateway": where major roads cross the region's boundary)."""
    with open(path, encoding="utf-8") as f:
        return [r for r in json.load(f).get("items", []) if r and r[0] == "gateway"]


def main(src, dst, enforcement=None, gateways=None):
    # Pass 1: the service areas, in a grid, so pass 2 keeps only the amenities that are in one.
    areas, grid = {}, {}
    for feat in read(src):
        p = feat.get("properties") or {}
        if p.get("highway") not in ("services", "rest_area"):
            continue
        pt = centre(feat["geometry"])
        if not pt:
            continue
        key = (p["highway"], round(round(pt[0], 5), 4), round(round(pt[1], 5), 4))
        area = areas.get(key)
        if area is None:
            area = areas[key] = ServiceArea(pt, outer_rings(feat["geometry"]), p)
            for c in cells(area.bbox):
                grid.setdefault(c, []).append(area)
        else:
            # the same area twice (node and way): merge what they say
            area.letters |= own_amenities(p)

    items, seen, rows = [], set(), {}
    signals = SignalMerge()
    places = PlaceMerge()
    for feat in read(src):
        p = feat.get("properties") or {}
        geom = feat["geometry"]
        if grid:
            letters, fuel, ev = amenity_of(p)
            if letters:
                q = centre(geom)
                if q:
                    for area in grid.get((math.floor(q[0] / GRID_DEG), math.floor(q[1] / GRID_DEG)), ()):
                        if area.contains(q):
                            area.add(letters, fuel, ev)
        bump = bump_of(p, geom)
        if bump:
            # A row of its own; the node may also be something else (a raised crossing with signals).
            row = ["bump", round(geom["coordinates"][0], 5), round(geom["coordinates"][1], 5), "", bump]
            key = ("bump", row[1], row[2])
            if key not in seen:
                seen.add(key)
                items.append(row)
        lanes = lane_rows(feat)
        if lanes:
            items.extend(lanes)
            continue
        kind, extra = classify(p)
        if not kind:
            walk = walk_of(p, geom)
            gate = gate_of(p) if geom["type"] == "Point" else None
            place = landmark_of(p) if not walk and not gate else None
            if walk:
                wk, wpt, wextra = walk
                row = [wk, round(wpt[0], 5), round(wpt[1], 5), name_of(p) if wk != "level_crossing" else "", wextra]
                key = (wk, round(row[1], 4), round(row[2], 4))
                if key not in seen:
                    seen.add(key)
                    items.append(row)
            elif gate:
                row = ["gate", round(geom["coordinates"][0], 5), round(geom["coordinates"][1], 5), gate[0], gate[1]]
                key = ("gate", row[1], row[2], row[4])
                if key not in seen:
                    seen.add(key)
                    items.append(row)
            elif place:
                cat, name, prominent = place
                lp = centre(geom)
                if lp and places.keep(cat, name, lp):
                    items.append(["landmark", round(lp[0], 5), round(lp[1], 5), name, cat + (";b" if prominent else "")])
            continue
        pt = centre(geom)
        if not pt:
            continue
        lon, lat = round(pt[0], 5), round(pt[1], 5)
        key = (kind, round(lon, 4), round(lat, 4))
        if key in seen:
            continue
        seen.add(key)
        if kind == "signals":
            if signals.keep(pt):
                items.append(["signals", lon, lat, "", ""])
            continue
        label = p.get("name:en") or p.get("name") or p.get("ref") or ""
        row = [kind, lon, lat, label[:60], extra]
        if kind in ("services", "rest_area") and key in areas:
            rows[key] = row
        items.append(row)
    for key, row in rows.items():
        row[4] = areas[key].extra()
    if enforcement:
        items.extend(average_speed_zones(enforcement))
    if gateways:
        items.extend(gateway_rows(gateways))
    with open(dst, "w", encoding="utf-8") as f:
        json.dump({"v": 1, "attribution": "© OpenStreetMap contributors (ODbL)", "kinds": list(KINDS), "items": items},
                  f, ensure_ascii=False, separators=(",", ":"))
    described = sum(1 for r in rows.values() if r[4])
    print(f"{len(items)} features → {dst}: {dict(Counter(i[0] for i in items))}; "
          f"{described}/{len(rows)} service areas with amenities", file=sys.stderr)


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2], sys.argv[3] if len(sys.argv) > 3 else None, sys.argv[4] if len(sys.argv) > 4 else None)
