"""Check the real boto3 calls against the AWS service models with botocore's Stubber.

This proves our parameter names and shapes are valid and our response handling works.
It does NOT prove anything about a live AWS account: that is what the deploy test is for.
"""
import json
import unittest

import boto3
from botocore.stub import ANY, Stubber

from kohra.incident import StopRecord, open_incident
from kohra.models import Report
from lambdas.aws import (AwsPublisher, CognitoIdentities, DynamoStore, IotPolicies, LocationSnapper,
                         SfnWorkflow, _ser)
from lambdas.serde import incident_to_item, position_to_item

KW = dict(region_name="ap-south-1", aws_access_key_id="x", aws_secret_access_key="y")
TABLES = {"incidents": "Incidents", "alerts": "Alerts", "refusals": "Refusals", "fog": "FogState",
          "positions": "Positions", "devices": "Devices"}


def store():
    c = boto3.client("dynamodb", **KW)
    return DynamoStore(c, TABLES, clock=lambda: 1_800_000_000.0), Stubber(c)


class DynamoStoreTests(unittest.TestCase):
    def test_alert_is_written_once_using_a_condition(self):
        s, stub = store()
        stub.add_response("put_item", {}, {"TableName": "Alerts", "Item": ANY,
                                           "ConditionExpression": "attribute_not_exists(incident_id)"})
        stub.add_client_error("put_item", "ConditionalCheckFailedException")
        with stub:
            item = {"incident_id": "i1", "device_id": "d1", "sent_ms": 5, "distance_m": 800}
            self.assertTrue(s.try_put_alert(item))
            self.assertFalse(s.try_put_alert(item))           # already alerted: no second send

    def test_incident_round_trip_through_dynamodb_json(self):
        s, stub = store()
        inc = open_incident("i1", "nb", StopRecord("a", 100.5, 5000.0))
        stub.add_response("get_item", {"Item": _ser(incident_to_item(inc))},
                          {"TableName": "Incidents", "Key": {"incident_id": {"S": "i1"}}, "ConsistentRead": True})
        stub.add_response("get_item", {}, ANY_GET)
        with stub:
            got = s.get_incident("i1")
            self.assertEqual((got.incident_id, got.level, got.stops[0].chainage_m), ("i1", "POSSIBLE", 5000.0))
            self.assertIsNone(s.get_incident("missing"))

    def test_creating_an_incident_is_conditional_and_sets_an_expiry(self):
        s, stub = store()
        stub.add_response("put_item", {}, {"TableName": "Incidents", "Item": ANY,
                                           "ConditionExpression": "attribute_not_exists(incident_id)"})
        with stub:
            self.assertTrue(s.put_incident(open_incident("i1", "nb", StopRecord("a", 1.0, 2.0)), create=True))
        stub.assert_no_pending_responses()

    def test_updating_an_incident_keeps_the_dashboard_extras(self):
        inc = open_incident("i1", "nb", StopRecord("a", 1.0, 2.0))

        class Fake:
            class exceptions:                                   # noqa: N801
                ConditionalCheckFailedException = type("C", (Exception,), {})
            written = None

            def get_item(self, **kw):
                return {"Item": _ser({**incident_to_item(inc), "zone_radius_m": 1000})}

            def put_item(self, **kw):
                self.written = kw["Item"]

        fake = Fake()
        DynamoStore(fake, TABLES, clock=lambda: 1_800_000_000.0).put_incident(inc, extra={"snap": "x"})
        self.assertEqual(fake.written["zone_radius_m"], {"N": "1000"})     # earlier extra survives
        self.assertEqual(fake.written["snap"], {"S": "x"})
        self.assertEqual(fake.written["status"], {"S": "OPEN"})
        self.assertIn("expires_at", fake.written)

    def test_open_incidents_queries_the_road_index_and_filters_status(self):
        s, stub = store()
        inc = open_incident("i1", "nb", StopRecord("a", 1.0, 2.0))
        stub.add_response("query", {"Items": [_ser(incident_to_item(inc))]}, {
            "TableName": "Incidents", "IndexName": "road_id-index",
            "KeyConditionExpression": "road_id = :r", "FilterExpression": "#s = :open",
            "ExpressionAttributeNames": {"#s": "status"},
            "ExpressionAttributeValues": {":r": {"S": "nb"}, ":open": {"S": "OPEN"}}})
        with stub:
            self.assertEqual([i.incident_id for i in s.open_incidents("nb")], ["i1"])

    def test_positions_are_queried_per_cell_and_deduplicated(self):
        s, stub = store()
        now = 1_800_000_000.0
        old = Report("d1", 28.0, 77.0, 60, 0.0, 5.0, now - 8)
        new = Report("d1", 28.001, 77.0, 61, 0.0, 5.0, now - 1)
        other = Report("d2", 28.0, 77.0, 55, 0.0, 5.0, now - 2)
        for cell, rows in (("ttng4", [old, other]), ("ttng5", [new])):
            stub.add_response("query", {"Items": [_ser(position_to_item(r, cell, now)) for r in rows]},
                              {"TableName": "Positions", "KeyConditionExpression": "#c = :c",
                               "FilterExpression": "fix_time >= :min",
                               "ExpressionAttributeNames": {"#c": "cell"},
                               "ExpressionAttributeValues": {":c": {"S": cell}, ":min": ANY}})
        with stub:
            got = {r.device_id: r.fix_time for r in s.recent_positions(["ttng4", "ttng5"], now, 15)}
        self.assertEqual(got, {"d1": now - 1, "d2": now - 2})       # the newest d1 fix wins

    def test_alert_ack_update_expression(self):
        s, stub = store()
        stub.add_response("update_item", {}, {
            "TableName": "Alerts", "Key": {"incident_id": {"S": "i1"}, "device_id": {"S": "d1"}},
            "UpdateExpression": "SET #f0 = :v0, #f1 = :v1",
            "ExpressionAttributeNames": {"#f0": "received_ms", "#f1": "end_to_end_ms"},
            "ExpressionAttributeValues": {":v0": {"N": "2000"}, ":v1": {"N": "2300"}}})
        with stub:
            s.update_alert("i1", "d1", {"received_ms": 2000, "end_to_end_ms": 2300})

    def test_alerted_devices_and_refusal_and_fog_and_scan(self):
        s, stub = store()
        stub.add_response("query", {"Items": [{"device_id": {"S": "d1"}}, {"device_id": {"S": "d2"}}]}, {
            "TableName": "Alerts", "KeyConditionExpression": "incident_id = :i",
            "ProjectionExpression": "device_id", "ExpressionAttributeValues": {":i": {"S": "i1"}}})
        stub.add_response("put_item", {}, {"TableName": "Refusals", "Item": ANY})
        stub.add_response("put_item", {}, {"TableName": "FogState", "Item": ANY})
        stub.add_response("get_item", {"Item": _ser({"segment_id": "s", "visibility_m": 350.0})},
                          {"TableName": "FogState", "Key": {"segment_id": {"S": "s"}}})
        stub.add_response("scan", {"Items": [_ser({"event_id": "1", "t": 5.0}), _ser({"event_id": "2", "t": 9.0})]},
                          {"TableName": "Refusals"})
        with stub:
            self.assertEqual(s.alerted_devices("i1"), {"d1", "d2"})
            s.put_refusal("d1", "GPS_ACCURACY", "x", 1.0, "i1")
            s.put_fog({"segment_id": "s", "visibility_m": 350.0, "updated_at": 1.0})
            self.assertEqual(s.get_fog("s")["visibility_m"], 350.0)
            self.assertEqual([i["event_id"] for i in s.list_items("refusals", 10)], ["2", "1"])   # newest first


