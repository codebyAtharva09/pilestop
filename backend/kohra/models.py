"""The one message shape phones send: a position report."""
from __future__ import annotations

from dataclasses import dataclass
from typing import Any, Mapping, Optional


@dataclass(frozen=True)
class Report:
    device_id: str
    lat: float
    lon: float
    speed_kmh: float
    heading_deg: Optional[float]   # direction of travel; None if the phone does not know
    accuracy_m: float              # horizontal GPS accuracy
    fix_time: float                # epoch seconds of the GPS fix itself (not of sending)
    fog_drive: bool = False        # the driver switched Fog Drive on

    @classmethod
    def from_dict(cls, d: Mapping[str, Any]) -> "Report":
        """Validate an untrusted payload. Raises ValueError with a short reason."""
        try:
            device_id = str(d["device_id"])
            lat, lon = float(d["lat"]), float(d["lon"])
            speed = float(d["speed_kmh"])
            acc = float(d["accuracy_m"])
            fix = float(d["fix_time"])
            heading = d.get("heading_deg")
            heading = None if heading is None else float(heading) % 360.0
        except (KeyError, TypeError) as e:
            raise ValueError(f"missing or bad field: {e}") from e
        if not device_id or len(device_id) > 64:
            raise ValueError("device_id must be 1-64 characters")
        if not (-90 <= lat <= 90 and -180 <= lon <= 180):
            raise ValueError("lat/lon out of range")
        if not (0 <= speed <= 300):
            raise ValueError("speed out of range")
        if acc < 0:
            raise ValueError("accuracy cannot be negative")
        return cls(device_id, lat, lon, speed, heading, acc, fix, bool(d.get("fog_drive", False)))
