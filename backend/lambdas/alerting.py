"""Alerting: pick the vehicles behind a stop and warn each one exactly once.

Used by the Step Functions incident flow (which re-checks every few seconds, so
vehicles that arrive later are warned too). Every refusal is recorded with its reason.
"""
from __future__ import annotations

import logging
from typing import Any, Iterable, Optional

from kohra import messages
from kohra.fog import fog_armed
from kohra.geohash import cells_for_stretch
from kohra.incident import Incident
from kohra.models import Report
from kohra.policy import AlertContext, PolicyUnavailable
from kohra.refusal import (GPS_ACCURACY, NO_ROAD_MATCH, POLICY_DENIED, POLICY_UNAVAILABLE,
                           ROAD_MATCH_UNCERTAIN, STALE_FIX)
from kohra.targeting import Skip, Target, assess_vehicle

from .ports import Context

log = logging.getLogger(__name__)

# Only these skip reasons are refusals worth logging. "not behind it", "other carriageway",
# "too far" are normal selection, not refusals, and would flood the log at 1 Hz.
GATE_REASONS = {GPS_ACCURACY, STALE_FIX, NO_ROAD_MATCH, ROAD_MATCH_UNCERTAIN}
FOG_STATE_MAX_AGE_S = 3 * 3600
POSITION_MAX_AGE_S = 15.0


def fog_visibility(ctx: Context, road_id: str) -> Optional[float]:
    """Forecast visibility for the road's segment; unknown if missing or stale (fail closed)."""
    seg = ctx.corridor.road_segment.get(road_id)
    item = ctx.store.get_fog(seg) if seg else None
    if not item or ctx.now() - float(item.get("updated_at", 0)) > FOG_STATE_MAX_AGE_S:
        return None
    v = item.get("visibility_m")
    return None if v is None else float(v)


def zone_cells(ctx: Context, inc: Incident, around_tail_only: bool = False) -> list[str]:
    line = ctx.corridor.network.carriageways[inc.road_id].polyline
    tail = inc.tail_chainage_m
    if around_tail_only:
        return cells_for_stretch(line, tail - 200, tail + 200)
    return cells_for_stretch(line, tail - ctx.th.confirmed_radius_m, tail)


def stop_time_ms(inc: Incident) -> int:
    return int(min(s.t for s in inc.stops) * 1000)


def alert_vehicles(ctx: Context, inc: Incident, reports: Iterable[Report]) -> list[dict[str, Any]]:
    now = ctx.now()
    already = ctx.store.alerted_devices(inc.incident_id)
    vis = fog_visibility(ctx, inc.road_id)
    sent: list[dict[str, Any]] = []
    for rep in reports:
        r = assess_vehicle(inc, rep, ctx.corridor.network, now, already, ctx.th)
        if isinstance(r, Skip):
            if r.reason in GATE_REASONS:
                ctx.store.put_refusal(rep.device_id, r.reason, r.detail, now, inc.incident_id)
            continue
        assert isinstance(r, Target)
        actx = AlertContext(fog_armed=fog_armed(vis, False, ctx.th), fog_drive_on=rep.fog_drive,
                            same_carriageway=True, upstream=True, already_alerted=False)
        try:
            decision = ctx.policy.check_alert(rep.device_id, actx)
        except PolicyUnavailable as e:
            log.error("PolicyUnavailable: %s", e)        # alarmed in CloudWatch; nothing is sent
            ctx.store.put_refusal(rep.device_id, POLICY_UNAVAILABLE, str(e), now, inc.incident_id)
            continue
        if not decision.allow:
            ctx.store.put_refusal(rep.device_id, POLICY_DENIED, ",".join(decision.reasons), now,
                                  inc.incident_id)
            continue
        msg = messages.alert(r.distance_m, inc.level)
        sent_ms = int(ctx.now() * 1000)
        item = {"incident_id": inc.incident_id, "device_id": rep.device_id,
                "distance_m": round(r.distance_m), "level": inc.level, "clip": msg["clip"],
                "sent_ms": sent_ms, "stop_time_ms": stop_time_ms(inc), "policy": "ALLOW"}
        if not ctx.store.try_put_alert(item):            # exactly one alert per vehicle per incident
            continue
        ctx.publisher.publish_alert(rep.device_id, {
            "incident_id": inc.incident_id, "distance_m": msg["distance_m"], "clip": msg["clip"],
            "level": inc.level, "text_hi": msg["text_hi"], "stop_time_ms": item["stop_time_ms"],
            "sent_ms": sent_ms})
        already = already | {rep.device_id}
        sent.append(item)
    return sent


def alert_upstream(ctx: Context, inc: Incident) -> list[dict[str, Any]]:
    """Find every fresh vehicle in the cells behind the stop and warn the ones that qualify."""
    reports = ctx.store.recent_positions(zone_cells(ctx, inc), ctx.now(), POSITION_MAX_AGE_S)
    return alert_vehicles(ctx, inc, reports)