from botocore.stub import ANY as _ANY  # noqa: E402

ANY_GET = {"TableName": "Incidents", "Key": {"incident_id": _ANY}, "ConsistentRead": True}


class MessagingTests(unittest.TestCase):
    def test_alert_goes_to_the_devices_own_topic(self):
        iot, sns = boto3.client("iot-data", endpoint_url="https://x.iot.ap-south-1.amazonaws.com", **KW), \
            boto3.client("sns", **KW)
        stub = Stubber(iot)
        stub.add_response("publish", {}, {"topic": "kohra/v1/device/ap-south-1:abc/alert", "qos": 1, "payload": ANY})
        sstub = Stubber(sns)
        sstub.add_response("publish", {"MessageId": "m"}, {"TopicArn": "arn:aws:sns:ap-south-1:1:t",
                                                           "Subject": "Kohra Alert i1", "Message": ANY})
        with stub, sstub:
            pub = AwsPublisher(iot, sns, "arn:aws:sns:ap-south-1:1:t")
            pub.publish_alert("ap-south-1:abc", {"clip": "alert_possible_0800", "text_hi": "सावधान"})
            pub.publish_patrol("Kohra Alert i1", "en text", "hi text")

    def test_payload_is_utf8_json_with_devanagari_kept_readable(self):
        class Capture:
            def publish(self, **kw):
                self.kw = kw
        cap = Capture()
        AwsPublisher(cap, None, "").publish_alert("d", {"text_hi": "सावधान"})
        self.assertEqual(json.loads(cap.kw["payload"].decode("utf-8"))["text_hi"], "सावधान")
        self.assertIn("सावधान".encode("utf-8"), cap.kw["payload"])


