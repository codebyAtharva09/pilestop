#!/usr/bin/env python3
"""Build data/map/india-boundary.geojson: the Indian-viewpoint boundary overlay and its provenance record.

    python scripts/make_india_boundary.py --ne ne_10m_admin_0_countries_ind.zip --coast ne_10m_coastline.zip

Needs shapely, pyshp and mapbox-vector-tile (pip install shapely pyshp mapbox-vector-tile). The app does not
need them: they are only for regenerating the checked-in data file.

What it writes (kinds of feature):
  outline  The Indian-viewpoint LAND boundary from Natural Earth's "India point of view" country file, only where
           OpenStreetMap's own boundary is suppressed in the app (northern Jammu & Kashmir / Ladakh / Gilgit-Baltistan /
           Aksai Chin, and Arunachal Pradesh's northern boundary). Elsewhere the app keeps OpenStreetMap's boundary, which
           agrees with the Natural Earth line to about 2 km.
  loc      Line of Control, from OpenStreetMap features named as such, clipped to the Indian-viewpoint outline.
  lac      Line of Actual Control (and the OpenStreetMap "China-India LAC" feature), same treatment.
  agpl     Actual Ground Position Line (Siachen), same treatment.
  label    Text anchors for the control lines (a few per line).
  note     One text point for the Kalapani area (India's official map shows it in India; Nepal also claims it).

This is NOT a Survey of India product. Natural Earth is public domain and generalised (1:10 million); the control lines are
OpenStreetMap contributors' data (ODbL). Keep the data replaceable: only this file changes when authoritative boundary data and
its redistribution rights are cleared. See docs in verification/ and the source record written next to the data.
"""
import argparse
import gzip
import hashlib
import json
import math
import sys
import urllib.request
import zipfile
from datetime import date
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]
OUT_DIR = REPO / "data" / "map"
UA = "KohraAlert/0.1 (hackathon prototype)"
TILEJSON = "https://tiles.openfreemap.org/planet"

# Where OpenStreetMap's conflicting lines are suppressed (lon_min, lat_min, lon_max, lat_max). Keep in step with
# scripts/make_dark_map.py (INDIA_NORTH, INDIA_ARUNACHAL).
NORTH = (72.0, 30.0, 81.6, 37.3)
ARUNACHAL = (91.4, 26.5, 97.6, 29.7)
# the outline is drawn only where it replaces a suppressed line that OpenStreetMap has no solid counterpart for: south of 32 N the
# OpenStreetMap boundary with Tibet agrees with the Natural Earth line (to about 2 km), so it is kept and nothing is drawn over it
OUTLINE_NORTH = (72.0, 32.0, 81.6, 37.3)
KALAPANI = (80.78, 30.22)
CONTROL_NAMES = {
    "loc": ("lineofcontrol",),
    "lac": ("lineofactualcontrol", "china-indialac"),
    "agpl": ("actualgroundpositionline",),
}
LABELS = {"loc": "Line of Control (LoC), approximate", "lac": "Line of Actual Control (LAC), approximate",
          "agpl": "Actual Ground Position Line, approximate"}
TILE_Z = 9
LABELS_PER_KIND = {"loc": 3, "lac": 3, "agpl": 1}


def fetch(url: str) -> bytes:
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": UA}), timeout=60) as r:
        return r.read()


def tile_lonlat(z, x, y, px, py, ext=4096):
    n = 2 ** z
    return ((x + px / ext) / n * 360 - 180, math.degrees(math.atan(math.sinh(math.pi * (1 - 2 * (y + py / ext) / n)))))


