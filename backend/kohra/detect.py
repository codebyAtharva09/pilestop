"""Step 1: sudden-stop detection.

This is the rule that runs on the phone. The Android app carries the same rule in
Kotlin (android/.../SuddenStopDetector.kt); this Python version is the reference,
is used by the replay simulator, and lets the backend re-check a reported stop.

Starting rule: speed falls from >= 40 km/h to <= 5 km/h within 6 seconds.
The accelerometer peak only raises confidence; it is never required.
"""
from __future__ import annotations

from collections import deque
from dataclasses import dataclass
from typing import Deque, Iterable, Optional

from .config import DEFAULTS, Thresholds
from .geo import haversine_m


@dataclass(frozen=True)
class Sample:
    t: float                       # seconds (any monotonic clock)
    speed_kmh: float
    accuracy_m: float = 5.0
    decel_ms2: Optional[float] = None   # peak deceleration since the previous sample
    lat: Optional[float] = None
    lon: Optional[float] = None
    heading_deg: Optional[float] = None


@dataclass(frozen=True)
class StopEvent:
    t: float
    from_speed_kmh: float
    to_speed_kmh: float
    drop_s: float
    peak_decel_ms2: Optional[float]
    confidence: str                # "HIGH" when the accelerometer agrees, else "NORMAL"
    lat: Optional[float]
    lon: Optional[float]
    heading_deg: Optional[float]   # direction of travel BEFORE the stop (a stopped phone has none)


@dataclass(frozen=True)
class ExclusionZone:
    name: str
    lat: float
    lon: float
    radius_m: float


def in_exclusion_zone(lat: float, lon: float, zones: Iterable[ExclusionZone]) -> Optional[ExclusionZone]:
    """Toll plazas, fuel stations and service areas: stops there are normal."""
    for z in zones:
        if haversine_m(lat, lon, z.lat, z.lon) <= z.radius_m:
            return z
    return None


class SuddenStopDetector:
    def __init__(self, th: Thresholds = DEFAULTS):
        self.th = th
        self._window: Deque[Sample] = deque()
        self._armed = True

    def push(self, s: Sample) -> Optional[StopEvent]:
        th = self.th
        if s.accuracy_m > th.gps_accuracy_max_m:
            return None  # a poor fix tells us nothing; do not let it trigger or re-arm

        self._window.append(s)
        while self._window and s.t - self._window[0].t > th.stop_window_s:
            self._window.popleft()

        if s.speed_kmh >= th.stop_from_speed_kmh:
            self._armed = True  # moving fast again: ready for the next stop
            return None
        if not self._armed or s.speed_kmh > th.stop_to_speed_kmh:
            return None

        fast = [x for x in self._window if x.speed_kmh >= th.stop_from_speed_kmh]
        if not fast:
            return None

        self._armed = False
        peak = max((x.decel_ms2 for x in self._window if x.decel_ms2 is not None), default=None)
        heading = next((x.heading_deg for x in reversed(self._window)
                        if x.heading_deg is not None and x.speed_kmh >= 10.0), None)
        top = max(fast, key=lambda x: x.speed_kmh)
        return StopEvent(
            t=s.t,
            from_speed_kmh=top.speed_kmh,
            to_speed_kmh=s.speed_kmh,
            drop_s=s.t - top.t,
            peak_decel_ms2=peak,
            confidence="HIGH" if peak is not None and peak >= th.decel_peak_ms2 else "NORMAL",
            lat=s.lat,
            lon=s.lon,
            heading_deg=heading,
        )
