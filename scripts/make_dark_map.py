#!/usr/bin/env python3
"""Build the app's map styles from OpenFreeMap: kohra-dark.json and kohra-nav.json (Kohra night, the default), kohra-day.json and kohra-day-nav.json (the premium light theme, Phase 2.8) and kohra-light.json (Positron).

    python scripts/make_dark_map.py              # download Positron, write the light style and the Kohra night style
    python scripts/make_dark_map.py --from FILE  # use a saved copy of Positron instead

kohra-light.json is OpenFreeMap's Positron as published (kept as a fallback).

kohra-dark.json is "Kohra night", the app's default map (MapStyle.BASE_ASSET). It is written from scratch here
for a driver in fog at night:
  - expressways are the brightest lines on the map, then trunk/primary, then everything else, dimmer;
  - no points of interest (shops, restaurants, etc.), so nothing competes with the road and the warning;
  - roads are dark asphalt surfaces inside lighter edges, widening with zoom like real carriageways;
  - buildings are flat and dark, and rise as lit charcoal-to-slate 3D blocks from zoom 15 using the tiles' own
    footprints and render_height (nothing is invented);
  - red and amber are not used by the base map at all: they belong to the app's hazard overlays.

Only source layers and fields that OpenFreeMap's own styles use are referenced (OpenMapTiles schema:
transportation, transportation_name, building, water, waterway, landcover, landuse, park, boundary, place,
water_name, aeroway). The tile source and the glyphs are taken from the downloaded Positron, so they stay in step
with OpenFreeMap. Free, no key. Credit: OpenFreeMap, OpenMapTiles, OpenStreetMap contributors.
"""
import argparse
import json
import urllib.request
from pathlib import Path

SOURCE = "https://tiles.openfreemap.org/styles/positron"
OUT_DIR = Path(__file__).resolve().parents[1] / "data" / "map"

# The palette (see android/.../ui/Theme.kt): neutral blue-grey, not teal. Red and amber are deliberately absent.
BG_LOW, LAND = "#111820", "#18212A"
WATER, VEGETATION = "#132638", "#1A2420"
BUILDING, BUILDING_EDGE = "#202A35", "#2C3844"
# 3D blocks: from just above the land at street level (low, ordinary buildings recede) up to #394552 for tall ones, so
# the roads stay the brightest surfaces. Lit from the upper left (the style's "light").
BUILDING_LOW, BUILDING_MID, BUILDING_HIGH = "#2A3642", "#303C49", "#35414E"
CASING = "#0B111A"
# Roads are drawn as surfaces: an asphalt fill inside a lighter edge. Expressways and primary roads use the asphalt
# #303944 and edge #62717D; lesser roads step down so they recede. The edge carries the class and is all that shows
# when zoomed out; zoomed in, the asphalt widens like a real carriageway.
SERVICE, MINOR, SECONDARY = "#222C36", "#27323D", "#2E3A46"
PRIMARY, MOTORWAY_LINK, MOTORWAY = "#35414D", "#3B4753", "#424D59"
EDGE_SERVICE, EDGE_MINOR, EDGE_SECONDARY = "#36424E", "#3C4853", "#4D5A66"
EDGE_PRIMARY, EDGE_LINK, EDGE_MOTORWAY = "#56636F", "#5E6B77", "#626E7B"
RAIL, BOUNDARY = "#222C36", "#5E6F7E"
TEXT, TEXT_2, TEXT_3, HALO = "#F1F5F9", "#CBD5DE", "#A0ADB9", "#111820"
WATER_TEXT = "#6C8EA8"
AERO_AREA, AERO_RUNWAY, BOUNDARY_STATE, STATE_TEXT = "#16242E", "#22323D", "#475765", "#6F8593"
# the Indian-viewpoint overlay: outline (strongest boundary), its casing, and the separately styled lines of control
INDIA_LINE, INDIA_CASE, CONTROL_LINE, CONTROL_TEXT = "#5E6F7E", "#9AA0A6", "#B4C3D6", "#B4C3D6"   # the outline is the country-boundary colour, solid where the others are dashed
INDIA_CASE_OPACITY = 0.12   # a faint glow on the dark map; a white edge on the light one
REF_TEXT, REF_HALO = TEXT, "#2A3D4A"          # highway badges: light text on a slate badge
LIGHT = {"anchor": "viewport", "color": "#E4ECF3", "intensity": 0.55, "position": [1.4, 215, 42]}
THEME = "night"
NAV_NAME, NAME_FULL = "Kohra night (navigation)", "Kohra night"

