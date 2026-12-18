"""Register: give a phone an anonymous device identity and the right to use MQTT.

POST /register {fleet_code, user_id, consent, adult, vehicle_type?, app_version?}

  * Needs an explicit consent flag and an adult flag (DPDP Act 2023: clear consent for
    location use; the app is not for under-18 users). The consent time is stored.
  * The fleet code stops strangers registering. It is a shared secret for the pilot, not
    real authentication; real auth is a documented limit.
  * The Lambda mints a Cognito developer-authenticated identity for `user_id` (a random
    id the phone generates and keeps) and attaches the IoT policy to it. The phone then
    needs only plain HTTPS calls to Cognito and an MQTT-over-WebSocket client: no AWS SDK
    for Android (its support ended on 1 August 2026).
"""
from __future__ import annotations

import json
import os
import re
from typing import Any, Optional, Protocol

from .ports import Context

USER_ID_RE = re.compile(r"^[A-Za-z0-9-]{8,64}$")
VEHICLE_TYPES = {"car", "bus", "truck", "other"}


class Identities(Protocol):
    def token_for(self, user_id: str) -> tuple[str, str]:
        """(identity_id, open_id_token) for a developer-authenticated user."""


class IotPolicies(Protocol):
    def attach(self, identity_id: str) -> None: ...


def _resp(status: int, body: dict[str, Any]) -> dict[str, Any]:
    return {"statusCode": status, "headers": {"content-type": "application/json"},
            "body": json.dumps(body)}


def register(ctx: Context, identities: Identities, policies: IotPolicies, body: dict[str, Any],
             fleet_code: str, extra_out: Optional[dict[str, Any]] = None) -> dict[str, Any]:
    if body.get("fleet_code") != fleet_code:
        return _resp(403, {"error": "unknown fleet code"})
    if body.get("consent") is not True or body.get("adult") is not True:
        return _resp(400, {"error": "consent and adult confirmation are required"})
    user_id = str(body.get("user_id", ""))
    if not USER_ID_RE.match(user_id):
        return _resp(400, {"error": "user_id must be 8-64 letters, digits or dashes"})
    vehicle = body.get("vehicle_type", "other")
    if vehicle not in VEHICLE_TYPES:
        return _resp(400, {"error": f"vehicle_type must be one of {sorted(VEHICLE_TYPES)}"})
    identity_id, token = identities.token_for(user_id)
    policies.attach(identity_id)
    ctx.store.put_device({"device_id": identity_id, "fleet_id": str(body.get("fleet_id", "pilot"))[:32],
                          "vehicle_type": vehicle, "app_version": str(body.get("app_version", ""))[:16],
                          "consent_time": ctx.now()})
    return _resp(200, {"identity_id": identity_id, "token": token, **(extra_out or {})})


def handler(event, _context=None):
    from .aws import build_context, build_identity_adapters
    try:
        body = json.loads(event.get("body") or "{}")
    except json.JSONDecodeError:
        return _resp(400, {"error": "body must be JSON"})
    identities, policies, extra = build_identity_adapters()
    return register(build_context(), identities, policies, body, os.environ["FLEET_CODE"], extra)
