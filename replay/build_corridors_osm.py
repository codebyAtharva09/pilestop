#!/usr/bin/env python3
"""Build data/corridors/{dme-nuh,yew-mathura}.geojson from REAL road geometry (OpenStreetMap), same format as before.

Road shapes: (c) OpenStreetMap contributors, ODbL (https://www.openstreetmap.org/copyright). The motorway ways are
downloaded once with the Overpass API (not stored in the repo):

  dme.json   way["highway"="motorway"]["ref"="NE-4"](27.95,76.95,28.25,77.20);                 out geom tags;
             (OpenStreetMap calls the Delhi-Mumbai Expressway "Delhi - Vadodara Expressway", ref NE-4)
  yew.json   way["highway"="motorway"]["name"~"Yamuna Expressway",i](27.45,77.55,27.80,77.90); out geom tags;

    python replay/build_corridors_osm.py --osm-dir <folder with dme.json and yew.json>
    python replay/make_traces.py

What is real and what is not: the two carriageways are the real, separate one-way roads. The service road and the toll, fuel
and rest exclusion points are NOT surveyed: the service road is a synthetic line 8 m beside the southbound carriageway over
one stretch (so there is something for the "ambiguous road" test to hit), and the exclusion points are placeholders placed on
the road at fixed distances. Replayed drives and the other vehicles remain simulated.
"""
import argparse
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from build_corridors import OUT, SERVICE_OFFSET_M, STEP_M, bearing, chainage, feature, haversine, parallel, resample  # noqa: E402

WINDOW_M = 10_440.0
SPECS = {
    "dme-nuh": {"file": "dme.json", "service": (6500, 9500), "exclusions": [("toll", 2000), ("fuel", 7000), ("rest", 9000)],
                "note": "Delhi-Mumbai Expressway (OpenStreetMap: Delhi - Vadodara Expressway, NE-4) near Nuh"},
    "yew-mathura": {"file": "yew.json", "service": (6500, 9500), "exclusions": [("toll", 2500), ("rest", 8000)],
                    "note": "Yamuna Expressway near Mathura"},
}


def chains(ways: list[dict]) -> list[list[tuple[float, float]]]:
    """Join the way pieces end to start (the end of one is the start of the next) into continuous lines of (lat, lon)."""
    def pts_of(w):
        return [(p["lat"], p["lon"]) for p in w["geometry"]]

    pieces = [pts_of(w) for w in ways if len(w.get("geometry", [])) >= 2]
    by_start = {pc[0]: pc for pc in pieces}
    ends = {pc[-1] for pc in pieces}
    out = []
    for head in [pc for pc in pieces if pc[0] not in ends]:
        line, cur, seen = list(head), head, {head[0]}
        while cur[-1] in by_start and cur[-1] not in seen:
            seen.add(cur[-1])
            cur = by_start[cur[-1]]
            line += cur[1:]
        out.append(line)
    return out


def length(pts) -> float:
    return sum(haversine(a, b) for a, b in zip(pts, pts[1:]))


def travels_north(pts) -> bool:
    return pts[-1][0] > pts[0][0]


def take(pts, start_m: float, span_m: float):
    """The part of a line from start_m to start_m + span_m along it."""
    out, run = [], 0.0
    for a, b in zip(pts, pts[1:]):
        seg = haversine(a, b)
        if run + seg >= start_m and run <= start_m + span_m:
            out.append(a)
        run += seg
        if run > start_m + span_m:
            out.append(b)
            break
    return out


def nearest(pts, target) -> int:
    return min(range(len(pts)), key=lambda i: haversine(pts[i], target))


def build(cid: str, spec: dict, ways: list[dict]) -> tuple[dict, dict]:
    lines = [c for c in chains(ways) if length(c) > WINDOW_M + 3000]
    north = max((c for c in lines if travels_north(c)), key=length)
    south = max((c for c in lines if not travels_north(c)), key=length)
    # the middle of the northbound line, away from where the data ends
    start = (length(north) - WINDOW_M) / 2
    n_win = take(north, start, WINDOW_M)
    # the matching southbound part: from where the window ends (north) back down to where it starts
    i0, i1 = nearest(south, n_win[-1]), nearest(south, n_win[0])
    if i0 > i1:
        raise SystemExit(f"{cid}: the southbound line does not run alongside the chosen window")
    s_win = south[i0:i1 + 1]
    n, s = resample(n_win), resample(s_win)
    n_ch, s_ch = chainage(n), chainage(s)
    lo, hi = spec["service"]
    stretch = [p for p, c in zip(s, s_ch) if lo <= c <= hi]
    service = resample(parallel(stretch, -SERVICE_OFFSET_M))
    meta = {"source": "OpenStreetMap contributors (ODbL), " + spec["note"] + ". Service road and exclusion points are synthetic placeholders.", "corridorId": cid}
    corridor = {"type": "FeatureCollection", "properties": meta, "features": [
        feature(n, {"dir": "N", "chainageM": n_ch}), feature(s, {"dir": "S", "chainageM": s_ch}), feature(service, {"kind": "service"})]}
    ex = []
    for kind, at in spec["exclusions"]:
        i = min(range(len(n_ch)), key=lambda k: abs(n_ch[k] - at))
        lat, lon = n[i]
        ex.append({"type": "Feature", "properties": {"kind": kind}, "geometry": {"type": "Point", "coordinates": [round(lon, 7), round(lat, 7)]}})
    return corridor, {"type": "FeatureCollection", "properties": meta, "features": ex}


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--osm-dir", type=Path, required=True)
    args = ap.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)
    for cid, spec in SPECS.items():
        ways = json.loads((args.osm_dir / spec["file"]).read_text(encoding="utf-8"))["elements"]
        corridor, exclusions = build(cid, spec, ways)
        (OUT / f"{cid}.geojson").write_text(json.dumps(corridor, separators=(",", ":")) + "\n", encoding="utf-8", newline="\n")
        (OUT / f"{cid}.exclusions.geojson").write_text(json.dumps(exclusions, indent=1) + "\n", encoding="utf-8", newline="\n")
        f = corridor["features"]
        gap = min(haversine(tuple(reversed(f[0]["geometry"]["coordinates"][len(f[0]["geometry"]["coordinates"]) // 2])),
                            tuple(reversed(p)) ) for p in f[1]["geometry"]["coordinates"])
        print(f"{cid}: N {f[0]['properties']['chainageM'][-1] / 1000:.2f} km, S {f[1]['properties']['chainageM'][-1] / 1000:.2f} km, "
              f"carriageways {gap:.0f} m apart at the middle")
    return 0


if __name__ == "__main__":
    sys.exit(main())