# The premium light palette (Phase 2.8): warm off-white land, neutral grey buildings, white asphalt inside subtle
# warm-grey edges (the edge, its width and the road's size carry the hierarchy; expressways have the darkest edge),
# slate text. Blue is left to the navigation route and the vehicle; red and amber stay absent here too.
DAY = dict(
    BG_LOW="#E9E6DF", LAND="#F4F2ED", WATER="#C6DAE7", VEGETATION="#E0E8D8",
    BUILDING="#E0DFDB", BUILDING_EDGE="#CFCDC8",
    BUILDING_LOW="#D3D2CE", BUILDING_MID="#C8C7C2", BUILDING_HIGH="#BBBAB5",
    CASING="#FFFFFF",
    SERVICE="#FCFBF9", MINOR="#FFFFFF", SECONDARY="#FFFFFF", PRIMARY="#FFFFFF", MOTORWAY_LINK="#FFFFFF", MOTORWAY="#FFFFFF",
    EDGE_SERVICE="#E6E2DA", EDGE_MINOR="#DDD8CE", EDGE_SECONDARY="#D0CABE",
    EDGE_PRIMARY="#BFB8AB", EDGE_LINK="#B6AFA2", EDGE_MOTORWAY="#A69F92",
    RAIL="#D9D5CD", BOUNDARY="#7C766B",
    TEXT="#1E2832", TEXT_2="#2E3A46", TEXT_3="#5A6773", HALO="#FAF9F6", WATER_TEXT="#4D7592",
    AERO_AREA="#EBE9E3", AERO_RUNWAY="#DDD9D1", BOUNDARY_STATE="#A39D91", STATE_TEXT="#76828E",
    INDIA_LINE="#7C766B", INDIA_CASE="#FFFFFF", INDIA_CASE_OPACITY=0.7, CONTROL_LINE="#3F4A57", CONTROL_TEXT="#3F4A57",
    REF_TEXT="#FFFFFF", REF_HALO="#3A4F62",
    LIGHT={"anchor": "viewport", "color": "#FFFFFF", "intensity": 0.42, "position": [1.4, 215, 42]},
    THEME="day", NAV_NAME="Kohra day (navigation)", NAME_FULL="Kohra day",
)
NIGHT = {k: v for k, v in dict(globals()).items() if k in DAY}


def use(palette: dict) -> None:
    """Switch the module's palette (the road, label and style builders read these names when they run)."""
    globals().update(palette)

SRC = "openmaptiles"
SRC_INDIA = "kohra-india"
GEOGRAPHIC_REGIONS = ["Gilgit-Baltistan", "Azad Kashmir", "Azad Jammu and Kashmir"]
INDIA_ASSET = "asset://map/india-boundary.geojson"
# Where OpenStreetMap's conflicting boundary lines are suppressed (lon_min, lat_min, lon_max, lat_max); keep in step with
# scripts/make_india_boundary.py. Only features entirely inside these boxes are hidden, so every other border in the world,
# including unrelated disputed ones, is drawn as before.
INDIA_NORTH = (72.0, 30.0, 81.6, 37.3)       # Jammu & Kashmir, Ladakh, Gilgit-Baltistan, Aksai Chin, Siachen, the Himalayan border to Uttarakhand
INDIA_ARUNACHAL = (91.4, 26.5, 97.6, 29.7)   # Arunachal Pradesh's northern boundary (Bhutan lies west of this box and is untouched)
FADE_FROM = 9                                # full strength to here, then fading out
OUTLINE_MAXZOOM = 10                         # the generalised lines fade out by here: they give no border-crossing precision
REGULAR, BOLD, ITALIC = ["Noto Sans Regular"], ["Noto Sans Bold"], ["Noto Sans Italic"]
NAME = ["coalesce", ["get", "name_en"], ["get", "name:latin"], ["get", "name"]]
LINES = ["match", ["geometry-type"], ["LineString", "MultiLineString"], True, False]
POLYGONS = ["match", ["geometry-type"], ["Polygon", "MultiPolygon"], True, False]
NOT_TUNNEL = ["!=", ["get", "brunnel"], "tunnel"]
TUNNEL = ["==", ["get", "brunnel"], "tunnel"]
ROUND = {"line-cap": "round", "line-join": "round"}


