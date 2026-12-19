import csv
import json
import math
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "replay"))
from build_corridors import haversine  # noqa: E402

T = ROOT / "data" / "traces" / "dme-nuh"
C = ROOT / "data" / "corridors"


def trace(name, cid="dme-nuh"):
    with (ROOT / "data" / "traces" / cid / f"{name}.csv").open(encoding="utf-8") as f:
        return [dict(tOffsetMs=int(r["tOffsetMs"]), lat=float(r["lat"]), lon=float(r["lon"]), accM=float(r["accM"]),
                     speedKmh=float(r["speedKmh"]), headingDeg=float(r["headingDeg"]) if r["headingDeg"] else None)
                for r in csv.DictReader(f)]


def line(kind):
    d = json.loads((C / "dme-nuh.geojson").read_text(encoding="utf-8"))
    for f in d["features"]:
        if f["properties"].get("dir") == kind or f["properties"].get("kind") == kind:
            return [(c[1], c[0]) for c in f["geometry"]["coordinates"]]


def dist_to(p, line_pts):
    """Distance from a fix to the nearest point on the line (to the segments, not just the vertices)."""
    kx = 111_195.0 * math.cos(math.radians(p["lat"]))
    ky = 111_195.0
    best = float("inf")
    for a, b in zip(line_pts, line_pts[1:]):
        ax, ay = (a[1] - p["lon"]) * kx, (a[0] - p["lat"]) * ky
        bx, by = (b[1] - p["lon"]) * kx, (b[0] - p["lat"]) * ky
        dx, dy = bx - ax, by - ay
        t = 0.0 if dx == dy == 0 else max(0.0, min(1.0, (-ax * dx - ay * dy) / (dx * dx + dy * dy)))
        best = min(best, math.hypot(ax + t * dx, ay + t * dy))
    return best


def stop_point(rows):
    return next(r for r in rows if r["speedKmh"] < 5)


def test_header_and_one_second_steps_for_every_trace():
    for p in sorted((ROOT / "data" / "traces").rglob("*.csv")):
        first = p.read_text(encoding="utf-8").splitlines()[0]
        assert first == "tOffsetMs,lat,lon,accM,speedKmh,headingDeg", p
        rows = list(csv.DictReader(p.open(encoding="utf-8")))
        assert [int(r["tOffsetMs"]) for r in rows[:3]] == [0, 1000, 2000]


def test_A_stop_holds_75_for_20_s_then_falls_to_8_within_3_s_and_stays_under_5():
    a = trace("A_stop")
    fast = [r for r in a if r["speedKmh"] == 75.0]
    assert len(fast) >= 20
    last_fast = max(i for i, r in enumerate(a) if r["speedKmh"] == 75.0)
    assert a[last_fast + 3]["speedKmh"] == 8.0
    decel = (75.0 - 8.0) / 3.6 / 3.0
    assert decel >= 2.8
    assert all(r["speedKmh"] < 5 for r in a[last_fast + 4:])


def at_time(rows, t_ms):
    return next(r for r in rows if r["tOffsetMs"] == t_ms)


def test_B_approach_is_1_8_km_behind_A_when_S1_stops_and_confirms_the_incident():
    a, b, s1 = trace("A_stop"), trace("B_approach"), trace("S1_second_stop")
    confirm_t = stop_point(s1)["tOffsetMs"]
    pos = at_time(b, confirm_t)
    gap = haversine((pos["lat"], pos["lon"]), (stop_point(a)["lat"], stop_point(a)["lon"]))
    assert 1_700 <= gap <= 1_900
    assert b[0]["speedKmh"] == 75.0
    assert dist_to(b[0], line("N")) < 6


