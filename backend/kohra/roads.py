"""Road network: one polyline per carriageway, in the direction of travel.

An expressway is two carriageways. Each is its own road id, so "same road" already
means "same carriageway and same direction". Chainage on a carriageway increases in
the direction of travel, so a vehicle BEHIND a stop has a smaller chainage.
"""
from __future__ import annotations

import json
from dataclasses import dataclass
from pathlib import Path
from typing import Optional

from .config import DEFAULTS, Thresholds
from .detect import ExclusionZone
from .geo import Polyline, angle_diff_deg

NO_ROAD_MATCH = "NO_ROAD_MATCH"
ROAD_MATCH_UNCERTAIN = "ROAD_MATCH_UNCERTAIN"


@dataclass(frozen=True)
class Carriageway:
    road_id: str
    name: str
    polyline: Polyline
    towards: str = ""      # where this carriageway leads, e.g. "Agra"; used in patrol messages


@dataclass(frozen=True)
class Match:
    ok: bool
    road_id: Optional[str] = None
    chainage_m: Optional[float] = None
    offset_m: Optional[float] = None
    reason: Optional[str] = None       # NO_ROAD_MATCH or ROAD_MATCH_UNCERTAIN when not ok


class RoadNetwork:
    def __init__(self, carriageways: list[Carriageway], th: Thresholds = DEFAULTS):
        self.th = th
        self.carriageways = {c.road_id: c for c in carriageways}

    def match(self, lat: float, lon: float, heading_deg: Optional[float]) -> Match:
        """Snap a position to one carriageway, or refuse (fail closed) if unsure."""
        th = self.th
        near = []
        for c in self.carriageways.values():
            p = c.polyline.project(lat, lon)
            if p.offset_m <= th.snap_max_offset_m:
                near.append((c, p))
        if not near:
            return Match(False, reason=NO_ROAD_MATCH)
        if heading_deg is None:
            return Match(False, reason=ROAD_MATCH_UNCERTAIN)  # cannot tell which way it was going

        agree = [(c, p) for c, p in near
                 if angle_diff_deg(p.bearing_deg, heading_deg) <= th.heading_tolerance_deg]
        if not agree:
            return Match(False, reason=ROAD_MATCH_UNCERTAIN)  # on a road, but not along it
        agree.sort(key=lambda cp: cp[1].offset_m)
        if len(agree) > 1 and agree[1][1].offset_m - agree[0][1].offset_m < th.snap_ambiguity_margin_m:
            return Match(False, reason=ROAD_MATCH_UNCERTAIN)  # parallel road too close to call
        c, p = agree[0]
        return Match(True, c.road_id, p.chainage_m, p.offset_m)


def load_corridor(path: str | Path, th: Thresholds = DEFAULTS) -> tuple[RoadNetwork, list[ExclusionZone]]:
    """Load a corridor file: {"roads": [...], "exclusion_zones": [...]}."""
    data = json.loads(Path(path).read_text(encoding="utf-8"))
    roads = [Carriageway(r["road_id"], r["name"], Polyline([tuple(p) for p in r["points"]]),
                         r.get("towards", ""))
             for r in data["roads"]]
    zones = [ExclusionZone(z["name"], z["lat"], z["lon"], z["radius_m"])
             for z in data.get("exclusion_zones", [])]
    return RoadNetwork(roads, th), zones