def box_within(b):
    """A [within] test for the box (lon_min, lat_min, lon_max, lat_max)."""
    w, s_, e, n = b
    return ["within", {"type": "Polygon", "coordinates": [[[w, s_], [e, s_], [e, n], [w, n], [w, s_]]]}]


def pair(a, b):
    return ["any", ["all", ["==", ["get", "adm0_l"], a], ["==", ["get", "adm0_r"], b]],
            ["all", ["==", ["get", "adm0_l"], b], ["==", ["get", "adm0_r"], a]]]


DISPUTED = ["==", ["get", "disputed"], 1]
# country lines hidden: in the north box every disputed line and Pakistan-China; in the Arunachal box disputed country lines
HIDE_COUNTRY_LINE = ["any", ["all", box_within(INDIA_NORTH), ["any", DISPUTED, pair("PAK", "CHN")]],
                     ["all", box_within(INDIA_ARUNACHAL), DISPUTED]]
# state lines hidden: Pakistan's and China's disputed provincial lines in the north box (Arunachal's own state line is kept)
HIDE_STATE_LINE = ["all", box_within(INDIA_NORTH), DISPUTED]


def zoom(*stops, base=1.2):
    """An exponential zoom curve: zoom(5, 0.5, 10, 2) -> width 0.5 at z5 rising to 2 at z10."""
    return ["interpolate", ["exponential", base], ["zoom"], *stops]


def cls(*names):
    return ["match", ["get", "class"], list(names), True, False]


def fill(id_, layer, colour, flt=None, minzoom=None, opacity=1.0):
    l = {"id": id_, "type": "fill", "source": SRC, "source-layer": layer,
         "paint": {"fill-color": colour, "fill-opacity": opacity, "fill-antialias": True}}
    if flt is not None:
        l["filter"] = flt
    if minzoom is not None:
        l["minzoom"] = minzoom
    return l


def line(id_, layer, colour, width, flt, minzoom=None, opacity=1.0, dash=None):
    l = {"id": id_, "type": "line", "source": SRC, "source-layer": layer, "filter": flt, "layout": dict(ROUND),
         "paint": {"line-color": colour, "line-width": width, "line-opacity": opacity}}
    if minzoom is not None:
        l["minzoom"] = minzoom
    if dash:
        l["layout"] = {"line-join": "round"}
        l["paint"]["line-dasharray"] = dash
    return l


def surface(*stops):
    """Width growing ~2x per zoom when zoomed in, so a road keeps its ground width like a physical surface."""
    return ["interpolate", ["exponential", 1.6], ["zoom"], *stops]


