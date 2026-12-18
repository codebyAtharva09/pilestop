"""Small geodesy helpers and a polyline with chainage (distance along the road).

Pure standard library so the same code runs on Lambda and in local tests.
Distances are metres, angles are degrees clockwise from north.
"""
from __future__ import annotations

import math
from dataclasses import dataclass
from typing import Sequence

EARTH_RADIUS_M = 6_371_000.0


def haversine_m(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp = p2 - p1
    dl = math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * EARTH_RADIUS_M * math.asin(math.sqrt(a))


def bearing_deg(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dl = math.radians(lon2 - lon1)
    y = math.sin(dl) * math.cos(p2)
    x = math.cos(p1) * math.sin(p2) - math.sin(p1) * math.cos(p2) * math.cos(dl)
    return (math.degrees(math.atan2(y, x)) + 360.0) % 360.0


def angle_diff_deg(a: float, b: float) -> float:
    """Smallest absolute difference between two bearings, 0..180."""
    d = abs(a - b) % 360.0
    return 360.0 - d if d > 180.0 else d


@dataclass(frozen=True)
class Projection:
    chainage_m: float      # distance from the start of the polyline to the snapped point
    offset_m: float        # distance from the query point to the snapped point
    bearing_deg: float     # direction of travel of the segment that was matched
    segment_index: int


class Polyline:
    """An ordered list of (lat, lon) points. Chainage increases in travel direction."""

    def __init__(self, points: Sequence[tuple[float, float]]):
        if len(points) < 2:
            raise ValueError("a polyline needs at least two points")
        self.points = [(float(la), float(lo)) for la, lo in points]
        self._cum = [0.0]
        for (la1, lo1), (la2, lo2) in zip(self.points, self.points[1:]):
            self._cum.append(self._cum[-1] + haversine_m(la1, lo1, la2, lo2))

    @property
    def length_m(self) -> float:
        return self._cum[-1]

    def project(self, lat: float, lon: float) -> Projection:
        """Snap a position to the nearest point on the line."""
        best: Projection | None = None
        for i in range(len(self.points) - 1):
            (la1, lo1), (la2, lo2) = self.points[i], self.points[i + 1]
            # Local flat-earth frame around the segment start: fine at segment scale.
            kx = math.cos(math.radians(la1)) * math.radians(1) * EARTH_RADIUS_M
            ky = math.radians(1) * EARTH_RADIUS_M
            ax, ay = 0.0, 0.0
            bx, by = (lo2 - lo1) * kx, (la2 - la1) * ky
            px, py = (lon - lo1) * kx, (lat - la1) * ky
            seg2 = bx * bx + by * by
            t = 0.0 if seg2 == 0 else max(0.0, min(1.0, ((px - ax) * bx + (py - ay) * by) / seg2))
            cx, cy = ax + t * bx, ay + t * by
            offset = math.hypot(px - cx, py - cy)
            seg_len = self._cum[i + 1] - self._cum[i]
            cand = Projection(
                chainage_m=self._cum[i] + t * seg_len,
                offset_m=offset,
                bearing_deg=bearing_deg(la1, lo1, la2, lo2),
                segment_index=i,
            )
            if best is None or cand.offset_m < best.offset_m:
                best = cand
        assert best is not None
        return best

    def point_at(self, chainage_m: float) -> tuple[float, float]:
        """Inverse of project: the (lat, lon) at a chainage, clamped to the line."""
        c = max(0.0, min(self.length_m, chainage_m))
        for i in range(len(self.points) - 1):
            if c <= self._cum[i + 1]:
                seg = self._cum[i + 1] - self._cum[i]
                t = 0.0 if seg == 0 else (c - self._cum[i]) / seg
                (la1, lo1), (la2, lo2) = self.points[i], self.points[i + 1]
                return la1 + t * (la2 - la1), lo1 + t * (lo2 - lo1)
        return self.points[-1]
