#!/usr/bin/env python3
"""Build the app's map styles (data/map/kohra-dark.json and kohra-light.json) from OpenFreeMap's Positron style.

    python scripts/make_dark_map.py              # download Positron, write the light style and the recoloured dark one
    python scripts/make_dark_map.py --from FILE  # use a saved copy of Positron instead

The light style is Positron as published. Which one the app shows is MapStyle.BASE_ASSET.

Only colours change: the tiles, fonts, icons and layer order stay OpenFreeMap's (free, no key). The palette
follows the app theme (android/.../ui/Theme.kt): dark blue-grey ground, roads lighter than land, the
Kohra teal kept for the app's own overlays. Credit: OpenFreeMap, OpenMapTiles, OpenStreetMap contributors.
"""
import argparse
import json
import urllib.request
from pathlib import Path

SOURCE = "https://tiles.openfreemap.org/styles/positron"
OUT_DIR = Path(__file__).resolve().parents[1] / "data" / "map"

GROUND, WATER = "#0f1b24", "#0a1620"
ROAD_CASING = "#0b141b"
LABEL, LABEL_HALO = "#b4c6d0", "#0f1b24"
PLACE, PLACE_HALO = "#e3edf2", "#0f1b24"

# layer id -> {paint property: colour}. A layer that is not listed must not carry a colour.
PALETTE = {
    "background": {"background-color": GROUND},
    "park": {"fill-color": "#12241f"},
    "water": {"fill-color": WATER},
    "landcover_ice_shelf": {"fill-color": "#1c2a33"},
    "landcover_glacier": {"fill-color": "#1c2a33"},
    "landuse_residential": {"fill-color": "#13212b"},
    "landcover_wood": {"fill-color": "#102520"},
    "waterway": {"line-color": "#0f2a38"},
    "building": {"fill-color": "#192934", "fill-outline-color": "#21343f"},
    "tunnel_motorway_casing": {"line-color": ROAD_CASING},
    "tunnel_motorway_inner": {"line-color": "#34464f"},
    "aeroway-taxiway": {"line-color": "#2a3b45"},
    "aeroway-runway-casing": {"line-color": "#2a3b45"},
    "aeroway-area": {"fill-color": "#1a2b36"},
    "aeroway-runway": {"line-color": "#3a4d58"},
    "road_area_pier": {"fill-color": GROUND},
    "road_pier": {"line-color": GROUND},
    "highway_path": {"line-color": "#22333d"},
    "highway_minor": {"line-color": "#2b3d48"},
    "highway_major_casing": {"line-color": ROAD_CASING},
    "highway_major_inner": {"line-color": "#46606d"},
    "highway_major_subtle": {"line-color": "#2d3f4a"},
    "highway_motorway_casing": {"line-color": ROAD_CASING},
    "highway_motorway_inner": {"line-color": "#7893a1"},
    "highway_motorway_subtle": {"line-color": "#34484f"},
    "railway_transit": {"line-color": "#26363f"},
    "railway_transit_dashline": {"line-color": GROUND},
    "railway_service": {"line-color": "#26363f"},
    "railway_service_dashline": {"line-color": GROUND},
    "railway": {"line-color": "#26363f"},
    "railway_dashline": {"line-color": GROUND},
    "highway_motorway_bridge_casing": {"line-color": ROAD_CASING},
    "highway_motorway_bridge_inner": {"line-color": "#7893a1"},
    "boundary_3": {"line-color": "#3a4d58"},
    "boundary_2": {"line-color": "#4a6070"},
    "boundary_disputed": {"line-color": "#4a6070"},
    "waterway_line_label": {"text-color": "#5f8db3", "text-halo-color": LABEL_HALO},
    "water_name_point_label": {"text-color": "#5f8db3", "text-halo-color": LABEL_HALO},
    "water_name_line_label": {"text-color": "#5f8db3", "text-halo-color": LABEL_HALO},
    "highway-name-path": {"text-color": "#8aa0ac", "text-halo-color": LABEL_HALO},
    "highway-name-minor": {"text-color": LABEL, "text-halo-color": LABEL_HALO},
    "highway-name-major": {"text-color": LABEL, "text-halo-color": LABEL_HALO},
    "airport": {"text-color": LABEL, "text-halo-color": LABEL_HALO},
    "label_other": {"text-color": LABEL, "text-halo-color": LABEL_HALO},
    "label_village": {"text-color": PLACE, "text-halo-color": PLACE_HALO},
    "label_town": {"text-color": PLACE, "text-halo-color": PLACE_HALO},
    "label_state": {"text-color": "#8fa6b2", "text-halo-color": PLACE_HALO},
    "label_city": {"text-color": PLACE, "text-halo-color": PLACE_HALO},
    "label_city_capital": {"text-color": PLACE, "text-halo-color": PLACE_HALO},
    "label_country_3": {"text-color": PLACE, "text-halo-color": PLACE_HALO},
    "label_country_2": {"text-color": PLACE, "text-halo-color": PLACE_HALO},
    "label_country_1": {"text-color": PLACE, "text-halo-color": PLACE_HALO},
}


def recolour(style: dict) -> dict:
    ids = {layer["id"] for layer in style["layers"]}
    unknown = set(PALETTE) - ids
    if unknown:
        raise SystemExit(f"palette names layers the source style does not have: {sorted(unknown)}")
    for layer in style["layers"]:
        paint = layer.setdefault("paint", {})
        colours = [k for k in paint if k.endswith("color")]
        wanted = PALETTE.get(layer["id"], {})
        missing = [k for k in colours if k not in wanted]
        if missing:
            raise SystemExit(f"layer {layer['id']} has colours the palette does not set: {missing}")
        paint.update(wanted)
    style["name"] = "Kohra dark"
    style.pop("id", None)
    return style


def write(name: str, style: dict) -> None:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    out = OUT_DIR / name
    out.write_text(json.dumps(style, indent=1, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"wrote {out}")


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--from", dest="src", help="a saved copy of the Positron style, instead of downloading")
    args = ap.parse_args()
    if args.src:
        text = Path(args.src).read_text(encoding="utf-8")
    else:
        with urllib.request.urlopen(SOURCE, timeout=30) as r:
            text = r.read().decode("utf-8")
    light = json.loads(text)
    light["name"] = "Kohra light"
    light.pop("id", None)
    write("kohra-light.json", light)
    write("kohra-dark.json", recolour(json.loads(text)))


if __name__ == "__main__":
    main()