# road classes from least to most important:
# (layer id, filter, asphalt colour, asphalt width, (edge colour, edge width) or None, minzoom)
def road_classes():
  return [
    ("service", cls("service", "track"), SERVICE, surface(14, 0.6, 16, 2.5, 18, 8), (EDGE_SERVICE, surface(14, 1.2, 16, 3.5, 18, 10)), 14),
    ("minor", cls("minor"), MINOR, surface(12.5, 0.5, 14, 1.6, 16, 5, 18, 16), (EDGE_MINOR, surface(12.5, 1.1, 14, 2.6, 16, 6.5, 18, 18.5)), 12.5),
    ("secondary", cls("secondary", "tertiary"), SECONDARY, surface(9, 0.3, 12, 1.2, 15, 5, 18, 22),
     (EDGE_SECONDARY, surface(9, 1.0, 12, 2.4, 15, 7, 18, 25)), 9),
    ("motorway_link", ["all", cls("motorway", "trunk"), ["==", ["get", "ramp"], 1]], MOTORWAY_LINK,
     surface(12, 0.6, 14, 2, 16, 5, 18, 14), (EDGE_LINK, surface(12, 1.6, 14, 3.4, 16, 7, 18, 17)), 12),
    ("primary", ["all", cls("primary", "trunk"), ["!=", ["get", "ramp"], 1]], PRIMARY,
     surface(6, 0.3, 10, 1.0, 13, 3, 15, 7, 18, 28), (EDGE_PRIMARY, surface(6, 1.0, 10, 2.2, 13, 4.6, 15, 9.5, 18, 32)), 6),
    # each carriageway of an expressway is its own line in OpenStreetMap, so the two directions show as two
    # separate surfaces when zoomed in; no lanes are drawn (the tiles carry no lane data)
    ("motorway", ["all", cls("motorway"), ["!=", ["get", "ramp"], 1]], MOTORWAY,
     surface(5, 0.4, 8, 1.0, 11, 2.4, 14, 5.5, 16, 12, 18, 34), (EDGE_MOTORWAY, surface(5, 1.4, 8, 2.4, 11, 4.0, 14, 8, 16, 15, 18, 38)), 5),
  ]


def roads():
    layers = []
    # tunnels: dim, under everything
    for id_, flt, colour, width, _, mz in road_classes():
        layers.append(line(f"tunnel_{id_}", "transportation", colour, width, ["all", LINES, TUNNEL, flt],
                           minzoom=max(mz, 12), opacity=0.35))
    layers.append(line("rail", "transportation", RAIL, zoom(11, 0.6, 18, 3), ["all", LINES, NOT_TUNNEL, cls("rail")],
                       minzoom=11))
    # edges first, then the asphalt from least to most important, so expressways are drawn on top
    for id_, flt, _, _, edge, mz in road_classes():
        if edge is not None:
            layers.append(line(f"road_{id_}_casing", "transportation", edge[0], edge[1], ["all", LINES, NOT_TUNNEL, flt],
                               minzoom=mz))
    for id_, flt, colour, width, _, mz in road_classes():
        layers.append(line(f"road_{id_}", "transportation", colour, width, ["all", LINES, NOT_TUNNEL, flt], minzoom=mz))
    return layers


