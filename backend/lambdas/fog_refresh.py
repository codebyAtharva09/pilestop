"""FogRefresh: EventBridge schedule -> forecast visibility per road segment -> FogState.

Open-Meteo's hourly `visibility` is a forecast, and the team's research says its skill
for dense fog over the Indo-Gangetic plain is weak. So this only ARMS the gate as a
signal to enter Fog Drive; the driver's manual Fog Drive switch always works too.
If the fetch fails we write nothing: a stale value expires after 3 hours (fail closed).
"""
from __future__ import annotations

import json
import logging
import urllib.request
from datetime import datetime, timezone
from typing import Any, Callable

from kohra.fog import forecast_url, fog_armed, visibility_at

from .ports import Context

log = logging.getLogger(__name__)


def fetch_json(url: str, timeout_s: float = 6.0) -> dict[str, Any]:
    with urllib.request.urlopen(url, timeout=timeout_s) as r:   # noqa: S310 (fixed https host)
        return json.loads(r.read().decode("utf-8"))


def refresh(ctx: Context, fetch: Callable[[str], dict[str, Any]] = fetch_json) -> list[dict[str, Any]]:
    now = ctx.now()
    at = datetime.fromtimestamp(now, tz=timezone.utc)
    written = []
    for seg in ctx.corridor.fog_segments:
        try:
            payload = fetch(forecast_url(seg["lat"], seg["lon"]))
        except Exception as e:  # network, parse, rate limit: keep the old value, which will expire
            log.warning("forecast fetch failed for %s: %s", seg["segment_id"], e)
            continue
        vis = visibility_at(payload, at)
        item = {"segment_id": seg["segment_id"], "visibility_m": vis,
                "armed": fog_armed(vis, False, ctx.th), "updated_at": now, "source": "open-meteo"}
        ctx.store.put_fog(item)
        written.append(item)
    return written


def handler(event, _context=None):
    from .aws import build_context
    return {"segments": len(refresh(build_context()))}