def tile_xy(z, lon, lat):
    n = 2 ** z
    return int((lon + 180) / 360 * n), int((1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * n)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--ne", required=True, help="ne_10m_admin_0_countries_ind.zip (Natural Earth, India viewpoint)")
    ap.add_argument("--coast", required=True, help="ne_10m_coastline.zip (Natural Earth)")
    ap.add_argument("--no-tiles", action="store_true", help="skip the OpenFreeMap download (no control lines)")
    args = ap.parse_args()
    import shapefile
    import mapbox_vector_tile
    from shapely.geometry import LineString, MultiLineString, box, mapping, shape
    from shapely.ops import linemerge, unary_union

    ne_bytes = Path(args.ne).read_bytes()
    work = Path(args.ne).with_suffix("")
    with zipfile.ZipFile(args.ne) as z:
        z.extractall(work)
    shp = next(work.glob("*.shp"))
    recs = {s.record.as_dict()["ADM0_A3"]: shape(s.shape.__geo_interface__) for s in shapefile.Reader(str(shp), encoding="utf8").shapeRecords()}
    india, china = recs["IND"], recs["CHN"]
    coast_dir = Path(args.coast).with_suffix("")
    with zipfile.ZipFile(args.coast) as z:
        z.extractall(coast_dir)
    region = box(*OUTLINE_NORTH).union(box(*ARUNACHAL))
    coast = unary_union([shape(s.__geo_interface__) for s in shapefile.Reader(str(next(coast_dir.glob("*.shp")))).shapes()
                         if shape(s.__geo_interface__).intersects(box(60, 0, 100, 40))])

    tilejson = json.loads(fetch(TILEJSON))
    tile_url = tilejson["tiles"][0]
    features = []

    # ---- control lines (and the OSM solid boundary kept in the app, to avoid drawing the outline twice) -----------------
    controls = {k: [] for k in CONTROL_NAMES}
    kept_osm = []
    if not args.no_tiles:
        x0, y0 = tile_xy(TILE_Z, NORTH[0] - 1, NORTH[3] + 0.5)
        x1, y1 = tile_xy(TILE_Z, ARUNACHAL[2] + 1, NORTH[1] - 0.5)
        for x in range(x0, x1 + 1):
            for y in range(y0, y1 + 1):
                try:
                    data = fetch(tile_url.format(z=TILE_Z, x=x, y=y))
                except Exception:
                    continue
                try:
                    data = gzip.decompress(data)
                except OSError:
                    pass
                layer = mapbox_vector_tile.decode(data, y_coord_down=True).get("boundary", {})
                for f in layer.get("features", []):
                    p = f["properties"]
                    if p.get("maritime") == 1:
                        continue
                    g = f["geometry"]
                    parts = g["coordinates"] if g["type"] == "MultiLineString" else [g["coordinates"]]
                    for c in parts:
                        if len(c) < 2:
                            continue
                        ls = LineString([tile_lonlat(TILE_Z, x, y, a, b, layer.get("extent", 4096)) for a, b in c])
                        name = (p.get("disputed_name") or "").lower().replace(" ", "")
                        if p.get("disputed") == 1:
                            for kind, pats in CONTROL_NAMES.items():
                                if any(name.startswith(s) for s in pats):
                                    controls[kind].append(ls)
                        elif ({"IND", "BTN", "NPL", "MMR", "BGD"} & {p.get("adm0_l"), p.get("adm0_r")}) and p.get("admin_level") == 2:
                            kept_osm.append(ls)

    outline_zone = india.buffer(0.05)
    stats = {}
    for kind, lines in controls.items():
        if not lines:
            continue
        merged = unary_union(lines)
        inside = merged.intersection(outline_zone)        # verification: a control line must lie in the Indian-viewpoint outline
        stats[kind] = {"length_deg_before": round(merged.length, 2), "length_deg_kept": round(inside.length, 2)}
        if inside.is_empty:
            continue
        merged_lines = linemerge(inside) if inside.geom_type == "MultiLineString" else inside
        simple = merged_lines.simplify(0.0015)
        features.append({"type": "Feature", "properties": {"kind": kind, "label": LABELS[kind], "approximate": True}, "geometry": mapping(simple)})
        # label anchors: the middle of the longest parts of the line (a plain label on the line, with a halo, reads at every zoom)
        parts = sorted(getattr(simple, "geoms", [simple]), key=lambda g: -g.length)[:LABELS_PER_KIND[kind]]
        for part in parts:
            if part.length >= 0.25:
                mid = part.interpolate(0.5, normalized=True)
                features.append({"type": "Feature", "properties": {"kind": "label", "control": kind, "label": LABELS[kind]},
                                 "geometry": {"type": "Point", "coordinates": [mid.x, mid.y]}})

    # ---- outline ---------------------------------------------------------------------------------------------------
    polys = india.geoms if india.geom_type == "MultiPolygon" else [india]
    edge = unary_union([LineString(p.exterior.coords).simplify(0.004) for p in polys])
    # In Arunachal the outline is needed only where India meets China (OpenStreetMap's disputed line there is the one suppressed).
    # The Bhutan, Myanmar and Bangladesh borders are OpenStreetMap's own solid lines, kept; drawing the outline there too doubled them.
    # "Where India meets China" comes from the same dataset: the part of the India outline within 0.05 degrees of its China polygon.
    arunachal_edge = edge.intersection(box(*ARUNACHAL)).intersection(china.buffer(0.05))
    edge = edge.intersection(box(*OUTLINE_NORTH)).union(arunachal_edge).difference(coast.buffer(0.15))
    if kept_osm:
        edge = edge.difference(unary_union(kept_osm).buffer(0.09))
    if not edge.is_empty:
        features.append({"type": "Feature", "properties": {"kind": "outline"}, "geometry": mapping(edge)})

    features.append({"type": "Feature", "properties": {
        "kind": "note", "label": "Kalapani area: shown in India on India's official map. Nepal also claims it."},
        "geometry": {"type": "Point", "coordinates": list(KALAPANI)}})

    def rnd(o):
        if isinstance(o, (list, tuple)):
            return [rnd(i) for i in o]
        return round(o, 4) if isinstance(o, float) else o
    for f in features:
        f["geometry"]["coordinates"] = rnd(f["geometry"]["coordinates"])

    source = {
        "dataset": "Natural Earth 1:10m Admin 0 - Countries, India point of view (ne_10m_admin_0_countries_ind)",
        "dataset_url": "https://www.naturalearthdata.com/downloads/10m-cultural-vectors/10m-admin-0-countries/",
        "dataset_sha256": hashlib.sha256(ne_bytes).hexdigest(),
        "dataset_licence": "Public domain (Natural Earth terms of use). No attribution required; credited anyway.",
        "scale": "1:10 million; generalised to 0.004 degrees (about 400 m) for the overlay",
        "control_lines": "OpenStreetMap contributors, via OpenFreeMap vector tiles (ODbL 1.0), zoom 9 geometry, simplified to 0.0015 degrees",
        "tiles_version": tilejson["tiles"][0].split("/")[-4] if "/" in tilejson["tiles"][0] else None,
        "generated": date.today().isoformat(),
        "control_line_verification": stats,
        "status": "Interim development source. NOT an official Survey of India product and not described as one. Public distribution "
                  "is subject to authoritative boundary and licensing review.",
        "suppression_regions": {"north": NORTH, "arunachal": ARUNACHAL},
        "limitations": [
            "Generalised: the lines give no border-crossing precision; the app fades them out above zoom 10.",
            "The Line of Control, Line of Actual Control and Actual Ground Position Line are OpenStreetMap contributors' lines "
            "of control, not boundaries; they are approximate, not officially surveyed, and checked only to lie inside the Indian-viewpoint outline.",
            "Above zoom 10 the crisp lines give way to a wide soft band: a generalised cartographic representation, not a verified geographic uncertainty range and not a measured margin of error.",
            "Arunachal Pradesh: the outline is drawn only where India meets China; other borders there are OpenStreetMap's own.",
            "Not verified: vertex-by-vertex distance to the Survey of India outline. The area comparison (1.1 percent symmetric difference) "
            "is not a measure of boundary accuracy.",
            "No state or union-territory boundary is included or invented for Jammu and Kashmir or Ladakh.",
        ],
    }
    out = {"type": "FeatureCollection", "name": "india-boundary", "source": source, "features": features}
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    (OUT_DIR / "india-boundary.geojson").write_text(json.dumps(out, ensure_ascii=False, separators=(",", ":")) + "\n", encoding="utf-8")
    print("wrote", OUT_DIR / "india-boundary.geojson", len(features), "features", json.dumps(stats))


if __name__ == "__main__":
    sys.exit(main())