def labels(nav: bool = False):
    halo = {"text-halo-color": HALO, "text-halo-width": 1.6, "text-halo-blur": 0.4}

    def place(id_, flt, colour, size, minzoom, maxzoom=None, font=REGULAR, upper=False):
        l = {"id": id_, "type": "symbol", "source": SRC, "source-layer": "place", "minzoom": minzoom, "filter": flt,
             "layout": {"text-field": NAME, "text-font": font, "text-size": size, "text-max-width": 8,
                        "text-padding": 6},
             "paint": dict(halo, **{"text-color": colour})}
        if maxzoom is not None:
            l["maxzoom"] = maxzoom
        if upper:
            l["layout"].update({"text-transform": "uppercase", "text-letter-spacing": 0.15})
        return l

    # navigation keeps only highway badges and the larger places: the route and the turn card carry the road names
    road_names = [] if nav else [
        {"id": "road_name", "type": "symbol", "source": SRC, "source-layer": "transportation_name", "minzoom": 13,
         "filter": ["all", LINES, cls("motorway", "trunk", "primary", "secondary")],
         "layout": {"symbol-placement": "line", "symbol-spacing": 700, "text-field": NAME, "text-font": REGULAR,
                    "text-size": zoom(13, 11, 16, 13), "text-rotation-alignment": "map",
                    "text-pitch-alignment": "viewport", "text-max-angle": 30, "text-padding": 10},
         "paint": dict(halo, **{"text-color": TEXT_3})},
    ]
    villages = [] if nav else [
        place("place_village", ["match", ["get", "class"], ["village", "suburb", "hamlet"], True, False],
              TEXT_3, zoom(11, 10, 15, 12), 11),
    ]
    return [
        {"id": "water_name", "type": "symbol", "source": SRC, "source-layer": "water_name", "minzoom": 9,
         "filter": LINES,
         "layout": {"symbol-placement": "line", "symbol-spacing": 400, "text-field": NAME, "text-font": ITALIC,
                    "text-size": 12, "text-letter-spacing": 0.1},
         "paint": dict(halo, **{"text-color": WATER_TEXT})},
        *road_names,
        # highway numbers (NH 48, NE 4 ...) as small light badges; no sprite needed
        {"id": "road_ref", "type": "symbol", "source": SRC, "source-layer": "transportation_name", "minzoom": 7,
         "filter": ["all", LINES, ["has", "ref"], ["<=", ["get", "ref_length"], 6], cls("motorway", "trunk", "primary")],
         "layout": {"symbol-placement": "line", "symbol-spacing": 2600 if nav else 1800, "text-field": ["to-string", ["get", "ref"]],
                    "text-font": BOLD, "text-size": zoom(7, 9, 14, 11), "text-rotation-alignment": "viewport",
                    "text-pitch-alignment": "viewport", "text-padding": 8},
         "paint": {"text-color": REF_TEXT, "text-halo-color": REF_HALO, "text-halo-width": 3}},
        *villages,
        place("place_town", cls("town"), TEXT_2, zoom(8, 11, 13, 14), 8),
        place("place_city", cls("city"), TEXT, zoom(4, 11, 8, 14, 12, 18), 4, font=BOLD),
        place("place_state", ["all", cls("state"), ["!", ["in", ["get", "name_en"], ["literal", GEOGRAPHIC_REGIONS]]]], STATE_TEXT, 10, 4, maxzoom=8, upper=True),
        # Gilgit-Baltistan and Azad Kashmir keep their names as plain geographic labels (no capitals), not as a state or province
        {"id": "place_region_geographic", "type": "symbol", "source": SRC, "source-layer": "place", "minzoom": 5, "maxzoom": 9,
         "filter": ["all", cls("state"), ["in", ["get", "name_en"], ["literal", GEOGRAPHIC_REGIONS]]],
         "layout": {"text-field": NAME, "text-font": ITALIC, "text-size": 10, "text-max-width": 8, "text-padding": 6},
         "paint": {"text-color": STATE_TEXT, "text-halo-color": HALO, "text-halo-width": 1.6, "text-halo-blur": 0.4}},
        place("place_country", cls("country"), TEXT_3, zoom(2, 10, 6, 13), 2, maxzoom=7, upper=True),
        *india_labels(),
    ]


BAND_OPACITY = 0.3
BAND_WIDTH = ["interpolate", ["linear"], ["zoom"], FADE_FROM, 6, 13, 60]
BAND_BLUR = ["interpolate", ["linear"], ["zoom"], FADE_FROM, 3, 13, 24]


