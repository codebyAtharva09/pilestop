"""The real AWS adapters behind the ports (boto3). Thin on purpose: no decisions here.

Low-level clients are used so every call's parameters can be checked against the AWS
service model in tests (botocore Stubber), without an AWS account.
"""
from __future__ import annotations

import json
import os
import time
import uuid
from datetime import datetime, timezone
from decimal import Decimal
from functools import lru_cache
from typing import Any, Iterable, Optional

import boto3
from boto3.dynamodb.types import TypeDeserializer, TypeSerializer

from kohra.incident import Incident
from kohra.models import Report
from kohra.policy import AvpPolicy

from .ports import Context, Corridor, load_corridor_file
from .serde import (from_ddb, incident_from_item, incident_to_item, report_from_item, to_ddb)

RETENTION_S = 30 * 24 * 3600      # incident, alert and refusal records expire after 30 days
_SER, _DE = TypeSerializer(), TypeDeserializer()


def _ser(item: dict[str, Any]) -> dict[str, Any]:
    return {k: _SER.serialize(v) for k, v in to_ddb(item).items() if v is not None}


def _de(item: dict[str, Any]) -> dict[str, Any]:
    return from_ddb({k: _DE.deserialize(v) for k, v in item.items()})


class DynamoStore:
    SORT_KEY = {"incidents": "opened_at", "alerts": "sent_ms", "refusals": "t", "fog": "updated_at"}

    def __init__(self, client, tables: dict[str, str], clock=time.time):
        self.c, self.t, self.clock = client, tables, clock

    # ---- helpers
    def _put(self, table: str, item: dict[str, Any], condition: Optional[str] = None) -> bool:
        kw: dict[str, Any] = {"TableName": self.t[table], "Item": _ser(item)}
        if condition:
            kw["ConditionExpression"] = condition
        try:
            self.c.put_item(**kw)
        except self.c.exceptions.ConditionalCheckFailedException:
            return False
        return True

    def _query(self, **kw) -> list[dict[str, Any]]:
        out: list[dict[str, Any]] = []
        while True:
            resp = self.c.query(**kw)
            out += [_de(i) for i in resp.get("Items", [])]
            if "LastEvaluatedKey" not in resp:
                return out
            kw["ExclusiveStartKey"] = resp["LastEvaluatedKey"]

    def _expiry(self) -> int:
        return int(self.clock() + RETENTION_S)

    # ---- incidents
    def get_incident(self, incident_id: str) -> Optional[Incident]:
        r = self.c.get_item(TableName=self.t["incidents"], Key={"incident_id": {"S": incident_id}},
                            ConsistentRead=True)
        return incident_from_item(_de(r["Item"])) if "Item" in r else None

    def put_incident(self, inc: Incident, *, create: bool = False,
                     extra: Optional[dict[str, Any]] = None) -> bool:
        item: dict[str, Any] = {}
        if not create:                       # keep dashboard extras (zone polygon...) from earlier writes
            r = self.c.get_item(TableName=self.t["incidents"],
                                Key={"incident_id": {"S": inc.incident_id}}, ConsistentRead=True)
            if "Item" in r:
                item.update(_de(r["Item"]))
        item.update(from_ddb(incident_to_item(inc)))
        item.update(extra or {})
        item["expires_at"] = self._expiry()
        return self._put("incidents", item, "attribute_not_exists(incident_id)" if create else None)

    def open_incidents(self, road_id: str) -> list[Incident]:
        items = self._query(TableName=self.t["incidents"], IndexName="road_id-index",
                            KeyConditionExpression="road_id = :r", FilterExpression="#s = :open",
                            ExpressionAttributeNames={"#s": "status"},
                            ExpressionAttributeValues={":r": {"S": road_id}, ":open": {"S": "OPEN"}})
        return [incident_from_item(i) for i in items]

    # ---- refusals, alerts
    def put_refusal(self, device_id: str, reason: str, detail: str, t: float,
                    incident_id: Optional[str] = None) -> None:
        self._put("refusals", {"event_id": f"{int(t * 1000)}-{uuid.uuid4().hex[:6]}",
                               "device_id": device_id, "reason": reason, "detail": detail[:300],
                               "t": t, "incident_id": incident_id, "expires_at": self._expiry()})

    def try_put_alert(self, item: dict[str, Any]) -> bool:
        return self._put("alerts", {**item, "expires_at": self._expiry()},
                         "attribute_not_exists(incident_id)")

    def alerted_devices(self, incident_id: str) -> set[str]:
        items = self._query(TableName=self.t["alerts"], KeyConditionExpression="incident_id = :i",
                            ProjectionExpression="device_id",
                            ExpressionAttributeValues={":i": {"S": incident_id}})
        return {i["device_id"] for i in items}

    def get_alert(self, incident_id: str, device_id: str) -> Optional[dict[str, Any]]:
        r = self.c.get_item(TableName=self.t["alerts"], ConsistentRead=True,
                            Key={"incident_id": {"S": incident_id}, "device_id": {"S": device_id}})
        return _de(r["Item"]) if "Item" in r else None

    def update_alert(self, incident_id: str, device_id: str, fields: dict[str, Any]) -> None:
        names = {f"#f{i}": k for i, k in enumerate(fields)}
        values = {f":v{i}": v for i, v in enumerate(_ser(fields).values())}
        self.c.update_item(
            TableName=self.t["alerts"],
            Key={"incident_id": {"S": incident_id}, "device_id": {"S": device_id}},
            UpdateExpression="SET " + ", ".join(f"#f{i} = :v{i}" for i in range(len(fields))),
            ExpressionAttributeNames=names, ExpressionAttributeValues=values)

    # ---- devices, fog
    def put_device(self, item: dict[str, Any]) -> None:
        self._put("devices", item)

    def get_fog(self, segment_id: str) -> Optional[dict[str, Any]]:
        r = self.c.get_item(TableName=self.t["fog"], Key={"segment_id": {"S": segment_id}})
        return _de(r["Item"]) if "Item" in r else None

    def put_fog(self, item: dict[str, Any]) -> None:
        self._put("fog", item)

    # ---- positions: Query on a few geohash cells, never a Scan
    def recent_positions(self, cells: Iterable[str], now: float, max_age_s: float) -> list[Report]:
        newest: dict[str, Report] = {}
        for cell in cells:
            for item in self._query(TableName=self.t["positions"],
                                    KeyConditionExpression="#c = :c", FilterExpression="fix_time >= :min",
                                    ExpressionAttributeNames={"#c": "cell"},
                                    ExpressionAttributeValues={":c": {"S": cell},
                                                               ":min": {"N": repr(now - max_age_s)}}):
                r = report_from_item(item)
                if r and (r.device_id not in newest or r.fix_time > newest[r.device_id].fix_time):
                    newest[r.device_id] = r      # a device that crossed cells may appear twice
        return list(newest.values())

    # ---- dashboard
    def list_items(self, kind: str, limit: int) -> list[dict[str, Any]]:
        items: list[dict[str, Any]] = []
        kw: dict[str, Any] = {"TableName": self.t[kind]}
        for _ in range(5):                                   # small tables: a few pages at most
            resp = self.c.scan(**kw)
            items += [_de(i) for i in resp.get("Items", [])]
            if "LastEvaluatedKey" not in resp:
                break
            kw["ExclusiveStartKey"] = resp["LastEvaluatedKey"]
        key = self.SORT_KEY[kind]
        items.sort(key=lambda i: float(i.get(key, 0)), reverse=True)
        return items[:limit]


