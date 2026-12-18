"""Step 3: targeting. Only the vehicles BEHIND the stop get an alert.

A vehicle is a target only if it is on the same carriageway (so same road and same
direction), upstream of the stopped vehicle nearest the oncoming traffic, within the
incident's radius, and still moving faster than 20 km/h. Everything else is skipped
with a reason, so the dashboard can show who was NOT alerted and why.
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Collection, Iterable, Optional

from .config import DEFAULTS, Thresholds
from .incident import Incident, radius_m
from .models import Report
from .refusal import check_report
from .roads import RoadNetwork

# Selection reasons (not refusals: the report was fine, the vehicle is just not a target)
NOT_SAME_CARRIAGEWAY = "NOT_SAME_CARRIAGEWAY"
NOT_UPSTREAM = "NOT_UPSTREAM"
OUT_OF_RADIUS = "OUT_OF_RADIUS"
TOO_SLOW = "TOO_SLOW"
ALREADY_ALERTED = "ALREADY_ALERTED"
IS_STOPPED_VEHICLE = "IS_STOPPED_VEHICLE"


@dataclass(frozen=True)
class Target:
    device_id: str
    distance_m: float     # along the road, from the vehicle to the tail of the stop
    chainage_m: float


@dataclass(frozen=True)
class Skip:
    device_id: str
    reason: str
    detail: str = ""


def effective_radius_m(inc: Incident, speed_kmh: float, th: Thresholds = DEFAULTS) -> float:
    """How far behind the stop a vehicle is still warned.

    Not a rigid radius: the incident's radius (1 km possible, 3 km confirmed) is
    stretched so a fast vehicle gets at least `lead_time_s` of warning, up to the
    confirmed radius. At 90 km/h and 60 s that is 1.5 km even for a POSSIBLE incident.
    """
    return min(th.confirmed_radius_m, max(radius_m(inc, th), speed_kmh / 3.6 * th.lead_time_s))


def assess_vehicle(inc: Incident, v: Report, network: RoadNetwork, now: float,
                   already_alerted: Collection[str] = (),
                   th: Thresholds = DEFAULTS) -> Target | Skip:
    if v.device_id in inc.stopped_devices:
        return Skip(v.device_id, IS_STOPPED_VEHICLE)
    gate = check_report(v, now, network, th=th)          # refusal gate first: fail closed
    if not gate.ok:
        return Skip(v.device_id, gate.reason, gate.detail)
    m = gate.match
    if m.road_id != inc.road_id:
        return Skip(v.device_id, NOT_SAME_CARRIAGEWAY, f"on {m.road_id}, incident on {inc.road_id}")
    distance = inc.tail_chainage_m - m.chainage_m
    if distance <= 0:
        return Skip(v.device_id, NOT_UPSTREAM, "already past the stopped vehicle")
    if distance > effective_radius_m(inc, v.speed_kmh, th):
        return Skip(v.device_id, OUT_OF_RADIUS, f"{distance:.0f} m behind")
    if v.speed_kmh <= th.target_min_speed_kmh:
        return Skip(v.device_id, TOO_SLOW, f"{v.speed_kmh:.0f} km/h")
    if v.device_id in already_alerted:
        return Skip(v.device_id, ALREADY_ALERTED)         # one alert per vehicle per incident
    return Target(v.device_id, distance, m.chainage_m)


def select_targets(inc: Incident, vehicles: Iterable[Report], network: RoadNetwork, now: float,
                   already_alerted: Collection[str] = (),
                   th: Thresholds = DEFAULTS) -> tuple[list[Target], list[Skip]]:
    targets: list[Target] = []
    skips: list[Skip] = []
    for v in vehicles:
        r = assess_vehicle(inc, v, network, now, already_alerted, th)
        (targets if isinstance(r, Target) else skips).append(r)
    targets.sort(key=lambda t: t.distance_m)
    return targets, skips
