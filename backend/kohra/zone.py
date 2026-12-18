"""The upstream alert zone: a strip of road behind the stop, as a polygon.

The dashboard draws it on the map so judges can see who is inside the zone. It is NOT
used for targeting and no Amazon Location geofence is created: geofence evaluation is
charged per position update, which is the cost trap at 1 Hz. Targeting uses geohash
Query calls instead (kohra/geohash.py). The ring is closed, counter-clockwise, [lon, lat].
"""
from __future__ import annotations

import math

from .geo import EARTH_RADIUS_M, Polyline, bearing_deg


def _offset(lat: float, lon: float, bearing: float, metres: float) -> tuple[float, float]:
    rad = math.radians(bearing)
    dlat = metres * math.cos(rad) / (math.radians(1) * EARTH_RADIUS_M)
    dlon = metres * math.sin(rad) / (math.radians(1) * EARTH_RADIUS_M * math.cos(math.radians(lat)))
    return lat + dlat, lon + dlon


def _signed_area(ring: list[list[float]]) -> float:
    """Shoelace on [lon, lat]; positive means counter-clockwise."""
    return 0.5 * sum(x1 * y2 - x2 * y1 for (x1, y1), (x2, y2) in zip(ring, ring[1:] + ring[:1]))


def upstream_zone(line: Polyline, tail_chainage_m: float, radius_m: float,
                  half_width_m: float = 60.0, step_m: float = 250.0) -> list[list[float]]:
    """Polygon covering `radius_m` of road behind the stop, `half_width_m` either side."""
    start = max(0.0, tail_chainage_m - radius_m)
    end = max(start + 1.0, tail_chainage_m)
    stations = []
    c = start
    while c < end:
        stations.append(c)
        c += step_m
    stations.append(end)

    left, right = [], []
    for c in stations:
        lat, lon = line.point_at(c)
        lat2, lon2 = line.point_at(min(c + 5.0, line.length_m))
        lat1, lon1 = line.point_at(max(c - 5.0, 0.0))
        b = bearing_deg(lat1, lon1, lat2, lon2)
        la, lo = _offset(lat, lon, b - 90.0, half_width_m)
        ra, ro = _offset(lat, lon, b + 90.0, half_width_m)
        left.append([lo, la])
        right.append([ro, ra])
    ring = left + right[::-1]
    if _signed_area(ring) < 0:
        ring.reverse()
    ring.append(list(ring[0]))
    return [[round(x, 7), round(y, 7)] for x, y in ring]


def point_in_ring(lon: float, lat: float, ring: list[list[float]]) -> bool:
    """Ray casting; the ring may be closed (first == last)."""
    inside = False
    pts = ring[:-1] if ring[0] == ring[-1] else ring
    for (x1, y1), (x2, y2) in zip(pts, pts[1:] + pts[:1]):
        if (y1 > lat) != (y2 > lat) and lon < (x2 - x1) * (lat - y1) / (y2 - y1) + x1:
            inside = not inside
    return inside