def india_layers():
    """The Indian-viewpoint overlay (data/map/india-boundary.geojson): the outline where OpenStreetMap's own lines are suppressed,
    the lines of control (dotted, labelled as such) and a note for Kalapani. Lines fade out by OUTLINE_MAXZOOM: they are generalised."""
    fade = ["interpolate", ["linear"], ["zoom"], FADE_FROM, 1, OUTLINE_MAXZOOM, 0]

    def kind(*k):
        return ["match", ["get", "kind"], list(k), True, False]
    return [
        {"id": "india_outline_casing", "type": "line", "source": SRC_INDIA, "maxzoom": OUTLINE_MAXZOOM, "filter": kind("outline"),
         "layout": dict(ROUND), "paint": {"line-color": INDIA_CASE, "line-opacity": ["interpolate", ["linear"], ["zoom"], FADE_FROM, INDIA_CASE_OPACITY, OUTLINE_MAXZOOM, 0],
                                          "line-width": zoom(2, 3.2, 10, 5.2)}},
        {"id": "india_outline", "type": "line", "source": SRC_INDIA, "maxzoom": OUTLINE_MAXZOOM, "filter": kind("outline"),
         "layout": dict(ROUND), "paint": {"line-color": INDIA_LINE, "line-opacity": fade, "line-width": zoom(2, 1.3, 10, 2.3)}},
        {"id": "india_control_loc", "type": "line", "source": SRC_INDIA, "maxzoom": OUTLINE_MAXZOOM, "filter": kind("loc"),
         "layout": {"line-join": "round"}, "paint": {"line-color": CONTROL_LINE, "line-opacity": fade, "line-width": zoom(4, 0.9, 10, 1.7),
                                                      "line-dasharray": [1.2, 1.6]}},
        {"id": "india_control_lac", "type": "line", "source": SRC_INDIA, "maxzoom": OUTLINE_MAXZOOM, "filter": kind("lac", "agpl"),
         "layout": {"line-join": "round"}, "paint": {"line-color": CONTROL_LINE, "line-opacity": fade, "line-width": zoom(4, 0.9, 10, 1.7),
                                                      "line-dasharray": [3, 1.6]}},
        # Past OUTLINE_MAXZOOM the crisp lines (generalised, about 400 m) would claim a precision they do not have, but a boundary that
        # simply vanished would leave the region looking undivided, and OpenStreetMap's conflicting lines stay suppressed. So the crisp
        # line cross-fades into a wide, soft band: a generalised cartographic representation (NOT a verified uncertainty range; its width is a design choice). It carries on at every higher zoom.
        {"id": "india_outline_band", "type": "line", "source": SRC_INDIA, "minzoom": FADE_FROM, "filter": kind("outline"),
         "layout": dict(ROUND), "paint": {"line-color": INDIA_LINE, "line-opacity": ["interpolate", ["linear"], ["zoom"], FADE_FROM, 0, OUTLINE_MAXZOOM, BAND_OPACITY],
                                          "line-width": BAND_WIDTH, "line-blur": BAND_BLUR}},
        {"id": "india_control_line_band", "type": "line", "source": SRC_INDIA, "minzoom": FADE_FROM, "filter": kind("loc", "lac", "agpl"),
         "layout": dict(ROUND), "paint": {"line-color": CONTROL_LINE, "line-opacity": ["interpolate", ["linear"], ["zoom"], FADE_FROM, 0, OUTLINE_MAXZOOM, BAND_OPACITY],
                                          "line-width": BAND_WIDTH, "line-blur": BAND_BLUR}},
    ]


def india_labels():
    halo = {"text-halo-color": HALO, "text-halo-width": 1.6, "text-halo-blur": 0.4}
    return [
        {"id": "india_control_label", "type": "symbol", "source": SRC_INDIA, "minzoom": 5.5, "maxzoom": 14,
         "filter": kind_is("label"),
         "layout": {"text-field": ["get", "label"], "text-font": ITALIC, "text-size": 10.5, "text-letter-spacing": 0.04, "text-max-width": 12,
                    "text-anchor": "bottom", "text-offset": [0, -0.4], "text-padding": 4},
         "paint": dict(halo, **{"text-color": CONTROL_TEXT})},
        {"id": "india_note", "type": "symbol", "source": SRC_INDIA, "minzoom": 7, "maxzoom": 14, "filter": kind_is("note"),
         "layout": {"text-field": ["get", "label"], "text-font": ITALIC, "text-size": 10.5, "text-max-width": 11, "text-anchor": "top",
                    "text-offset": [0, 0.6], "text-padding": 4},
         "paint": dict(halo, **{"text-color": CONTROL_TEXT})},
    ]


def kind_is(k):
    return ["==", ["get", "kind"], k]


