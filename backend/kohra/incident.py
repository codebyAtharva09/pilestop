"""Step 2: incident confirmation, patrol escalation and closing.

Plain functions over immutable records, so the Step Functions Lambdas and the
replay simulator run exactly the same logic and every decision can be replayed.

  POSSIBLE   one sudden stop on the carriageway        -> warn vehicles behind within 1 km
  CONFIRMED  two stops within 200 m and 2 minutes,     -> warn vehicles behind within 3 km;
             or one stop plus an SOS                      patrol if still stopped after 2 min
  CLOSED     stopped vehicles move above 30 km/h,      -> no message; geofence removed
             or 20 minutes pass
"""
from __future__ import annotations

from dataclasses import dataclass, replace
from typing import Mapping, Optional

from .config import DEFAULTS, Thresholds

POSSIBLE = "POSSIBLE"
CONFIRMED = "CONFIRMED"
CLOSED = "CLOSED"

CLOSE_MOVED_ON = "MOVED_ON"
CLOSE_TIMEOUT = "TIMEOUT"


@dataclass(frozen=True)
class StopRecord:
    device_id: str
    t: float            # epoch seconds
    chainage_m: float   # position along the carriageway


@dataclass(frozen=True)
class Incident:
    incident_id: str
    road_id: str
    level: str
    opened_at: float
    stops: tuple[StopRecord, ...]
    sos: bool = False
    patrol_sent: bool = False
    closed_at: Optional[float] = None
    close_reason: Optional[str] = None

    @property
    def tail_chainage_m(self) -> float:
        """The stopped vehicle nearest the approaching traffic (smallest chainage)."""
        return min(s.chainage_m for s in self.stops)

    @property
    def last_stop_at(self) -> float:
        return max(s.t for s in self.stops)

    @property
    def stopped_devices(self) -> tuple[str, ...]:
        return tuple(sorted({s.device_id for s in self.stops}))


def _level(stops: tuple[StopRecord, ...], sos: bool, th: Thresholds) -> str:
    if sos and stops:
        return CONFIRMED
    for i, a in enumerate(stops):
        for b in stops[i + 1:]:
            if (a.device_id != b.device_id
                    and abs(a.chainage_m - b.chainage_m) <= th.confirm_distance_m
                    and abs(a.t - b.t) <= th.confirm_window_s):
                return CONFIRMED
    return POSSIBLE


def open_incident(incident_id: str, road_id: str, stop: StopRecord,
                  th: Thresholds = DEFAULTS) -> Incident:
    stops = (stop,)
    return Incident(incident_id, road_id, _level(stops, False, th), stop.t, stops)


def can_join(inc: Incident, road_id: str, stop: StopRecord, th: Thresholds = DEFAULTS) -> bool:
    """Does this new stop belong to an already open incident?"""
    if inc.level == CLOSED or inc.road_id != road_id:
        return False
    if stop.t - inc.last_stop_at > th.close_after_s:
        return False
    return any(abs(s.chainage_m - stop.chainage_m) <= th.confirm_distance_m for s in inc.stops)


def add_stop(inc: Incident, stop: StopRecord, th: Thresholds = DEFAULTS) -> Incident:
    # a device re-reporting its own stop replaces the earlier record instead of adding a second one
    stops = tuple(s for s in inc.stops if s.device_id != stop.device_id) + (stop,)
    level = inc.level if inc.level == CONFIRMED else _level(stops, inc.sos, th)
    return replace(inc, stops=stops, level=level)


def add_sos(inc: Incident, th: Thresholds = DEFAULTS) -> Incident:
    return replace(inc, sos=True, level=CONFIRMED if inc.level != CLOSED else CLOSED)


def radius_m(inc: Incident, th: Thresholds = DEFAULTS) -> float:
    return th.confirmed_radius_m if inc.level == CONFIRMED else th.possible_radius_m


def patrol_due(inc: Incident, now: float, th: Thresholds = DEFAULTS) -> bool:
    return (inc.level == CONFIRMED and not inc.patrol_sent
            and now - inc.opened_at >= th.patrol_after_s)


def should_close(inc: Incident, latest_speeds_kmh: Mapping[str, float], now: float,
                 th: Thresholds = DEFAULTS) -> Optional[str]:
    """Return a close reason, or None to keep the incident open.

    Moved-on needs a fresh speed from EVERY stopped device: silence is not evidence
    that traffic is moving, so a missing device keeps the incident open until timeout.
    """
    if inc.level == CLOSED:
        return None
    if all(latest_speeds_kmh.get(d, -1.0) > th.close_speed_kmh for d in inc.stopped_devices):
        return CLOSE_MOVED_ON
    if now - inc.opened_at >= th.close_after_s:
        return CLOSE_TIMEOUT
    return None


def close(inc: Incident, now: float, reason: str) -> Incident:
    return replace(inc, level=CLOSED, closed_at=now, close_reason=reason)
