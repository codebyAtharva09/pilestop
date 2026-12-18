"""The refusal gate. It fails closed: if a report is doubtful, it is ignored.

Every refusal carries a reason. The Lambdas write each one to DynamoDB (Refusals)
and the dashboard shows it, so a missing alert can always be explained.
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Iterable, Optional

from .config import DEFAULTS, Thresholds
from .detect import ExclusionZone, in_exclusion_zone
from .models import Report
from .roads import Match, RoadNetwork

MALFORMED_REPORT = "MALFORMED_REPORT"
GPS_ACCURACY = "GPS_ACCURACY"
STALE_FIX = "STALE_FIX"
EXCLUSION_ZONE = "EXCLUSION_ZONE"
NO_ROAD_MATCH = "NO_ROAD_MATCH"
ROAD_MATCH_UNCERTAIN = "ROAD_MATCH_UNCERTAIN"
POLICY_DENIED = "POLICY_DENIED"
POLICY_UNAVAILABLE = "POLICY_UNAVAILABLE"

ALL_REASONS = (MALFORMED_REPORT, GPS_ACCURACY, STALE_FIX, EXCLUSION_ZONE, NO_ROAD_MATCH,
               ROAD_MATCH_UNCERTAIN, POLICY_DENIED, POLICY_UNAVAILABLE)


@dataclass(frozen=True)
class Gate:
    ok: bool
    reason: Optional[str] = None
    detail: str = ""
    match: Optional[Match] = None   # set when ok: where on which carriageway the report snapped


def check_report(r: Report, now: float, network: RoadNetwork,
                 zones: Iterable[ExclusionZone] = (), th: Thresholds = DEFAULTS,
                 check_zones: bool = False) -> Gate:
    """Gate a position report. Set check_zones=True for stop reports."""
    if r.accuracy_m > th.gps_accuracy_max_m:
        return Gate(False, GPS_ACCURACY, f"accuracy {r.accuracy_m:.0f} m > {th.gps_accuracy_max_m:.0f} m")
    age = now - r.fix_time
    if age > th.fix_max_age_s:
        return Gate(False, STALE_FIX, f"fix is {age:.0f} s old > {th.fix_max_age_s:.0f} s")
    if age < -2.0:
        return Gate(False, STALE_FIX, f"fix is {-age:.0f} s in the future (clock skew)")
    if check_zones:
        z = in_exclusion_zone(r.lat, r.lon, zones)
        if z is not None:
            return Gate(False, EXCLUSION_ZONE, f"inside {z.name}")
    m = network.match(r.lat, r.lon, r.heading_deg)
    if not m.ok:
        return Gate(False, m.reason, "could not place the report on exactly one carriageway")
    return Gate(True, match=m)
