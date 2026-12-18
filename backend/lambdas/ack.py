"""Ack: the receiving phone confirms an alert, and we measure the delay.

Timestamps (all epoch milliseconds, phones synced to network time):
  t0  the stopped phone came to rest          (alert item: stop_time_ms)
  t2  the alert was published to the phone    (alert item: sent_ms)
  t3  the receiving phone got it              (ack: received_ms)
  t4  the receiving phone's audio started     (ack: audio_start_ms)
End-to-end is t4 - t0. The timer does NOT start when the backend receives the event,
because that would hide the mobile-network delay on the way up.
Metrics go to CloudWatch through Embedded Metric Format (a JSON log line); the p95 alarm
is defined in the CDK stack.
"""
from __future__ import annotations

import json
from typing import Any

from .ports import Context

NAMESPACE = "Kohra"


def emf(metrics: dict[str, float], now_ms: int) -> str:
    return json.dumps({
        "_aws": {"Timestamp": now_ms,
                 "CloudWatchMetrics": [{"Namespace": NAMESPACE, "Dimensions": [[]],
                                        "Metrics": [{"Name": k, "Unit": "Milliseconds"} for k in metrics]}]},
        **metrics})


def process_ack(ctx: Context, event: dict[str, Any]) -> dict[str, Any]:
    try:
        device_id = str(event["device_id"])
        incident_id = str(event["incident_id"])
        received_ms = int(event["received_ms"])
        audio_ms = int(event["audio_start_ms"])
    except (KeyError, TypeError, ValueError) as e:
        return {"status": "ignored", "reason": f"bad ack: {e}"}
    alert = ctx.store.get_alert(incident_id, device_id)
    if alert is None:
        return {"status": "ignored", "reason": "no such alert"}
    sent, t0 = int(alert["sent_ms"]), int(alert["stop_time_ms"])
    m = {"StopToSentMs": float(sent - t0), "DeliveryMs": float(received_ms - sent),
         "EndToEndMs": float(audio_ms - t0)}
    if any(v < 0 for v in m.values()):
        # a negative number means the clocks disagree: record it, but do not chart it
        ctx.store.update_alert(incident_id, device_id, {"received_ms": received_ms,
                               "audio_start_ms": audio_ms, "clock_skew": True})
        return {"status": "clock_skew", **m}
    ctx.store.update_alert(incident_id, device_id, {"received_ms": received_ms,
                           "audio_start_ms": audio_ms, "stop_to_sent_ms": int(m["StopToSentMs"]),
                           "delivery_ms": int(m["DeliveryMs"]), "end_to_end_ms": int(m["EndToEndMs"])})
    print(emf(m, audio_ms))
    return {"status": "recorded", **m}


def handler(event, _context=None):
    from .aws import build_context
    return process_ack(build_context(), event)
