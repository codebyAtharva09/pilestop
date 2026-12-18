"""The Step Functions incident flow, one run per incident:

  BuildZone -> AlertUpstream -> Wait -> Recheck -+-> CONTINUE -> AlertUpstream (loop)
                                                 +-> PATROL   -> Escalate -> AlertUpstream
                                                 +-> CLOSE    -> Close

POSSIBLE -> CONFIRMED happens in OnStop (a second stop, or SOS); every pass reads the
incident fresh, so a confirmed incident widens the zone on the next AlertUpstream.
The loop is also how vehicles that arrive LATER are warned: each pass queries the
geohash cells behind the stop and alerts anyone new (one alert per vehicle).
"""
from __future__ import annotations

from dataclasses import replace
from typing import Any

from kohra import incident as inc_mod
from kohra import messages
from kohra.policy import PolicyUnavailable
from kohra.refusal import POLICY_DENIED, POLICY_UNAVAILABLE
from kohra.zone import upstream_zone

from .alerting import POSITION_MAX_AGE_S, alert_upstream, zone_cells
from .ports import Context

STATE_SPEED_MAX_AGE_S = 30.0


def build_zone(ctx: Context, incident_id: str) -> dict[str, Any]:
    inc = ctx.store.get_incident(incident_id)
    radius = inc_mod.radius_m(inc, ctx.th)
    line = ctx.corridor.network.carriageways[inc.road_id].polyline
    ring = upstream_zone(line, inc.tail_chainage_m, radius)       # for the dashboard map
    ctx.store.put_incident(inc, extra={"zone": ring, "zone_radius_m": radius})
    return {"incident_id": incident_id, "level": inc.level, "zone_points": len(ring)}


def alert_pass(ctx: Context, incident_id: str) -> dict[str, Any]:
    inc = ctx.store.get_incident(incident_id)
    if inc is None or inc.level == inc_mod.CLOSED:
        return {"incident_id": incident_id, "alerted": 0, "level": "CLOSED"}
    sent = alert_upstream(ctx, inc)
    return {"incident_id": incident_id, "alerted": len(sent), "level": inc.level}


def recheck(ctx: Context, incident_id: str) -> dict[str, Any]:
    inc = ctx.store.get_incident(incident_id)
    now = ctx.now()
    if inc is None or inc.level == inc_mod.CLOSED:
        return {"incident_id": incident_id, "decision": "CLOSE", "reason": "ALREADY_CLOSED"}
    fresh = ctx.store.recent_positions(zone_cells(ctx, inc, around_tail_only=True), now,
                                       STATE_SPEED_MAX_AGE_S)
    speeds = {r.device_id: r.speed_kmh for r in fresh if r.device_id in inc.stopped_devices}
    reason = inc_mod.should_close(inc, speeds, now, ctx.th)
    if reason:
        return {"incident_id": incident_id, "decision": "CLOSE", "reason": reason}
    if inc_mod.patrol_due(inc, now, ctx.th):
        return {"incident_id": incident_id, "decision": "PATROL"}
    return {"incident_id": incident_id, "decision": "CONTINUE"}


def escalate(ctx: Context, incident_id: str) -> dict[str, Any]:
    """Tell highway patrol about a CONFIRMED incident that is still stopped after 2 minutes.

    The recipient is simulated in the demo (an SNS topic): there is no public patrol API.
    """
    inc = ctx.store.get_incident(incident_id)
    now = ctx.now()
    try:
        decision = ctx.policy.check_patrol(incident_id, inc.level)
    except PolicyUnavailable as e:
        ctx.store.put_refusal("patrol", POLICY_UNAVAILABLE, str(e), now, incident_id)
        return {"incident_id": incident_id, "patrol": "unavailable"}
    if not decision.allow:
        ctx.store.put_refusal("patrol", POLICY_DENIED, ",".join(decision.reasons), now, incident_id)
        return {"incident_id": incident_id, "patrol": "denied"}
    cw = ctx.corridor.network.carriageways[inc.road_id]
    msg = messages.patrol(cw.name, inc.tail_chainage_m / 1000.0, cw.towards,
                          len(inc.stopped_devices), max(1, int((now - inc.opened_at) // 60)))
    ctx.publisher.publish_patrol(f"Kohra Alert {inc.incident_id}", msg["text_en"], msg["text_hi"])
    ctx.store.put_incident(replace(inc, patrol_sent=True))
    return {"incident_id": incident_id, "patrol": "sent"}


def close(ctx: Context, incident_id: str, reason: str) -> dict[str, Any]:
    inc = ctx.store.get_incident(incident_id)
    if inc is not None and inc.level != inc_mod.CLOSED:
        ctx.store.put_incident(inc_mod.close(inc, ctx.now(), reason))
    return {"incident_id": incident_id, "closed": True, "reason": reason}


def dispatch(ctx: Context, event: dict[str, Any]) -> dict[str, Any]:
    action, iid = event["action"], event["incident_id"]
    if action == "build_zone":
        return build_zone(ctx, iid)
    if action == "alert":
        return alert_pass(ctx, iid)
    if action == "recheck":
        return recheck(ctx, iid)
    if action == "escalate":
        return escalate(ctx, iid)
    if action == "close":
        return close(ctx, iid, event.get("reason", "UNKNOWN"))
    raise ValueError(f"unknown action {action!r}")


def handler(event, _context=None):
    from .aws import build_context
    return dispatch(build_context(), event)