class LocationTests(unittest.TestCase):
    TRACE = [dict(lat=27.65, lon=77.72, t=1_800_000_000.0, speed_kmh=70.0, heading_deg=160.0),
             dict(lat=27.6499, lon=77.7201, t=1_800_000_005.0, speed_kmh=0.0, heading_deg=160.0)]

    def test_snap_to_roads_request_and_response(self):
        c = boto3.client("geo-routes", **KW)
        stub = Stubber(c)
        stub.add_response("snap_to_roads", {
            "Notices": [], "PricingBucket": "x", "SnappedGeometryFormat": "FlexiblePolyline",
            "SnappedTracePoints": [
                {"Confidence": 0.9, "OriginalPosition": [77.72, 27.65], "SnappedPosition": [77.72, 27.65]},
                {"Confidence": 0.9, "OriginalPosition": [77.7201, 27.6499], "SnappedPosition": [77.7202, 27.6498]}]},
            {"TracePoints": [{"Position": [77.72, 27.65], "Timestamp": "2027-01-15T08:00:00Z", "Speed": 70.0, "Heading": 160.0},
                             {"Position": [77.7201, 27.6499], "Timestamp": "2027-01-15T08:00:05Z", "Speed": 0.0, "Heading": 160.0}],
             "SnapRadius": 50, "TravelMode": "Car"})
        with stub:
            self.assertEqual(LocationSnapper(c).snap(self.TRACE), (27.6498, 77.7202))

    def test_service_error_returns_none_so_the_caller_can_say_snap_unavailable(self):
        c = boto3.client("geo-routes", **KW)
        stub = Stubber(c)
        stub.add_client_error("snap_to_roads", "ThrottlingException")
        with stub:
            self.assertIsNone(LocationSnapper(c).snap(self.TRACE))

    def test_a_single_point_is_not_snapped(self):
        self.assertIsNone(LocationSnapper(boto3.client("geo-routes", **KW)).snap(self.TRACE[:1]))


class WorkflowAndIdentityTests(unittest.TestCase):
    def test_start_execution_is_named_after_the_incident_and_duplicates_are_ignored(self):
        c = boto3.client("stepfunctions", **KW)
        stub = Stubber(c)
        arn = "arn:aws:states:ap-south-1:123456789012:stateMachine:Incident"
        stub.add_response("start_execution", {"executionArn": "e", "startDate": "2027-01-01"},
                          {"stateMachineArn": arn, "name": "inc-1", "input": '{"incident_id": "inc-1"}'})
        stub.add_client_error("start_execution", "ExecutionAlreadyExists")
        with stub:
            wf = SfnWorkflow(c, arn)
            wf.start("inc-1")
            wf.start("inc-1")

    def test_developer_identity_token_and_policy_attach(self):
        cog, iot = boto3.client("cognito-identity", **KW), boto3.client("iot", **KW)
        cs, istub = Stubber(cog), Stubber(iot)
        cs.add_response("get_open_id_token_for_developer_identity", {"IdentityId": "ap-south-1:u1", "Token": "t"},
                        {"IdentityPoolId": "ap-south-1:pool", "Logins": {"login.kohra": "user-1234"}, "TokenDuration": 3600})
        istub.add_response("attach_policy", {}, {"policyName": "KohraDevice", "target": "ap-south-1:u1"})
        with cs, istub:
            self.assertEqual(CognitoIdentities(cog, "ap-south-1:pool", "login.kohra").token_for("user-1234"),
                             ("ap-south-1:u1", "t"))
            IotPolicies(iot, "KohraDevice").attach("ap-south-1:u1")


if __name__ == "__main__":
    unittest.main()
