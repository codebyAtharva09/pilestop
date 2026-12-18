"""Geohash cells for the Positions table.

The table is keyed by geohash cell (partition) and device id (sort), so finding the
vehicles near a stop is a handful of cheap Query calls on a few cells, never a Scan,
and never a per-position charge from Amazon Location tracker/geofence pricing.
Precision 5 is a cell of about 4.9 km x 4.9 km.
"""
from __future__ import annotations

from .geo import Polyline

_B32 = "0123456789bcdefghjkmnpqrstuvwxyz"
PRECISION = 5


def encode(lat: float, lon: float, precision: int = PRECISION) -> str:
    lat_lo, lat_hi, lon_lo, lon_hi = -90.0, 90.0, -180.0, 180.0
    out, bits, ch, even = [], 0, 0, True
    while len(out) < precision:
        if even:
            mid = (lon_lo + lon_hi) / 2
            if lon >= mid:
                ch = (ch << 1) | 1
                lon_lo = mid
            else:
                ch <<= 1
                lon_hi = mid
        else:
            mid = (lat_lo + lat_hi) / 2
            if lat >= mid:
                ch = (ch << 1) | 1
                lat_lo = mid
            else:
                ch <<= 1
                lat_hi = mid
        even = not even
        bits += 1
        if bits == 5:
            out.append(_B32[ch])
            bits, ch = 0, 0
    return "".join(out)


def decode_bbox(cell: str) -> tuple[float, float, float, float]:
    """(lat_min, lat_max, lon_min, lon_max)"""
    lat_lo, lat_hi, lon_lo, lon_hi = -90.0, 90.0, -180.0, 180.0
    even = True
    for c in cell:
        v = _B32.index(c)
        for shift in (4, 3, 2, 1, 0):
            bit = (v >> shift) & 1
            if even:
                mid = (lon_lo + lon_hi) / 2
                lon_lo, lon_hi = (mid, lon_hi) if bit else (lon_lo, mid)
            else:
                mid = (lat_lo + lat_hi) / 2
                lat_lo, lat_hi = (mid, lat_hi) if bit else (lat_lo, mid)
            even = not even
    return lat_lo, lat_hi, lon_lo, lon_hi


def neighbors(cell: str) -> list[str]:
    la0, la1, lo0, lo1 = decode_bbox(cell)
    dlat, dlon = la1 - la0, lo1 - lo0
    clat, clon = (la0 + la1) / 2, (lo0 + lo1) / 2
    out = []
    for i in (-1, 0, 1):
        for j in (-1, 0, 1):
            if i == 0 and j == 0:
                continue
            lat = max(-89.999999, min(89.999999, clat + i * dlat))
            lon = ((clon + j * dlon + 180.0) % 360.0) - 180.0
            out.append(encode(lat, lon, len(cell)))
    return out


def cells_for_stretch(line: Polyline, from_chainage_m: float, to_chainage_m: float,
                      precision: int = PRECISION, step_m: float = 500.0) -> list[str]:
    """Every cell (with its neighbours) that a stretch of road touches, sorted."""
    lo, hi = sorted((max(0.0, from_chainage_m), min(line.length_m, to_chainage_m)))
    cells: set[str] = set()
    c = lo
    while True:
        lat, lon = line.point_at(c)
        cell = encode(lat, lon, precision)
        cells.add(cell)
        cells.update(neighbors(cell))
        if c >= hi:
            break
        c = min(hi, c + step_m)
    return sorted(cells)
