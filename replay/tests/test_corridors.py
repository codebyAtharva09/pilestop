import json
import math
import sys
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "replay"))
from build_corridors import haversine  # noqa: E402

IDS = ["dme-nuh", "yew-mathura"]
DATA = ROOT / "data" / "corridors"


def load(cid):
    return json.loads((DATA / f"{cid}.geojson").read_text(encoding="utf-8"))


def lines(cid):
    return [f for f in load(cid)["features"] if f["geometry"]["type"] == "LineString" and f["properties"].get("dir")]


@pytest.mark.parametrize("cid", IDS)
def test_exactly_one_N_and_one_S_line(cid):
    assert sorted(f["properties"]["dir"] for f in lines(cid)) == ["N", "S"]


@pytest.mark.parametrize("cid", IDS)
def test_chainage_starts_at_zero_and_only_increases(cid):
    for f in lines(cid):
        ch = f["properties"]["chainageM"]
        assert ch[0] == 0
        assert len(ch) == len(f["geometry"]["coordinates"])
        assert all(b > a for a, b in zip(ch, ch[1:]))


@pytest.mark.parametrize("cid", IDS)
def test_vertices_are_10_m_plus_or_minus_1_apart(cid):
    for f in lines(cid):
        pts = f["geometry"]["coordinates"]
        gaps = [haversine((a[1], a[0]), (b[1], b[0])) for a, b in zip(pts, pts[1:])]
        assert all(9.0 <= g <= 11.0 for g in gaps), (min(gaps), max(gaps))


@pytest.mark.parametrize("cid", IDS)
def test_each_line_is_between_9_and_11_km(cid):
    for f in lines(cid):
        assert 9_000 <= f["properties"]["chainageM"][-1] <= 11_000


def test_the_dme_nuh_exclusions_have_at_least_one_toll():
    ex = json.loads((DATA / "dme-nuh.exclusions.geojson").read_text(encoding="utf-8"))
    assert any(f["properties"]["kind"] == "toll" for f in ex["features"])
    assert all(f["geometry"]["type"] == "Point" for f in ex["features"])


@pytest.mark.parametrize("cid", IDS)
def test_service_road_is_marked_and_runs_8_m_from_the_southbound_line(cid):
    svc = [f for f in load(cid)["features"] if f["properties"].get("kind") == "service"]
    assert len(svc) == 1
    south = next(f for f in lines(cid) if f["properties"]["dir"] == "S")["geometry"]["coordinates"]
    mid = svc[0]["geometry"]["coordinates"][len(svc[0]["geometry"]["coordinates"]) // 2]
    d = min(haversine((mid[1], mid[0]), (p[1], p[0])) for p in south)
    assert 6.0 <= d <= 9.0


@pytest.mark.parametrize("cid", IDS)
def test_the_two_carriageways_are_real_roads_between_15_and_100_m_apart_and_credit_openstreetmap(cid):
    n = next(f for f in lines(cid) if f["properties"]["dir"] == "N")["geometry"]["coordinates"]
    s = next(f for f in lines(cid) if f["properties"]["dir"] == "S")["geometry"]["coordinates"]
    mid = n[len(n) // 2]
    d = min(haversine((mid[1], mid[0]), (p[1], p[0])) for p in s)
    assert 15 <= d <= 100                                   # two separate carriageways, as on the ground (the gate is 12 m)
    src = load(cid)["properties"]["source"]
    assert src.startswith("OpenStreetMap contributors (ODbL)") and "synthetic placeholders" in src     # credit, and say what is not real


def test_the_two_corridors_are_different_places():
    a = lines("dme-nuh")[0]["geometry"]["coordinates"][0]
    b = lines("yew-mathura")[0]["geometry"]["coordinates"][0]
    assert haversine((a[1], a[0]), (b[1], b[0])) > 50_000
