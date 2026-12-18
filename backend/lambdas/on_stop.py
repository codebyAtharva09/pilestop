"""OnStop: a phone says its vehicle stopped suddenly (or a passenger pressed SOS).

IoT rule -> this Lambda. It validates the report (refusal gate), snaps it to the road,
checks the fog gate, then creates or updates an incident. A NEW incident starts one
Step Functions run, which owns the incident from then on.
"""
from __future__ import annotations

import hashlib
from typing import Any, Optional

from kohra import incident as inc_mod
from kohra.fog import fog_armed
from kohra.incident import StopRecord
from kohra.models import Report
from kohra.policy import FOG_NOT_ARMED
from kohra.refusal import MALFORMED_REPORT, ROAD_MATCH_UNCERTAIN, check_report

from .alerting import fog_visibility
from .ports import Context

MAX_TRACE_POINTS = 20


def incident_id_for(road_id: str, stop_time: float, device_id: str) -> str:
    """Deterministic, so a re-delivered IoT message cannot create a second incident."""
    h = hashlib.sha1(f"{road_id}|{int(stop_time)}|{device_id}".encode()).hexdigest()[:10]
    return f"inc-{h}"


def _clean_trace(raw: Any) -> list[dict[str, float]]:
    out: list[dict[str, float]] = []
    if not isinstance(raw, list):
        return out
    for p in raw[-MAX_TRACE_POINTS:]:
        try:
            out.append({"lat": float(p["lat"]), "lon": float(p["lon"]), "t": float(p["t"]),
                        "speed_kmh": float(p.get("speed_kmh", 0.0)),
                        "heading_deg": float(p.get("heading_deg", 0.0))})
        except (KeyError, TypeError, ValueError):
            continue
    return out


def process_stop(ctx: Context, event: dict[str, Any], kind: str = "stop") -> dict[str, Any]:
    now = ctx.now()
    store, th = ctx.store, ctx.th

    def refuse(device_id: str, reason: str, detail: str) -> dict[str, Any]:
        store.put_refusal(device_id, reason, detail, now)
        return {"status": "refused", "reason": reason, "detail": detail}

    try:
        report = Report.from_dict(event)
        stop_time = float(event.get("stop_time", report.fix_time))
    except (ValueError, TypeError) as e:
        return refuse(str(event.get("device_id", "?"))[:64], MALFORMED_REPORT, str(e))

    gate = check_report(report, now, ctx.corridor.network, ctx.corridor.zones, th,
                        check_zones=(kind == "stop"))
    if not gate.ok:
        return refuse(report.device_id, gate.reason, gate.detail)
    match = gate.match

    # SnapToRoads: only now, because a stop is suspected. If the service answers and
    # disagrees with our own carriageway match we refuse; if it is unavailable we go on
    # with our own match and say so.
    trace = _clean_trace(event.get("trace"))
    snap_note: Optional[str] = None
    if trace:
        snapped = ctx.snapper.snap(trace + [{"lat": report.lat, "lon": report.lon, "t": stop_time,
                                             "speed_kmh": report.speed_kmh,
                                             "heading_deg": report.heading_deg or 0.0}])
        if snapped is None:
            snap_note = "snap_unavailable"
        else:
            m2 = ctx.corridor.network.match(snapped[0], snapped[1], report.heading_deg)
            if not m2.ok or m2.road_id != match.road_id:
                return refuse(report.device_id, ROAD_MATCH_UNCERTAIN,
                              "SnapToRoads disagrees with the carriageway match")

    vis = fog_visibility(ctx, match.road_id)
    if not fog_armed(vis, report.fog_drive, th):
        return refuse(report.device_id, FOG_NOT_ARMED, "no fog forecast and Fog Drive not switched on")

    stop = StopRecord(report.device_id, stop_time, match.chainage_m)
    current = next((i for i in store.open_incidents(match.road_id)
                    if inc_mod.can_join(i, match.road_id, stop, th)), None)
    created = current is None
    if created:
        inc = inc_mod.open_incident(incident_id_for(match.road_id, stop_time, report.device_id),
                                    match.road_id, stop, th)
    else:
        inc = inc_mod.add_stop(current, stop, th)
    if kind == "sos":
        inc = inc_mod.add_sos(inc, th)

    if created and not store.put_incident(inc, create=True, extra={"snap": snap_note}):
        # the same message arrived twice: the incident exists, treat this as an update
        existing = store.get_incident(inc.incident_id)
        inc = inc_mod.add_stop(existing, stop, th) if existing else inc
        created = False
        store.put_incident(inc)
    elif not created:
        store.put_incident(inc)
    if created:
        ctx.workflow.start(inc.incident_id)
    return {"status": "incident", "incident_id": inc.incident_id, "level": inc.level,
            "created": created, "snap": snap_note}


def handler(event, _context=None):
    from .aws import build_context
    return process_stop(build_context(), event, event.get("kind", "stop"))
