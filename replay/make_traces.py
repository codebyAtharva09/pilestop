#!/usr/bin/env python3
"""Build the replay traces: data/traces/{corridor}/{name}.csv (TRD 7.6, 9.1).

Columns: tOffsetMs,lat,lon,accM,speedKmh,headingDeg  (1,000 ms steps, all aligned at t = 0 when A starts;
headingDeg is empty below 5 km/h, like real GPS). Positions walk a corridor line by chainage with a speed
profile plus 3 m of seeded Gaussian noise, so the output is identical on every run.

  A_stop            75 km/h for 25 s, then 75 -> 8 km/h in 3 s (6.2 m/s^2), then standing still
  B_approach        75 km/h, same direction; 1.8 km behind A's stop at the moment S1's stop confirms the incident,
                    then eases off to 30 km/h (as a warned driver would) and is still short of the stop at the end
  B_far_possible    75 km/h; 700 m behind A's stop at the moment A stops (test I2: a single stop gives the chime only)
  S1_second_stop    a synthetic vehicle that hard-stops 100 m behind A, 45 s after A stopped (test I1)
  N1_toll_stop      a hard stop inside the toll-plaza exclusion (negative: no incident)
  N2_opposite       approaches on the OTHER carriageway (negative: wrong carriageway)
  N3_service_road   drives along the parallel service road, within 5 m of it (negative: ambiguous road)
  N4_bad_gps        the same stop as A, but accuracy 45 m (negative: no incident)
  N5_vehicle_ahead  the same carriageway and direction, 600 m PAST A's stop at 75 km/h (negative: the stop is behind it)

HONEST NOTE: these are synthetic traces (driven along the real OpenStreetMap carriageways in data/corridors). Nothing here is a recording of a real drive.
"""
import csv
import json
import math
import random
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from build_corridors import bearing, haversine, offset  # noqa: E402

ROOT = Path(__file__).resolve().parents[1]
CORR = ROOT / "data" / "corridors"
OUT = ROOT / "data" / "traces"
SEED = 20261218
KMH = 1 / 3.6
STOP_AT_CH = {"dme-nuh": 6000.0, "yew-mathura": 5500.0}   # clear of the toll, fuel and rest exclusions
NOISE_M = 3.0
MAX_NOISE_M = 4.5   # clamp, so "within 5 m of the service road" holds for every fix
HEADER = ["tOffsetMs", "lat", "lon", "accM", "speedKmh", "headingDeg"]


def load_lines(cid):
    d = json.loads((CORR / f"{cid}.geojson").read_text(encoding="utf-8"))
    out = {}
    for f in d["features"]:
        pts = [(c[1], c[0]) for c in f["geometry"]["coordinates"]]
        key = f["properties"].get("dir") or f["properties"].get("kind")
        ch = f["properties"].get("chainageM")
        if ch is None:
            ch = [0.0]
            for a, b in zip(pts, pts[1:]):
                ch.append(ch[-1] + haversine(a, b))
        out[key] = (pts, ch)
    return out


def at(line, chainage):
    pts, ch = line
    c = max(0.0, min(ch[-1], chainage))
    for i in range(len(pts) - 1):
        if c <= ch[i + 1]:
            t = (c - ch[i]) / (ch[i + 1] - ch[i])
            p = (pts[i][0] + t * (pts[i + 1][0] - pts[i][0]), pts[i][1] + t * (pts[i + 1][1] - pts[i][1]))
            return p, bearing(pts[i], pts[i + 1])
    return pts[-1], bearing(pts[-2], pts[-1])


def drive(line, start_ch, speeds_kmh, acc_m=6.0, bad_acc=None, seed=0):
    """Walk the line: one fix per second, speed profile in km/h, 3 m noise. bad_acc = {second: accM}."""
    rng = random.Random(SEED + seed)
    ch, rows = start_ch, []
    for t, v in enumerate(speeds_kmh):
        (lat, lon), brg = at(line, ch)
        nlat, nlon = offset((lat, lon), rng.uniform(0, 360), min(abs(rng.gauss(0, NOISE_M)), MAX_NOISE_M))
        acc = (bad_acc or {}).get(t, acc_m)
        rows.append([t * 1000, round(nlat, 7), round(nlon, 7), acc, round(v, 1), round(brg, 1) if v >= 5 else ""])
        ch += v * KMH
    return rows


def stop_profile(cruise_s, to=8.0, hold_s=40, v=75.0):
    """cruise at v, fall to `to` km/h within 3 s, then stand still."""
    return [v] * cruise_s + [v - (v - to) / 3, v - 2 * (v - to) / 3, to, 2.0] + [0.0] * hold_s