def night(positron: dict, nav: bool = False) -> dict:
    layers = [
        {"id": "background", "type": "background",
         "paint": {"background-color": ["interpolate", ["linear"], ["zoom"], 5, BG_LOW, 10, LAND]}},
        fill("vegetation", "landcover", VEGETATION, cls("wood", "grass", "wetland"), opacity=0.55),
        fill("park", "park", VEGETATION, POLYGONS, opacity=0.45),
        fill("water", "water", WATER, NOT_TUNNEL),
        line("waterway", "waterway", WATER, zoom(8, 0.5, 14, 2, 18, 6), ["all", LINES, NOT_TUNNEL], minzoom=8),
        fill("aeroway_area", "aeroway", AERO_AREA, POLYGONS, minzoom=11),
        line("aeroway_runway", "aeroway", AERO_RUNWAY, zoom(11, 2, 18, 30), ["all", LINES, cls("runway")], minzoom=11),
        {"id": "building", "type": "fill", "source": SRC, "source-layer": "building", "minzoom": 13, "maxzoom": 15,
         "paint": {"fill-color": BUILDING, "fill-outline-color": BUILDING_EDGE,
                   "fill-opacity": ["interpolate", ["linear"], ["zoom"], 13, 0.3, 14.5, 0.8]}},
        *roads(),
        # 3D blocks from the tiles' own footprints and heights (render_height; buildings without a height in
        # OpenStreetMap get the OpenMapTiles default, nothing is added here); charcoal to slate with height,
        # shaded by the style light and a vertical gradient. Drawn after the roads, so the route ribbon and the
        # app's overlays (added later) stay on top.
        {"id": "building_3d", "type": "fill-extrusion", "source": SRC, "source-layer": "building", "minzoom": 15,
         "filter": ["!", ["has", "hide_3d"]],
         "paint": {"fill-extrusion-color": ["interpolate", ["linear"], ["get", "render_height"], 0, BUILDING_LOW, 12, BUILDING_MID, 45, BUILDING_HIGH],
                   "fill-extrusion-base": ["get", "render_min_height"],
                   "fill-extrusion-height": ["get", "render_height"],
                   "fill-extrusion-vertical-gradient": True,
                   "fill-extrusion-opacity": ["interpolate", ["linear"], ["zoom"], 15, 0.0, 15.4, 0.9]}},
        line("boundary_state", "boundary", BOUNDARY_STATE, zoom(4, 0.6, 10, 1.2),
             ["all", ["==", ["typeof", ["get", "admin_level"]], "number"], [">=", ["get", "admin_level"], 3],
              ["<=", ["get", "admin_level"], 4], ["!=", ["get", "maritime"], 1], ["!", HIDE_STATE_LINE]], minzoom=4, dash=[3, 2]),
        line("boundary_country", "boundary", BOUNDARY, zoom(2, 0.8, 10, 1.6),
             ["all", ["==", ["get", "admin_level"], 2], ["!=", ["get", "maritime"], 1], ["!", HIDE_COUNTRY_LINE]], dash=[4, 2]),
        *india_layers(),
        *labels(nav),
    ]
    return {
        "version": 8,
        "name": NAV_NAME if nav else NAME_FULL,
        "metadata": {"generator": "scripts/make_dark_map.py"},
        "sources": {SRC: positron["sources"][SRC], SRC_INDIA: {"type": "geojson", "data": INDIA_ASSET}},
        "glyphs": positron["glyphs"],
        # a cool light from the upper left, fixed to the screen so building sides read the same at any heading
        "light": LIGHT,
        "layers": layers,
    }


def write(name: str, style: dict) -> None:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    out = OUT_DIR / name
    out.write_text(json.dumps(style, indent=1, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"wrote {out}")


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--from", dest="src", help="a saved copy of the Positron style, instead of downloading")
    ap.add_argument("--dark-only", action="store_true", help="do not rewrite kohra-light.json (Positron as published)")
    ap.add_argument("--night-only", action="store_true", help="write only the night styles, not the day ones")
    args = ap.parse_args()
    if args.src:
        text = Path(args.src).read_text(encoding="utf-8")
    else:
        with urllib.request.urlopen(SOURCE, timeout=30) as r:
            text = r.read().decode("utf-8")
    positron = json.loads(text)
    if not args.dark_only:
        light = json.loads(text)
        light["name"] = "Kohra light"
        light.pop("id", None)
        write("kohra-light.json", light)
    use(NIGHT)
    write("kohra-dark.json", night(positron))
    write("kohra-nav.json", night(positron, nav=True))
    if not args.night_only:
        use(DAY)
        write("kohra-day.json", night(positron))
        write("kohra-day-nav.json", night(positron, nav=True))


if __name__ == "__main__":
    main()
