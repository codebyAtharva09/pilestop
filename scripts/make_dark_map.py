#!/usr/bin/env python3
"""Build the app's map styles (data/map/kohra-dark.json and kohra-light.json) from OpenFreeMap.

    python scripts/make_dark_map.py              # download Positron, write the light style and the Kohra night style
    python scripts/make_dark_map.py --from FILE  # use a saved copy of Positron instead

kohra-light.json is OpenFreeMap's Positron as published (kept as a fallback).

kohra-dark.json is "Kohra night", the app's default map (MapStyle.BASE_ASSET). It is written from scratch here
for a driver in fog at night:
  - expressways are the brightest lines on the map, then trunk/primary, then everything else, dimmer;
  - no points of interest (shops, restaurants, etc.), so nothing competes with the road and the warning;
  - buildings are flat and dark, and rise as low 3D blocks from zoom 15 when the tile has a height for them
    (OpenMapTiles render_height; nothing is invented, and buildings without data stay flat);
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

# The palette (see android/.../ui/Theme.kt). Red and amber are deliberately absent.
BG_LOW, LAND = "#0A131A", "#101C25"
WATER, VEGETATION = "#102D3D", "#142B28"
BUILDING, BUILDING_EDGE = "#1B2C38", "#22374A"
CASING = "#0A131A"
MINOR, SERVICE = "#263845", "#1F303B"
SECONDARY, PRIMARY = "#3A4D5B", "#526575"
MOTORWAY, MOTORWAY_LINK = "#8295A3", "#6A7F8E"
RAIL, BOUNDARY = "#22323D", "#3A4D5B"
TEXT, TEXT_2, TEXT_3, HALO = "#EAF1F5", "#C9D6DE", "#9FB3C0", "#0A131A"
WATER_TEXT = "#5B8BA8"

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


# road classes from least to most important: (layer id, filter, colour, width curve, casing curve or None, minzoom)
ROADS = [
    ("service", cls("service", "track"), SERVICE, zoom(14, 0.5, 18, 6), None, 14),
    ("minor", cls("minor"), MINOR, zoom(12.5, 0.4, 14, 1.5, 18, 10), None, 12.5),
    ("secondary", cls("secondary", "tertiary"), SECONDARY, zoom(9, 0.4, 12, 1.4, 18, 14), zoom(12, 2.2, 18, 17), 9),
    ("motorway_link", ["all", cls("motorway", "trunk"), ["==", ["get", "ramp"], 1]], MOTORWAY_LINK,
     zoom(12, 0.8, 14, 2, 18, 10), zoom(12, 1.6, 14, 3.2, 18, 13), 12),
    ("primary", ["all", cls("primary", "trunk"), ["!=", ["get", "ramp"], 1]], PRIMARY,
     zoom(6, 0.4, 10, 1.4, 14, 4, 18, 18), zoom(10, 2.4, 14, 5.6, 18, 21), 6),
    ("motorway", ["all", cls("motorway"), ["!=", ["get", "ramp"], 1]], MOTORWAY,
     zoom(5, 0.6, 8, 1.4, 10, 2.2, 14, 5, 18, 20), zoom(8, 2.4, 10, 3.4, 14, 7, 18, 24), 5),
]


def roads():
    layers = []
    # tunnels: dim, under everything
    for id_, flt, colour, width, _, mz in ROADS:
        layers.append(line(f"tunnel_{id_}", "transportation", colour, width, ["all", LINES, TUNNEL, flt],
                           minzoom=max(mz, 12), opacity=0.35))
    layers.append(line("rail", "transportation", RAIL, zoom(11, 0.6, 18, 3), ["all", LINES, NOT_TUNNEL, cls("rail")],
                       minzoom=11))
    # casings first, then the fills from least to most important, so expressways are drawn on top
    for id_, flt, _, _, casing, mz in ROADS:
        if casing is not None:
            layers.append(line(f"road_{id_}_casing", "transportation", CASING, casing, ["all", LINES, NOT_TUNNEL, flt],
                               minzoom=max(mz, 8)))
    for id_, flt, colour, width, _, mz in ROADS:
        layers.append(line(f"road_{id_}", "transportation", colour, width, ["all", LINES, NOT_TUNNEL, flt], minzoom=mz))
    return layers


def labels():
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

    return [
        {"id": "water_name", "type": "symbol", "source": SRC, "source-layer": "water_name", "minzoom": 9,
         "filter": LINES,
         "layout": {"symbol-placement": "line", "symbol-spacing": 400, "text-field": NAME, "text-font": ITALIC,
                    "text-size": 12, "text-letter-spacing": 0.1},
         "paint": dict(halo, **{"text-color": WATER_TEXT})},
        {"id": "road_name", "type": "symbol", "source": SRC, "source-layer": "transportation_name", "minzoom": 12.5,
         "filter": ["all", LINES, cls("motorway", "trunk", "primary", "secondary")],
         "layout": {"symbol-placement": "line", "symbol-spacing": 350, "text-field": NAME, "text-font": REGULAR,
                    "text-size": zoom(12.5, 11, 16, 13.5), "text-rotation-alignment": "map",
                    "text-pitch-alignment": "viewport", "text-max-angle": 30, "text-padding": 4},
         "paint": dict(halo, **{"text-color": TEXT_3})},
        # highway numbers (NH 48, NE 4 ...) as small light badges; no sprite needed
        {"id": "road_ref", "type": "symbol", "source": SRC, "source-layer": "transportation_name", "minzoom": 7,
         "filter": ["all", LINES, ["has", "ref"], ["<=", ["get", "ref_length"], 6], cls("motorway", "trunk", "primary")],
         "layout": {"symbol-placement": "line", "symbol-spacing": 500, "text-field": ["to-string", ["get", "ref"]],
                    "text-font": BOLD, "text-size": zoom(7, 9, 14, 11), "text-rotation-alignment": "viewport",
                    "text-pitch-alignment": "viewport", "text-padding": 8},
         "paint": {"text-color": TEXT, "text-halo-color": "#2A3D4A", "text-halo-width": 3}},
        place("place_village", ["match", ["get", "class"], ["village", "suburb", "hamlet"], True, False],
              TEXT_3, zoom(11, 10, 15, 12), 11),
        place("place_town", cls("town"), TEXT_2, zoom(8, 11, 13, 14), 8),
        place("place_city", cls("city"), TEXT, zoom(4, 11, 8, 14, 12, 18), 4, font=BOLD),
        place("place_state", cls("state"), "#6F8593", 10, 4, maxzoom=8, upper=True),
        place("place_country", cls("country"), TEXT_3, zoom(2, 10, 6, 13), 2, maxzoom=7, upper=True),
    ]


def night(positron: dict) -> dict:
    layers = [
        {"id": "background", "type": "background",
         "paint": {"background-color": ["interpolate", ["linear"], ["zoom"], 5, BG_LOW, 10, LAND]}},
        fill("vegetation", "landcover", VEGETATION, cls("wood", "grass", "wetland"), opacity=0.55),
        fill("park", "park", VEGETATION, POLYGONS, opacity=0.45),
        fill("water", "water", WATER, NOT_TUNNEL),
        line("waterway", "waterway", WATER, zoom(8, 0.5, 14, 2, 18, 6), ["all", LINES, NOT_TUNNEL], minzoom=8),
        fill("aeroway_area", "aeroway", "#16242E", POLYGONS, minzoom=11),
        line("aeroway_runway", "aeroway", "#22323D", zoom(11, 2, 18, 30), ["all", LINES, cls("runway")], minzoom=11),
        {"id": "building", "type": "fill", "source": SRC, "source-layer": "building", "minzoom": 13, "maxzoom": 15,
         "paint": {"fill-color": BUILDING, "fill-outline-color": BUILDING_EDGE,
                   "fill-opacity": ["interpolate", ["linear"], ["zoom"], 13, 0.3, 14.5, 0.8]}},
        *roads(),
        # 3D blocks only where the tile gives a height; secondary to the roads (dark, semi-opaque)
        {"id": "building_3d", "type": "fill-extrusion", "source": SRC, "source-layer": "building", "minzoom": 15,
         "filter": ["!", ["has", "hide_3d"]],
         "paint": {"fill-extrusion-color": BUILDING, "fill-extrusion-base": ["get", "render_min_height"],
                   "fill-extrusion-height": ["get", "render_height"],
                   "fill-extrusion-opacity": ["interpolate", ["linear"], ["zoom"], 15, 0.0, 16, 0.75]}},
        line("boundary_state", "boundary", "#2A3B47", zoom(4, 0.6, 10, 1.2),
             ["all", ["==", ["typeof", ["get", "admin_level"]], "number"], [">=", ["get", "admin_level"], 3],
              ["<=", ["get", "admin_level"], 4], ["!=", ["get", "maritime"], 1]], minzoom=4, dash=[3, 2]),
        line("boundary_country", "boundary", BOUNDARY, zoom(2, 0.8, 10, 1.6),
             ["all", ["==", ["get", "admin_level"], 2], ["!=", ["get", "maritime"], 1]], dash=[4, 2]),
        *labels(),
    ]
    return {
        "version": 8,
        "name": "Kohra night",
        "metadata": {"generator": "scripts/make_dark_map.py"},
        "sources": {SRC: positron["sources"][SRC]},
        "glyphs": positron["glyphs"],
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
    ap.add_argument("--dark-only", action="store_true", help="write only kohra-dark.json")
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
    write("kohra-dark.json", night(positron))


if __name__ == "__main__":
    main()
