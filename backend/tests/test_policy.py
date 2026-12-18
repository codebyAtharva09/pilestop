import itertools
import json
import unittest
from pathlib import Path

from kohra.policy import (ALREADY_ALERTED, FOG_NOT_ARMED, LEVEL_NOT_CONFIRMED, AlertContext,
                          AvpPolicy, PolicyUnavailable, avp_context, cedar_alert_context,
                          decide_alert, decide_patrol)

POLICY_DIR = Path(__file__).resolve().parents[2] / "policy"
GOOD = AlertContext(fog_armed=True, fog_drive_on=False, same_carriageway=True,
                    upstream=True, already_alerted=False)

try:
    import cedarpy
except ImportError:  # the Cedar engine is optional for local runs; CI installs it
    cedarpy = None


class MirrorTests(unittest.TestCase):
    def test_good_context_is_allowed(self):
        self.assertTrue(decide_alert(GOOD).allow)

    def test_fog_drive_alone_arms(self):
        from dataclasses import replace
        ctx = replace(GOOD, fog_armed=False, fog_drive_on=True)
        self.assertTrue(decide_alert(ctx).allow)

    def test_each_rule_denies_with_its_reason(self):
        from dataclasses import replace
        d = decide_alert(replace(GOOD, fog_armed=False))
        self.assertEqual((d.allow, d.reasons), (False, (FOG_NOT_ARMED,)))
        d = decide_alert(replace(GOOD, already_alerted=True))
        self.assertEqual(d.reasons, (ALREADY_ALERTED,))

    def test_patrol_only_for_confirmed(self):
        self.assertTrue(decide_patrol("CONFIRMED").allow)
        for level in ("POSSIBLE", "CLOSED", ""):
            d = decide_patrol(level)
            self.assertEqual((d.allow, d.reasons), (False, (LEVEL_NOT_CONFIRMED,)))

    def test_avp_context_types(self):
        ctx = avp_context({"fogArmed": True, "incidentLevel": "CONFIRMED"})
        self.assertEqual(ctx, {"contextMap": {"fogArmed": {"boolean": True},
                                              "incidentLevel": {"string": "CONFIRMED"}}})


class FakeAvp:
    def __init__(self, decision=None, error=None):
        self.decision, self.error, self.calls = decision, error, []

    def is_authorized(self, **kw):
        self.calls.append(kw)
        if self.error:
            raise self.error
        return {"decision": self.decision}


class AvpClientTests(unittest.TestCase):
    def test_allow(self):
        fake = FakeAvp("ALLOW")
        self.assertTrue(AvpPolicy(fake, "store").check_alert("dev1", GOOD).allow)
        call = fake.calls[0]
        self.assertEqual(call["policyStoreId"], "store")
        self.assertEqual(call["resource"], {"entityType": "Kohra::Device", "entityId": "dev1"})
        self.assertEqual(call["action"]["actionId"], "SendAlert")

    def test_deny_carries_reasons(self):
        from dataclasses import replace
        d = AvpPolicy(FakeAvp("DENY"), "s").check_alert("dev1", replace(GOOD, fog_armed=False))
        self.assertFalse(d.allow)
        self.assertEqual(d.reasons, (FOG_NOT_ARMED,))

    def test_fails_closed_when_service_unreachable(self):
        with self.assertRaises(PolicyUnavailable):
            AvpPolicy(FakeAvp(error=TimeoutError("boom")), "s").check_alert("dev1", GOOD)

    def test_fails_closed_on_garbage_answer(self):
        with self.assertRaises(PolicyUnavailable):
            AvpPolicy(FakeAvp("MAYBE"), "s").check_alert("dev1", GOOD)

    def test_patrol_check(self):
        fake = FakeAvp("DENY")
        d = AvpPolicy(fake, "s").check_patrol("inc1", "POSSIBLE")
        self.assertEqual(d.reasons, (LEVEL_NOT_CONFIRMED,))
        self.assertEqual(fake.calls[0]["resource"]["entityType"], "Kohra::Incident")


@unittest.skipIf(cedarpy is None, "cedarpy not installed")
class CedarParityTests(unittest.TestCase):
    """The Python mirror must agree with the real Cedar engine on every input."""

    @classmethod
    def setUpClass(cls):
        cls.policies = (POLICY_DIR / "kohra.cedar").read_text(encoding="utf-8")
        cls.schema = json.loads((POLICY_DIR / "kohra.cedarschema.json").read_text(encoding="utf-8"))

    def authorize(self, action, resource_type, resource_id, context):
        req = {"principal": 'Kohra::Service::"alert-service"',
               "action": f'Kohra::Action::"{action}"',
               "resource": f'{resource_type}::"{resource_id}"',
               "context": context}
        return cedarpy.is_authorized(req, self.policies, [], schema=self.schema).allowed

    def test_policy_validates_against_schema(self):
        result = cedarpy.validate_policies(self.policies, self.schema)
        self.assertTrue(result.validation_passed, getattr(result, "errors", None))

    def test_alert_decisions_match_for_all_32_combinations(self):
        for combo in itertools.product([False, True], repeat=5):
            ctx = AlertContext(*combo)
            with self.subTest(ctx=ctx):
                cedar = self.authorize("SendAlert", "Kohra::Device", "d1", cedar_alert_context(ctx))
                self.assertEqual(cedar, decide_alert(ctx).allow)

    def test_patrol_decisions_match(self):
        for level in ("POSSIBLE", "CONFIRMED", "CLOSED"):
            cedar = self.authorize("SendPatrolMessage", "Kohra::Incident", "i1",
                                   {"incidentLevel": level})
            self.assertEqual(cedar, decide_patrol(level).allow, level)

    def test_default_deny_for_other_principal(self):
        req = {"principal": 'Kohra::Service::"someone-else"',
               "action": 'Kohra::Action::"SendAlert"', "resource": 'Kohra::Device::"d1"',
               "context": cedar_alert_context(GOOD)}
        self.assertFalse(cedarpy.is_authorized(req, self.policies, [], schema=self.schema).allowed)


if __name__ == "__main__":
    unittest.main()
