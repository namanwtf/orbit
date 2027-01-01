#!/usr/bin/env python3
"""Worldview selection for the routing admin database.

The map draws country borders for one of three worldviews (Settings > Map >
Borders; apps/web/src/map/style.ts `BorderView`, Android map/Borders.kt):

  - local    OpenStreetMap's boundaries as on the ground (de facto control
             lines), disputed stretches dashed.
  - india    India's external boundaries as officially depicted by the Survey
             of India (all of Jammu & Kashmir, Ladakh and Arunachal Pradesh),
             drawn from the world base (Natural Earth FCLASS_IN, layer
             boundary_view, view=IN).
  - neutral  Only the boundaries every point of view agrees on; a disputed
             stretch is left undrawn, drawn from the world base.

Valhalla's admin database gives every road its country's driving side,
intersection-naming habit, default access rules and country code, matched by
the country polygon the road lies in. That country attribution should agree
with the worldview the map draws, instead of the map and the routing engine
disagreeing at a disputed border. Today the admin build sources its polygons
either from a single-country stand-in (one country for the whole region pack)
or from real OpenStreetMap admin_level 2/4 relations, which are the
on-the-ground lines — i.e. the `local` worldview only.

This module is the one place that resolves, for a selected worldview and how
the admin extract is sourced, which boundary set the admin build should use
and whether the current pipeline can produce it. It is pure (standard library
only) and unit-tested (test_worldview.py); prepare-admins.sh drives it through
the `normalize` and `plan` commands.

The worldview vocabulary is identical to the map's (style.ts BORDER_VIEWS) and
the world base (world_base.py VIEWS keys). See docs/data-sources.md, "India's
borders".

    python3 -I worldview.py normalize [VALUE]
    python3 -I worldview.py plan --worldview WV --standin {0,1} [--get FIELD]
"""
import argparse
import sys

LOCAL = "local"
INDIA = "india"
NEUTRAL = "neutral"
# Order matches style.ts BORDER_VIEWS.
WORLDVIEWS = (LOCAL, INDIA, NEUTRAL)

# The admin build's default worldview. `local` keeps the admin database exactly
# as the pipeline built it before worldviews existed (real OpenStreetMap
# polygons, or the single-country stand-in), so a build that sets no WORLDVIEW
# is unchanged. This is a build-time default and is deliberately separate from
# the app's runtime default, which depends on where the phone is (India view in
# India, local elsewhere; Android map/Borders.kt).
DEFAULT_WORLDVIEW = LOCAL

# The world base's boundary_view code for a worldview (world_base.py VIEWS), or
# None where the undisputed lines alone are used. Only the India view adds a
# point-of-view layer today; extend VIEWS and this map together.
VIEW_CODE = {LOCAL: None, INDIA: "IN", NEUTRAL: None}

# Where the admin boundary set comes from, per plan:
#   standin     a single-country stand-in rectangle (country_boundary.py): the
#               whole region pack is one country, so admin attribution is the
#               same for every worldview within the pack.
#   osm         real OpenStreetMap admin_level 2/4 relations: the on-the-ground
#               (local) boundaries.
#   world-base  country polygons derived from the world base (Natural Earth,
#               the same source the map's india/neutral views use). Not built
#               yet (docs/data-sources.md, "Still to do").
SOURCE_STANDIN = "standin"
SOURCE_OSM = "osm"
SOURCE_WORLD_BASE = "world-base"


def normalize(value):
    """Canonical worldview for a config value. None or "" -> the default;
    leading/trailing space and letter case are ignored. Raises ValueError on
    any other value."""
    if value is None:
        return DEFAULT_WORLDVIEW
    v = value.strip().lower()
    if v == "":
        return DEFAULT_WORLDVIEW
    if v not in WORLDVIEWS:
        raise ValueError(f"unknown worldview {value!r}; expected one of {', '.join(WORLDVIEWS)}")
    return v


def admin_plan(worldview, has_country_standin):
    """How prepare-admins.sh should source the admin boundary set.

    `has_country_standin` is true when the region profile names a country
    (ADMIN_COUNTRY), so a single-country stand-in polygon is used.

    Returns a dict with:
      worldview        canonical worldview
      view_code        world-base boundary_view code, or None
      boundary_source  SOURCE_STANDIN | SOURCE_OSM | SOURCE_WORLD_BASE
      supported        True when the current pipeline can build an admin
                       database that matches the map for this worldview
      reason           a short explanation, for a log line or an error message
    """
    wv = normalize(worldview)
    if has_country_standin:
        # One country covers the whole pack, so which worldview is selected
        # does not change the attribution inside it: the stand-in already draws
        # the pack's area as that one country, which is what every worldview
        # that assigns the pack to that country (its own view, and any view for
        # a region with no disputed border) shows.
        return {
            "worldview": wv,
            "view_code": VIEW_CODE[wv],
            "boundary_source": SOURCE_STANDIN,
            "supported": True,
            "reason": ("a single-country stand-in assigns the whole region to one "
                       "country, so admin attribution is worldview-independent within the pack"),
        }
    if wv == LOCAL:
        return {
            "worldview": wv,
            "view_code": None,
            "boundary_source": SOURCE_OSM,
            "supported": True,
            "reason": "OpenStreetMap admin polygons are the on-the-ground (local) boundaries",
        }
    return {
        "worldview": wv,
        "view_code": VIEW_CODE[wv],
        "boundary_source": SOURCE_WORLD_BASE,
        "supported": False,
        "reason": (f"the {wv} worldview needs country polygons derived from the world "
                   "base (Natural Earth), which the admin build does not produce yet; "
                   'see docs/data-sources.md, "Still to do"'),
    }


def _field_value(plan, field):
    if field not in plan:
        raise KeyError(field)
    v = plan[field]
    if isinstance(v, bool):
        return "1" if v else "0"
    if v is None:
        return ""
    return str(v)


def _shell_quote(value):
    return "'" + value.replace("'", "'\\''") + "'"


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="command", required=True)

    p_norm = sub.add_parser("normalize", help="print the canonical worldview for a value (default when empty)")
    p_norm.add_argument("value", nargs="?", default=None)

    p_plan = sub.add_parser("plan", help="how to source the admin boundary set for a worldview")
    p_plan.add_argument("--worldview", default=None)
    p_plan.add_argument("--standin", choices=("0", "1"), required=True,
                        help="1 when a single-country stand-in is used (ADMIN_COUNTRY set)")
    p_plan.add_argument("--get", help="print one field's value instead of all (supported -> 1/0)")
    a = ap.parse_args(argv)

    if a.command == "normalize":
        try:
            print(normalize(a.value))
        except ValueError as e:
            print(e, file=sys.stderr)
            return 2
        return 0

    try:
        plan = admin_plan(a.worldview, a.standin == "1")
    except ValueError as e:
        print(e, file=sys.stderr)
        return 2
    if a.get:
        try:
            print(_field_value(plan, a.get))
        except KeyError:
            print(f"unknown field {a.get!r}; one of {', '.join(plan)}", file=sys.stderr)
            return 2
        return 0
    for key in ("worldview", "view_code", "boundary_source", "supported", "reason"):
        print(f"{key}={_shell_quote(_field_value(plan, key))}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
