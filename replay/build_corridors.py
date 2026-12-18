#!/usr/bin/env python3
"""Build data/corridors/{dme-nuh,yew-mathura}.geojson and *.exclusions.geojson (TRD 6.4).

Each corridor file is a FeatureCollection with exactly two LineStrings, one per direction of travel, each with
properties {dir: "N"|"S", chainageM: [...]} (a vertex every 10 m, chainage from 0 and only increasing), plus
service-road LineStrings with properties.kind = "service". Exclusions are Points (toll, fuel, rest).

NOTE: this builds the OLD synthetic geometry and is kept only for reference. The corridors in data/ now come from
replay/build_corridors_osm.py (real OpenStreetMap roads). The geometry below is SYNTHETIC. The waypoints are hand-placed approximations of the Delhi-Mumbai
Expressway near Nuh and the Yamuna Expressway near Mathura, not surveyed. For a real corridor, export the
motorway one-way ways from OpenStreetMap with Overpass (see README), merge them per direction, resample every
10 m and write the same files; everything else in the repo reads only these files.

    python replay/build_corridors.py
"""
import json
import math
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "data" / "corridors"
R = 6_371_000.0
STEP_M = 10.0
CARRIAGEWAY_GAP_M = 30.0
SERVICE_OFFSET_M = 8.0      # the service road runs 8 m from the southbound line along a stretch (test N3)

# base waypoints (lat, lon), travelling in the "N" direction
CORRIDORS = {
    "dme-nuh": {
        "waypoints": [(28.0600, 76.9800), (28.0800, 76.9860), (28.1000, 76.9950), (28.1200, 77.0020), (28.1400, 77.0070), (28.1500, 77.0100)],
        "service": (3000, 6000),
        "exclusions": [("toll", 2000), ("fuel", 7000), ("rest", 9000)],
        "note": "Delhi-Mumbai Expressway near Nuh (approximate, synthetic geometry)",
    },
    "yew-mathura": {
        "waypoints": [(27.6000, 77.7450), (27.6200, 77.7380), (27.6400, 77.7300), (27.6600, 77.7190), (27.6800, 77.7080), (27.6850, 77.7050)],
        "service": (3500, 6500),
        "exclusions": [("toll", 2500), ("rest", 8000)],
        "note": "Yamuna Expressway near Mathura (approximate, synthetic geometry)",
    },
}


def haversine(a, b):
    p1, p2 = math.radians(a[0]), math.radians(b[0])
    dp, dl = p2 - p1, math.radians(b[1] - a[1])
    h = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * R * math.asin(math.sqrt(h))


def bearing(a, b):
    p1, p2, dl = math.radians(a[0]), math.radians(b[0]), math.radians(b[1] - a[1])
    y = math.sin(dl) * math.cos(p2)
    x = math.cos(p1) * math.sin(p2) - math.sin(p1) * math.cos(p2) * math.cos(dl)
    return (math.degrees(math.atan2(y, x)) + 360) % 360


def offset(p, brg, metres):
    r = math.radians(brg)
    return (p[0] + metres * math.cos(r) / 111_195.0,
            p[1] + metres * math.sin(r) / (111_195.0 * math.cos(math.radians(p[0]))))


def resample(points, step=STEP_M):
    """Walk the waypoints and emit a vertex every `step` metres (straight segments between waypoints)."""
    out = [points[0]]
    carry = 0.0
    for a, b in zip(points, points[1:]):
        seg = haversine(a, b)
        d = step - carry
        while d <= seg:
            t = d / seg
            out.append((a[0] + t * (b[0] - a[0]), a[1] + t * (b[1] - a[1])))
            d += step
        carry = seg - (d - step)
    return out


def chainage(points):
    c = [0.0]
    for a, b in zip(points, points[1:]):
        c.append(c[-1] + haversine(a, b))
    return [round(x, 1) for x in c]


def parallel(points, metres):
    """The same line shifted sideways (to the right of travel when metres > 0)."""
    out = []
    for i, p in enumerate(points):
        b = bearing(points[max(i - 1, 0)], points[min(i + 1, len(points) - 1)])
        out.append(offset(p, b + 90.0, metres))
    return out


def feature(coords, props):
    return {"type": "Feature", "properties": props,
            "geometry": {"type": "LineString", "coordinates": [[round(lon, 7), round(lat, 7)] for lat, lon in coords]}}


def build(cid: str, spec: dict) -> tuple[dict, dict]:
    north = resample(spec["waypoints"])
    # the southbound carriageway: the same road, the other way, one carriageway-gap to the east
    south = resample(list(reversed(parallel(north, -CARRIAGEWAY_GAP_M))))  # re-resample: bends change the spacing
    n_ch, s_ch = chainage(north), chainage(south)
    # a service road 8 m from the southbound line over a stretch (so a phone on it is AMBIGUOUS)
    lo, hi = spec["service"]
    stretch = [p for p, c in zip(south, s_ch) if lo <= c <= hi]
    service = resample(parallel(stretch, -SERVICE_OFFSET_M))
    meta = {"source": "synthetic: " + spec["note"], "corridorId": cid}
    corridor = {"type": "FeatureCollection", "properties": meta, "features": [
        feature(north, {"dir": "N", "chainageM": n_ch}),
        feature(south, {"dir": "S", "chainageM": s_ch}),
        feature(service, {"kind": "service"}),
    ]}
    ex = []
    for kind, at in spec["exclusions"]:
        i = min(range(len(n_ch)), key=lambda k: abs(n_ch[k] - at))
        lat, lon = north[i]
        ex.append({"type": "Feature", "properties": {"kind": kind}, "geometry": {"type": "Point", "coordinates": [round(lon, 7), round(lat, 7)]}})
    exclusions = {"type": "FeatureCollection", "properties": meta, "features": ex}
    return corridor, exclusions


def main() -> int:
    OUT.mkdir(parents=True, exist_ok=True)
    for cid, spec in CORRIDORS.items():
        corridor, exclusions = build(cid, spec)
        (OUT / f"{cid}.geojson").write_text(json.dumps(corridor, separators=(",", ":")) + "\n", encoding="utf-8", newline="\n")
        (OUT / f"{cid}.exclusions.geojson").write_text(json.dumps(exclusions, indent=1) + "\n", encoding="utf-8", newline="\n")
        n = corridor["features"][0]["properties"]["chainageM"][-1]
        print(f"wrote data/corridors/{cid}.geojson ({n / 1000:.1f} km per direction)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