class AwsPublisher:
    def __init__(self, iot_data, sns, patrol_topic_arn: str):
        self.iot, self.sns, self.topic = iot_data, sns, patrol_topic_arn

    def publish_alert(self, device_id: str, payload: dict[str, Any]) -> None:
        self.iot.publish(topic=f"kohra/v1/device/{device_id}/alert", qos=1,
                         payload=json.dumps(payload, ensure_ascii=False).encode("utf-8"))

    def publish_patrol(self, subject: str, text_en: str, text_hi: str) -> None:
        self.sns.publish(TopicArn=self.topic, Subject=subject[:100], Message=f"{text_en}\n\n{text_hi}")


class LocationSnapper:
    """Amazon Location Routes SnapToRoads, called only for a suspected stop."""

    def __init__(self, geo_routes, snap_radius_m: int = 50):
        self.c, self.radius = geo_routes, snap_radius_m

    def snap(self, trace: list[dict[str, Any]]) -> Optional[tuple[float, float]]:
        if len(trace) < 2:
            return None
        try:
            points = [{"Position": [p["lon"], p["lat"]],
                       "Timestamp": datetime.fromtimestamp(p["t"], tz=timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
                       "Speed": float(p.get("speed_kmh", 0.0)), "Heading": float(p.get("heading_deg", 0.0))}
                      for p in trace]
            resp = self.c.snap_to_roads(TracePoints=points, SnapRadius=self.radius, TravelMode="Car")
            lon, lat = resp["SnappedTracePoints"][-1]["SnappedPosition"]
            return float(lat), float(lon)
        except Exception:        # unavailable, throttled, no match: the caller falls back and says so
            return None


class SfnWorkflow:
    def __init__(self, sfn, state_machine_arn: str):
        self.c, self.arn = sfn, state_machine_arn

    def start(self, incident_id: str) -> None:
        try:
            self.c.start_execution(stateMachineArn=self.arn, name=incident_id,
                                   input=json.dumps({"incident_id": incident_id}))
        except self.c.exceptions.ExecutionAlreadyExists:
            pass                                             # same incident, same run


class CognitoIdentities:
    def __init__(self, client, pool_id: str, provider: str):
        self.c, self.pool, self.provider = client, pool_id, provider

    def token_for(self, user_id: str) -> tuple[str, str]:
        r = self.c.get_open_id_token_for_developer_identity(
            IdentityPoolId=self.pool, Logins={self.provider: user_id}, TokenDuration=3600)
        return r["IdentityId"], r["Token"]


class IotPolicies:
    def __init__(self, client, policy_name: str):
        self.c, self.name = client, policy_name

    def attach(self, identity_id: str) -> None:
        self.c.attach_policy(policyName=self.name, target=identity_id)


def _region() -> str:
    return os.environ.get("AWS_REGION") or os.environ["AWS_DEFAULT_REGION"]


@lru_cache(maxsize=1)
def build_context() -> Context:
    env, region = os.environ, _region()
    tables = {"incidents": env["TABLE_INCIDENTS"], "alerts": env["TABLE_ALERTS"],
              "refusals": env["TABLE_REFUSALS"], "fog": env["TABLE_FOGSTATE"],
              "positions": env["TABLE_POSITIONS"], "devices": env["TABLE_DEVICES"]}
    iot = boto3.client("iot-data", region_name=region, endpoint_url=f"https://{env['IOT_ENDPOINT']}")
    return Context(
        store=DynamoStore(boto3.client("dynamodb", region_name=region), tables),
        publisher=AwsPublisher(iot, boto3.client("sns", region_name=region), env["PATROL_TOPIC_ARN"]),
        snapper=LocationSnapper(boto3.client("geo-routes", region_name=region)),
        workflow=SfnWorkflow(boto3.client("stepfunctions", region_name=region), env.get("STATE_MACHINE_ARN", "")),
        policy=AvpPolicy(boto3.client("verifiedpermissions", region_name=region), env["POLICY_STORE_ID"]),
        corridor=load_corridor_file())


def build_identity_adapters():
    env, region = os.environ, _region()
    return (CognitoIdentities(boto3.client("cognito-identity", region_name=region),
                              env["IDENTITY_POOL_ID"], env["DEVELOPER_PROVIDER"]),
            IotPolicies(boto3.client("iot", region_name=region), env["IOT_POLICY_NAME"]),
            {"region": region, "identity_pool_id": env["IDENTITY_POOL_ID"],
             "iot_endpoint": env["IOT_ENDPOINT"]})
