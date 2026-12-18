"""The fog gate: the system stays silent in clear weather.

Armed only when the visibility forecast for the road segment is below the threshold
(starting value 1,000 m), or when the driver has switched Fog Drive on. If the
forecast is unknown the gate is NOT armed by it (fail closed); Fog Drive still works.
"""
from __future__ import annotations

from datetime import datetime, timedelta, timezone
from typing import Any, Mapping, Optional

from .config import DEFAULTS, Thresholds

OPEN_METEO_URL = "https://api.open-meteo.com/v1/forecast"


def forecast_url(lat: float, lon: float, days: int = 2) -> str:
    """Hourly visibility in metres, in GMT so timestamps are unambiguous."""
    return (f"{OPEN_METEO_URL}?latitude={lat:.4f}&longitude={lon:.4f}"
            f"&hourly=visibility&timezone=GMT&forecast_days={days}")


def visibility_at(payload: Mapping[str, Any], at: datetime) -> Optional[float]:
    """Forecast visibility (m) for the hour that contains `at`, or None if unknown."""
    try:
        times = payload["hourly"]["time"]
        values = payload["hourly"]["visibility"]
    except (KeyError, TypeError):
        return None
    if at.tzinfo is None:
        at = at.replace(tzinfo=timezone.utc)
    at = at.astimezone(timezone.utc)
    best: Optional[float] = None
    for stamp, v in zip(times, values):
        try:
            slot = datetime.fromisoformat(stamp).replace(tzinfo=timezone.utc)
        except ValueError:
            continue
        if slot <= at < slot + timedelta(hours=1):
            best = None if v is None else float(v)
            break
    return best


def fog_armed(visibility_m: Optional[float], fog_drive_on: bool,
              th: Thresholds = DEFAULTS) -> bool:
    if fog_drive_on:
        return True
    return visibility_m is not None and visibility_m < th.fog_visibility_m
