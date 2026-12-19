#!/usr/bin/env python3
"""Attack the deployed message rules the way a malicious phone could, and check that they hold.

    python scripts/abuse_check.py

Publishes bad and good messages over HTTPS to the same IoT Basic Ingest topics the phones use (with your developer
credentials), waits a few seconds, and reads the Positions and Decisions tables:

  1. a position with latitude 999            -> must NOT be stored
  2. a position older than 5 minutes         -> must NOT be stored
  3. a position with a speed of 9,000 km/h   -> must NOT be stored
  4. a good position that asks to be kept until the year 2286 -> stored, but expiring about 5 minutes from now
  5. a stop of type "HACK"                   -> must not start an incident (no decision at all)
  6. a well-formed stop from an identity that never reported a position -> refused NO-RECENT-POSITION, no incident
Everything uses ids starting "abuse-", so it cannot be mistaken for a real phone.
"""
import json
import sys
import time
import uuid

from ddbscan import scan_all

TTL_S = 300


def position(device: str, **over) -> dict:
    now = int(time.time() * 1000)
    base = {"deviceId": device, "ts": now, "lat": 28.1, "lon": 77.0, "accM": 6, "speedKmh": 60, "headingDeg": 0, "geohash5": "ttnfv",
            "corridorHint": "dme-nuh", "fogDrive": True, "vehicleType": "CAR", "recent": [], "expiresAt": now // 1000 + TTL_S, "replay": True}
    base.update(over)
    return base


def cases(run: str) -> list[tuple[str, dict, bool]]:
    """(label, message, should it be stored)"""
    now = int(time.time() * 1000)
    return [
        ("latitude 999", position(f"abuse-{run}-lat", lat=999), False),
        ("5 minutes old", position(f"abuse-{run}-old", ts=now - 6 * 60_000), False),
        ("9,000 km/h", position(f"abuse-{run}-fast", speedKmh=9000), False),
        ("asks to be kept until 2286", position(f"abuse-{run}-ttl", expiresAt=9_999_999_999), True),
    ]


def main() -> int:
    import boto3
    cf = boto3.client("cloudformation", region_name="ap-south-1")
    res = cf.describe_stack_resources(StackName="KohraAlert")["StackResources"]
    table = lambda n: next(r["PhysicalResourceId"] for r in res if r["ResourceType"] == "AWS::DynamoDB::Table" and r["LogicalResourceId"].startswith(f"Data{n}"))
    ep = boto3.client("iot", region_name="ap-south-1").describe_endpoint(endpointType="iot:Data-ATS")["endpointAddress"]
    iot = boto3.client("iot-data", region_name="ap-south-1", endpoint_url=f"https://{ep}")
    ddb = boto3.resource("dynamodb", region_name="ap-south-1")
    run = uuid.uuid4().hex[:6]
    plan = cases(run)
    for _, msg, _ in plan:
        iot.publish(topic=f"$aws/rules/kohra_pos/v1/{msg['deviceId']}", qos=1, payload=json.dumps(msg).encode())
    bad_stop = {"eventId": str(uuid.uuid4()), "deviceId": f"abuse-{run}-stop", "type": "HACK", "t0": int(time.time() * 1000), "lat": 28.1, "lon": 77.0,
                "accM": 5, "fixAgeMs": 0, "trace": [], "replay": True}
    iot.publish(topic=f"$aws/rules/kohra_stop/v1/{bad_stop['deviceId']}", qos=1, payload=json.dumps(bad_stop).encode())
    forged = {"eventId": str(uuid.uuid4()), "deviceId": f"abuse-{run}-forged", "type": "SOS", "t0": int(time.time() * 1000), "lat": 28.1012, "lon": 77.0034,
              "accM": 5, "fixAgeMs": 0, "trace": [{"ts": int(time.time() * 1000) - 1000, "lat": 28.1012, "lon": 77.0034, "speedKmh": 0, "headingDeg": None}], "replay": True}
    iot.publish(topic=f"$aws/rules/kohra_stop/v1/{forged['deviceId']}", qos=1, payload=json.dumps(forged).encode())
    time.sleep(8)
    ok = True
    for label, msg, should in plan:
        item = ddb.Table(table("Positions")).get_item(Key={"deviceId": msg["deviceId"]}).get("Item")
        if should:
            left = int(item["expiresAt"]) - int(time.time()) if item else None
            good = item is not None and 0 < left <= TTL_S + 30
            print(("OK   " if good else "FAIL ") + f"{label}: stored={item is not None}, expires in {left} s (the phone asked for 2286)")
        else:
            good = item is None
            print(("OK   " if good else "FAIL ") + f"{label}: stored={item is not None}")
        ok &= good
    seen = [d for d in scan_all(ddb.Table(table("Decisions"))) if bad_stop["deviceId"] in d["tsDevice"]]
    print(("OK   " if not seen else "FAIL ") + f"stop of type HACK: {len(seen)} decisions recorded")
    refused = [d for d in scan_all(ddb.Table(table("Decisions"))) if forged["deviceId"] in d["tsDevice"]]
    made = [i for i in scan_all(ddb.Table(table("Incidents"))) if forged["deviceId"] in i.get("stoppedDevices", [])]
    good = bool(refused) and all("NO-RECENT-POSITION" in d["determiningPolicies"] for d in refused) and not made
    print(("OK   " if good else "FAIL ") + f"forged SOS with no position history: {len(refused)} refusal(s) {sorted({p for d in refused for p in d['determiningPolicies']})}, {len(made)} incident(s)")
    return 0 if ok and not seen and good else 1


if __name__ == "__main__":
    sys.exit(main())
