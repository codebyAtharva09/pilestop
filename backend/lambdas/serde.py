"""Converting between our records and DynamoDB items (which use Decimal, not float)."""
from __future__ import annotations

from decimal import Decimal
from typing import Any, Optional

from kohra.incident import CLOSED, Incident, StopRecord
from kohra.models import Report


def to_ddb(v: Any) -> Any:
    if isinstance(v, bool) or v is None:
        return v
    if isinstance(v, float):
        return Decimal(repr(v))
    if isinstance(v, dict):
        return {k: to_ddb(x) for k, x in v.items() if x is not None}
    if isinstance(v, (list, tuple)):
        return [to_ddb(x) for x in v]
    if isinstance(v, set):
        return [to_ddb(x) for x in sorted(v)]
    return v


def from_ddb(v: Any) -> Any:
    if isinstance(v, Decimal):
        return int(v) if v == v.to_integral_value() else float(v)
    if isinstance(v, dict):
        return {k: from_ddb(x) for k, x in v.items()}
    if isinstance(v, list):
        return [from_ddb(x) for x in v]
    return v


def incident_to_item(inc: Incident) -> dict[str, Any]:
    return to_ddb({
        "incident_id": inc.incident_id, "road_id": inc.road_id, "level": inc.level,
        "status": "CLOSED" if inc.level == CLOSED else "OPEN",
        "opened_at": inc.opened_at,
        "stops": [{"device_id": s.device_id, "t": s.t, "chainage_m": s.chainage_m} for s in inc.stops],
        "sos": inc.sos, "patrol_sent": inc.patrol_sent,
        "closed_at": inc.closed_at, "close_reason": inc.close_reason,
        "tail_chainage_m": inc.tail_chainage_m,
    })


def incident_from_item(item: dict[str, Any]) -> Incident:
    d = from_ddb(item)
    return Incident(
        incident_id=d["incident_id"], road_id=d["road_id"], level=d["level"],
        opened_at=float(d["opened_at"]),
        stops=tuple(StopRecord(s["device_id"], float(s["t"]), float(s["chainage_m"])) for s in d["stops"]),
        sos=bool(d.get("sos", False)), patrol_sent=bool(d.get("patrol_sent", False)),
        closed_at=d.get("closed_at"), close_reason=d.get("close_reason"))


def position_to_item(r: Report, cell: str, now: float, ttl_s: float = 120.0) -> dict[str, Any]:
    """A Positions row: partition = geohash cell, sort = device. Expires by TTL."""
    return to_ddb({"cell": cell, "device_id": r.device_id, "lat": r.lat, "lon": r.lon,
                   "speed_kmh": r.speed_kmh, "heading_deg": r.heading_deg,
                   "accuracy_m": r.accuracy_m, "fix_time": r.fix_time, "fog_drive": r.fog_drive,
                   "expires_at": int(now + ttl_s)})


def report_from_item(item: dict[str, Any]) -> Optional[Report]:
    """A Positions row back into a Report; None if it is malformed (never guess)."""
    try:
        return Report.from_dict(from_ddb(item))
    except ValueError:
        return None
