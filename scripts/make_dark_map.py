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
RAIL, BOUNDARY = "#222C36", "#3A4652"
TEXT, TEXT_2, TEXT_3, HALO = "#F1F5F9", "#CBD5DE", "#A0ADB9", "#111820"
WATER_TEXT = "#6C8EA8"
AERO_AREA, AERO_RUNWAY, BOUNDARY_STATE, STATE_TEXT = "#16242E", "#22323D", "#2A3B47", "#6F8593"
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
    RAIL="#D9D5CD", BOUNDARY="#BCB6AA",
    TEXT="#1E2832", TEXT_2="#2E3A46", TEXT_3="#5A6773", HALO="#FAF9F6", WATER_TEXT="#4D7592",
    AERO_AREA="#EBE9E3", AERO_RUNWAY="#DDD9D1", BOUNDARY_STATE="#C9C3B8", STATE_TEXT="#76828E",
    REF_TEXT="#FFFFFF", REF_HALO="#3A4F62",
    LIGHT={"anchor": "viewport", "color": "#FFFFFF", "intensity": 0.42, "position": [1.4, 215, 42]},
    THEME="day", NAV_NAME="Kohra day (navigation)", NAME_FULL="Kohra day",
)
NIGHT = {k: v for k, v in dict(globals()).items() if k in DAY}


def use(palette: dict) -> None:
    """Switch the module's palette (the road, label and style builders read these names when they run)."""
    globals().update(palette)

SRC = "openmaptiles"
REGULAR, BOLD, ITALIC = ["Noto Sans Regular"], ["Noto Sans Bold"], ["Noto Sans Italic"]
NAME = ["coalesce", ["get", "name_en"], ["get", "name:latin"], ["get", "name"]]
LINES = ["match", ["geometry-type"], ["LineString", "MultiLineString"], True, False]
POLYGONS = ["match", ["geometry-type"], ["Polygon", "MultiPolygon"], True, False]
NOT_TUNNEL = ["!=", ["get", "brunnel"], "tunnel"]
TUNNEL = ["==", ["get", "brunnel"], "tunnel"]
ROUND = {"line-cap": "round", "line-join": "round"}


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
        place("place_state", cls("state"), STATE_TEXT, 10, 4, maxzoom=8, upper=True),
        place("place_country", cls("country"), TEXT_3, zoom(2, 10, 6, 13), 2, maxzoom=7, upper=True),
    ]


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
              ["<=", ["get", "admin_level"], 4], ["!=", ["get", "maritime"], 1]], minzoom=4, dash=[3, 2]),
        line("boundary_country", "boundary", BOUNDARY, zoom(2, 0.8, 10, 1.6),
             ["all", ["==", ["get", "admin_level"], 2], ["!=", ["get", "maritime"], 1]], dash=[4, 2]),
        *labels(nav),
    ]
    return {
        "version": 8,
        "name": NAV_NAME if nav else NAME_FULL,
        "metadata": {"generator": "scripts/make_dark_map.py"},
        "sources": {SRC: positron["sources"][SRC]},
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
