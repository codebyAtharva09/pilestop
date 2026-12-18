"""The policy gate. The source of truth is policy/kohra.cedar, evaluated by Amazon
Verified Permissions. This module:

  * builds the request context for it (`avp_context`),
  * calls it and FAILS CLOSED if it cannot (`AvpPolicy`),
  * carries a plain-Python mirror of the same rules (`decide_alert`, `decide_patrol`)
    used by the replay simulator and local tests. tests/test_policy.py checks the
    mirror against the real Cedar engine so the two cannot drift apart.
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Any

from .incident import CONFIRMED

FOG_NOT_ARMED = "FOG_NOT_ARMED"
NOT_SAME_CARRIAGEWAY = "NOT_SAME_CARRIAGEWAY"
NOT_UPSTREAM = "NOT_UPSTREAM"
ALREADY_ALERTED = "ALREADY_ALERTED"
LEVEL_NOT_CONFIRMED = "LEVEL_NOT_CONFIRMED"

PRINCIPAL = ("Kohra::Service", "alert-service")


class PolicyUnavailable(Exception):
    """The policy service could not be reached or answered badly: send nothing."""


@dataclass(frozen=True)
class AlertContext:
    fog_armed: bool
    fog_drive_on: bool
    same_carriageway: bool
    upstream: bool
    already_alerted: bool


@dataclass(frozen=True)
class PolicyDecision:
    allow: bool
    reasons: tuple[str, ...] = ()


def decide_alert(c: AlertContext) -> PolicyDecision:
    reasons = []
    if not (c.fog_armed or c.fog_drive_on):
        reasons.append(FOG_NOT_ARMED)
    if not c.same_carriageway:
        reasons.append(NOT_SAME_CARRIAGEWAY)
    if not c.upstream:
        reasons.append(NOT_UPSTREAM)
    if c.already_alerted:
        reasons.append(ALREADY_ALERTED)
    return PolicyDecision(not reasons, tuple(reasons))


def decide_patrol(incident_level: str) -> PolicyDecision:
    ok = incident_level == CONFIRMED
    return PolicyDecision(ok, () if ok else (LEVEL_NOT_CONFIRMED,))


def cedar_alert_context(c: AlertContext) -> dict[str, Any]:
    return {"fogArmed": c.fog_armed, "fogDriveOn": c.fog_drive_on,
            "sameCarriageway": c.same_carriageway, "upstream": c.upstream,
            "alreadyAlerted": c.already_alerted}


def avp_context(plain: dict[str, Any]) -> dict[str, Any]:
    """Wrap a plain context in the typed map the Verified Permissions API expects."""
    out = {}
    for k, v in plain.items():
        out[k] = {"boolean": v} if isinstance(v, bool) else {"string": str(v)}
    return {"contextMap": out}


class AvpPolicy:
    """Calls Amazon Verified Permissions. `client` is a boto3 'verifiedpermissions' client."""

    def __init__(self, client, policy_store_id: str):
        self._client = client
        self._store = policy_store_id

    def _ask(self, action_id: str, resource: tuple[str, str], plain_ctx: dict[str, Any]) -> bool:
        try:
            resp = self._client.is_authorized(
                policyStoreId=self._store,
                principal={"entityType": PRINCIPAL[0], "entityId": PRINCIPAL[1]},
                action={"actionType": "Kohra::Action", "actionId": action_id},
                resource={"entityType": resource[0], "entityId": resource[1]},
                context=avp_context(plain_ctx),
            )
            decision = resp["decision"]
        except Exception as e:  # network, throttling, permissions, bad response: all fail closed
            raise PolicyUnavailable(str(e)) from e
        if decision not in ("ALLOW", "DENY"):
            raise PolicyUnavailable(f"unexpected decision {decision!r}")
        return decision == "ALLOW"

    def check_alert(self, device_id: str, c: AlertContext) -> PolicyDecision:
        if self._ask("SendAlert", ("Kohra::Device", device_id), cedar_alert_context(c)):
            return PolicyDecision(True)
        # Cedar says only allow/deny; the Python mirror explains why, for the refusal log.
        why = decide_alert(c).reasons or ("POLICY_DENIED",)
        return PolicyDecision(False, why)

    def check_patrol(self, incident_id: str, incident_level: str) -> PolicyDecision:
        if self._ask("SendPatrolMessage", ("Kohra::Incident", incident_id),
                     {"incidentLevel": incident_level}):
            return PolicyDecision(True)
        return PolicyDecision(False, decide_patrol(incident_level).reasons or ("POLICY_DENIED",))