def warned_profile(react_s, v=75.0, slow=30.0, then_s=60):
    """The vehicle behind: cruise, then after the warning ease off by 3 km/h each second and carry on slowly."""
    steps = int((v - slow) / 3)
    return [v] * react_s + [v - 3.0 * (k + 1) for k in range(steps)] + [slow] * then_s


def write(cid, name, rows):
    d = OUT / cid
    d.mkdir(parents=True, exist_ok=True)
    with (d / f"{name}.csv").open("w", encoding="utf-8", newline="") as f:
        w = csv.writer(f, lineterminator="\n")
        w.writerow(HEADER)
        w.writerows(rows)


def build(cid, negatives):
    lines = load_lines(cid)
    n_line = lines["N"]
    stop_ch = STOP_AT_CH[cid]
    cruise = 25
    a_travel = sum([75.0] * cruise) * KMH + sum(stop_profile(cruise)[cruise:cruise + 4]) * KMH   # metres until it stops
    a_start = stop_ch - a_travel
    a = stop_profile(cruise)
    write(cid, "A_stop", drive(n_line, a_start, a, 5.0, seed=1))
    # Timing matters: the distance is measured at the moment the alert becomes due.
    #   B_approach: 1.8 km behind A's stop when the incident is CONFIRMED (S1 stops), so B should get confirmed_2000
    #   B_far_possible: 700 m behind A's stop when A stops, so a single stop gives B the chime only
    a_stop_t = cruise + 3                     # first fix under 5 km/h
    s1_stop_t = cruise + 4 + 45
    s1_fix_t = s1_stop_t + 3                  # S1's first fix under 5 km/h
    write(cid, "B_approach", drive(n_line, stop_ch - 1800 - s1_fix_t * 75.0 * KMH, warned_profile(s1_fix_t + 8), 6.0, seed=2))
    if not negatives:
        return
    write(cid, "B_far_possible", drive(n_line, stop_ch - 700 - a_stop_t * 75.0 * KMH, [75.0] * 60, 6.0, seed=3))
    # S1: arrives at 75 km/h and hard-stops 100 m behind A's stop, 45 s after A stopped
    s1_travel = s1_stop_t * 75.0 * KMH
    write(cid, "S1_second_stop", drive(n_line, stop_ch - 100 - s1_travel, [75.0] * s1_stop_t + [50.0, 25.0, 8.0, 2.0] + [0.0] * 30, 6.0, seed=4))
    # N1: hard stop inside the toll plaza exclusion
    toll_ex = json.loads((CORR / f"{cid}.exclusions.geojson").read_text(encoding="utf-8"))
    toll = next(f for f in toll_ex["features"] if f["properties"]["kind"] == "toll")["geometry"]["coordinates"]
    pts, ch = n_line
    toll_ch = min(range(len(pts)), key=lambda i: haversine(pts[i], (toll[1], toll[0])))
    toll_chainage = ch[toll_ch]
    travel = sum(stop_profile(cruise)[:cruise + 3]) * KMH
    write(cid, "N1_toll_stop", drive(n_line, toll_chainage - travel, stop_profile(cruise), 5.0, seed=5))
    # N2: the other carriageway, approaching the same place from the other side
    s_line = lines["S"]
    write(cid, "N2_opposite", drive(s_line, s_line[1][-1] - stop_ch - 1800, [75.0] * 100, 6.0, seed=6))
    # N3: along the service road (it only covers a stretch), 5 m or less from its line
    svc = lines["service"]
    write(cid, "N3_service_road", drive(svc, 0.0, [60.0] * int(svc[1][-1] / (60 * KMH)), 5.0, seed=7))
    # N4: the same stop as A but with 45 m accuracy in the stop window
    bad = {t: 45.0 for t in range(cruise - 2, cruise + 12)}
    write(cid, "N4_bad_gps", drive(n_line, a_start, a, 5.0, bad_acc=bad, seed=8))
    # N5: a vehicle already past A's stop: same carriageway, same direction, in range, but the hazard is behind it
    write(cid, "N5_vehicle_ahead", drive(n_line, stop_ch + 600, [75.0] * 60, 6.0, seed=9))


def main():
    build("dme-nuh", negatives=True)
    build("yew-mathura", negatives=False)
    n = sum(1 for _ in OUT.rglob("*.csv"))
    print(f"wrote {n} traces under data/traces/")
    return 0


if __name__ == "__main__":
    sys.exit(main())
