"""Dashboard API (API Gateway HTTP API, read-only). Demo only: it is unauthenticated, so
it returns anonymous device ids and no names or phone numbers."""
from __future__ import annotations

import json
from decimal import Decimal
from typing import Any

from kohra.stats import latency_summary

from .ports import Context
from .serde import from_ddb

HEADERS = {"content-type": "application/json", "access-control-allow-origin": "*",
           "cache-control": "no-store"}


def _json(obj: Any, status: int = 200) -> dict[str, Any]:
    def default(o):
        if isinstance(o, Decimal):
            return float(o)
        raise TypeError(type(o))
    return {"statusCode": status, "headers": HEADERS, "body": json.dumps(obj, default=default)}


def route(ctx: Context, path: str) -> dict[str, Any]:
    path = path.rstrip("/") or "/"
    store = ctx.store
    if path == "/incidents":
        return _json({"incidents": from_ddb(store.list_items("incidents", 50))})
    if path == "/alerts":
        return _json({"alerts": from_ddb(store.list_items("alerts", 200))})
    if path == "/refusals":
        items = from_ddb(store.list_items("refusals", 200))
        counts: dict[str, int] = {}
        for i in items:
            counts[i["reason"]] = counts.get(i["reason"], 0) + 1
        return _json({"refusals": items, "counts": counts})
    if path == "/fog":
        return _json({"fog": from_ddb(store.list_items("fog", 20))})
    if path == "/latency":
        alerts = from_ddb(store.list_items("alerts", 500))
        done = [a for a in alerts if "end_to_end_ms" in a and not a.get("clock_skew")]
        return _json({
            "end_to_end": latency_summary(a["end_to_end_ms"] for a in done),
            "delivery": latency_summary(a["delivery_ms"] for a in done),
            "stop_to_sent": latency_summary(a["stop_to_sent_ms"] for a in done),
            "note": "t0 = stopped phone at rest, t4 = receiving phone's audio starts; "
                    "measured on real phones, not simulated."})
    if path == "/health":
        return _json({"ok": True})
    return _json({"error": "not found"}, 404)


def handler(event, _context=None):
    from .aws import build_context
    return route(build_context(), event.get("rawPath", "/"))