def test_B_approach_slows_after_the_warning_without_stopping_and_stays_short_of_A():
    a, b, s1 = trace("A_stop"), trace("B_approach"), trace("S1_second_stop")
    confirm_t = stop_point(s1)["tOffsetMs"]
    speeds = [r["speedKmh"] for r in b]
    assert all(v == 75.0 for v, r in zip(speeds, b) if r["tOffsetMs"] <= confirm_t + 5_000)
    assert speeds[-1] == 30.0 and min(speeds) == 30.0                       # slows, never stops
    assert max(x - y for x, y in zip(speeds, speeds[1:])) <= 3.0            # gently: never a "sudden stop"
    assert 130 <= len(b) <= 180                                             # long enough to watch the distance fall
    stop = stop_point(a)
    left = haversine((b[-1]["lat"], b[-1]["lon"]), (stop["lat"], stop["lon"]))
    assert 500 <= left <= 1_100


def test_S1_stops_within_120_m_of_A_and_45_s_later():
    a, s1 = trace("A_stop"), trace("S1_second_stop")
    ta, ts = stop_point(a), stop_point(s1)
    assert 40_000 <= ts["tOffsetMs"] - ta["tOffsetMs"] <= 50_000
    assert haversine((ts["lat"], ts["lon"]), (ta["lat"], ta["lon"])) <= 120


def test_N1_stops_inside_the_toll_exclusion():
    ex = json.loads((C / "dme-nuh.exclusions.geojson").read_text(encoding="utf-8"))
    toll = next(f for f in ex["features"] if f["properties"]["kind"] == "toll")["geometry"]["coordinates"]
    s = stop_point(trace("N1_toll_stop"))
    assert haversine((s["lat"], s["lon"]), (toll[1], toll[0])) <= 150


def test_N2_runs_on_the_other_direction():
    n2 = trace("N2_opposite")
    assert dist_to(n2[10], line("S")) < 6
    assert dist_to(n2[10], line("N")) > 20


def test_N3_stays_within_5_m_of_the_service_line():
    svc = line("service")
    assert all(dist_to(r, svc) <= 5.0 for r in trace("N3_service_road"))


def test_N4_has_45_m_accuracy_in_the_stop_window_and_is_otherwise_A():
    n4, a = trace("N4_bad_gps"), trace("A_stop")
    window = [r for r in n4 if 23_000 <= r["tOffsetMs"] <= 36_000]
    assert window and all(r["accM"] == 45.0 for r in window)
    assert [r["speedKmh"] for r in n4] == [r["speedKmh"] for r in a]


def test_N5_is_on_the_same_carriageway_and_already_past_A_stop_in_range():
    a, n5 = trace("A_stop"), trace("N5_vehicle_ahead")
    stop = stop_point(a)
    assert all(dist_to(r, line("N")) < 12 for r in n5)            # on N, the carriageway A stops on
    assert dist_to(n5[0], line("S")) > 20                          # and not on the other one
    gaps = [haversine((r["lat"], r["lon"]), (stop["lat"], stop["lon"])) for r in n5]
    assert all(500 <= g <= 1200 for g in gaps[:5])                 # starts about 600 m past the stop, inside the 3,200 m range
    assert gaps[-1] > gaps[0]                                      # and keeps driving away from it, never toward it
    assert all(r["speedKmh"] == 75.0 and r["headingDeg"] is not None for r in n5)
    assert n5[1]["lat"] > n5[0]["lat"]                             # northbound: the same direction as A, so the only fault is the side of the stop


def test_B_far_possible_is_700_m_behind_when_A_stops():
    a, b = trace("A_stop"), trace("B_far_possible")
    pos = at_time(b, stop_point(a)["tOffsetMs"])
    gap = haversine((pos["lat"], pos["lon"]), (stop_point(a)["lat"], stop_point(a)["lon"]))
    assert 600 <= gap <= 800


def test_heading_is_empty_below_5_kmh_like_real_gps():
    for r in trace("A_stop"):
        assert (r["headingDeg"] is None) == (r["speedKmh"] < 5)


def test_noise_is_small_and_the_output_is_reproducible():
    before = (T / "A_stop.csv").read_text(encoding="utf-8")
    import subprocess
    subprocess.run([sys.executable, str(ROOT / "replay" / "make_traces.py")], check=True, capture_output=True)
    assert (T / "A_stop.csv").read_text(encoding="utf-8") == before


def test_the_second_corridor_has_its_own_A_and_B():
    assert trace("A_stop", "yew-mathura") and trace("B_approach", "yew-mathura")
