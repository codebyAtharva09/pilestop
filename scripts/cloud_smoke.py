#!/usr/bin/env python3
"""End-to-end check of the DEPLOYED stack from a laptop, without phones (scenario I1 plus one negative).

    python scripts/cloud_smoke.py [--stack KohraAlert] [--region ap-south-1]

Uses your developer credentials (for example `aws login`) to publish over HTTPS to the same IoT Basic Ingest topics
the phones use, then reads DynamoDB to see what the real backend decided:

  1. phone B (synthetic, replay=true) is 1.8 km behind on the same carriageway, phone C is on the other carriageway
  2. vehicle A stops (DROP_4S): incident POSSIBLE; B is 86 s away, too far for a POSSIBLE chime
  3. vehicle S1 stops 100 m behind A: incident CONFIRMED; B must get confirmed_2000, C must be refused

With a real tablet or phone as the approaching vehicle:

    python scripts/cloud_smoke.py --drive-device

press "Replay as approaching vehicle" on the device, then start this within a few seconds. It publishes only the two
stopped vehicles, at the moments the traces expect, and then reports which alerts the backend wrote. The device
should show the warning and speak it about 80 s after the button press.

Everything it publishes is labelled replay=true with ids starting "smoke-". It prints the decision log and the cloud
time from the backend receiving the confirming stop to the alert being written (not the phone-to-phone latency,
which only the two-phone run measures). It uses server timestamps, so a wrong laptop clock cannot distort it.
"""
import argparse
import csv
import json
import sys
import time
import uuid
from pathlib import Path

from ddbscan import scan_all

ROOT = Path(__file__).resolve().parents[1]
TRACES = ROOT / "data" / "traces" / "dme-nuh"
B32 = "0123456789bcdefghjkmnpqrstuvwxyz"


def geohash(lat: float, lon: float, precision: int = 5) -> str:
    lat_r, lon_r, out, bits, ch, even = [-90.0, 90.0], [-180.0, 180.0], "", 0, 0, True
    while len(out) < precision:
        r, v = (lon_r, lon) if even else (lat_r, lat)
        mid = (r[0] + r[1]) / 2
        if v >= mid:
            ch, r[0] = (ch << 1) | 1, mid
        else:
            ch, r[1] = ch << 1, mid
        even, bits = not even, bits + 1
        if bits == 5:
            out, bits, ch = out + B32[ch], 0, 0
    return out


def trace(name: str) -> list[dict]:
    with (TRACES / f"{name}.csv").open(encoding="utf-8") as f:
        return [{"t": int(r["tOffsetMs"]), "lat": float(r["lat"]), "lon": float(r["lon"]), "accM": float(r["accM"]),
                 "speedKmh": float(r["speedKmh"]), "headingDeg": float(r["headingDeg"]) if r["headingDeg"] else None}
                for r in csv.DictReader(f)]


def fix(r: dict, ts: int) -> dict:
    return {"ts": ts, "lat": r["lat"], "lon": r["lon"], "speedKmh": r["speedKmh"], "headingDeg": r["headingDeg"], "accM": r["accM"]}


def position(device: str, rows: list[dict], i: int, now_ms: int) -> dict:
    r = rows[i]
    recent = [fix(rows[k], now_ms - (i - k) * 1000) for k in range(max(0, i - 5), i)]
    return {"deviceId": device, "ts": now_ms, "lat": r["lat"], "lon": r["lon"], "accM": r["accM"], "speedKmh": r["speedKmh"],
            "headingDeg": r["headingDeg"], "geohash5": geohash(r["lat"], r["lon"]), "corridorHint": "dme-nuh", "fogDrive": True,
            "vehicleType": "CAR", "recent": recent, "expiresAt": now_ms // 1000 + 300, "replay": True}


def stop(device: str, rows: list[dict], now_ms: int) -> dict:
    i = next(k for k, r in enumerate(rows) if r["speedKmh"] < 5)
    r = rows[i]
    tr = [fix(rows[k], now_ms - (i - k) * 1000) for k in range(max(0, i - 9), i + 1)]
    return {"eventId": str(uuid.uuid4()), "deviceId": device, "type": "STOP", "t0": now_ms, "lat": r["lat"], "lon": r["lon"],
            "accM": r["accM"], "fixAgeMs": 500, "trace": tr, "rule": "DROP_4S", "replay": True}


def stop_position(device: str, rows: list[dict]) -> dict:
    """A phone reports its position before it reports a stop; the backend refuses a stop from one that never did."""
    i = next(k for k, r in enumerate(rows) if r["speedKmh"] < 5)
    return position(device, rows, i, int(time.time() * 1000))


def first_stop_s(rows: list[dict]) -> float:
    return next(r["t"] for r in rows if r["speedKmh"] < 5) / 1000


def drive_device(pub, ddb, t_alerts: str, delay_s: float, fog_report: bool = False) -> int:
    """The device replays B_approach (starting 5 s after its button press); publish A and S1 to match."""
    a_rows, s1_rows = trace("A_stop"), trace("S1_second_stop")
    run = uuid.uuid4().hex[:6]
    start = time.time() + delay_s
    began = int(time.time() * 1000)
    for name, rows, label in (("A", a_rows, "vehicle A stops (incident POSSIBLE)"), ("S1", s1_rows, "vehicle S1 stops (CONFIRMED)")):
        wait = start + first_stop_s(rows) - time.time()
        print(f"  in {wait:4.0f} s: {label}", flush=True)
        time.sleep(max(0, wait))
        pos = stop_position(f"smoke-{run}-{name}", rows)
        if fog_report:                  # a synthetic report (replay=true): the alert should carry fogReports
            pos.update(fogReportedAt=pos["ts"], fogReportLat=pos["lat"], fogReportLon=pos["lon"])
        pub(f"$aws/rules/kohra_pos/v1/smoke-{run}-{name}", pos)
        time.sleep(0.4)
        pub(f"$aws/rules/kohra_stop/v1/smoke-{run}-{name}", stop(f"smoke-{run}-{name}", rows, int(time.time() * 1000)))
        print(f"  sent: {label}", flush=True)
    for _ in range(30):
        time.sleep(1)
        items = scan_all(ddb.Table(t_alerts))
        new = [i for i in items if int(i["t3"]) >= began and not i["deviceId"].startswith("smoke-")]
        if new:
            for i in new:
                print(f"OK   alert written for device ...{i['deviceId'][-6:]}: level {i['level']}")
            return 0
    print("FAIL no alert for a real device within 30 s of the confirming stop")
    return 1


def main() -> int:
    import boto3
    from boto3.dynamodb.conditions import Attr
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--stack", default="KohraAlert")
    ap.add_argument("--region", default="ap-south-1")
    ap.add_argument("--drive-device", action="store_true", help="a real device is the approaching vehicle")
    ap.add_argument("--delay", type=float, default=5.0, help="seconds until the device's replay starts")
    ap.add_argument("--fog-report", action="store_true", help="with --drive-device: the stopped vehicles also report fog (needs the 19 Dec backend)")
    args = ap.parse_args()

    cf = boto3.client("cloudformation", region_name=args.region)
    res = cf.describe_stack_resources(StackName=args.stack)["StackResources"]
    table = lambda name: next(r["PhysicalResourceId"] for r in res if r["ResourceType"] == "AWS::DynamoDB::Table" and r["LogicalResourceId"].startswith(f"Data{name}"))
    t_alerts, t_dec, t_inc = table("AlertsSent"), table("Decisions"), table("Incidents")
    endpoint = boto3.client("iot", region_name=args.region).describe_endpoint(endpointType="iot:Data-ATS")["endpointAddress"]
    iot = boto3.client("iot-data", region_name=args.region, endpoint_url=f"https://{endpoint}")
    ddb = boto3.resource("dynamodb", region_name=args.region)

    run = uuid.uuid4().hex[:6]
    A, S1, B, C = (f"smoke-{run}-{x}" for x in ("A", "S1", "B", "C"))
    a_rows, s1_rows, b_rows, c_rows = trace("A_stop"), trace("S1_second_stop"), trace("B_approach"), trace("N2_opposite")
    b_i = next(k for k, r in enumerate(s1_rows) if r["speedKmh"] < 5)          # B's place when S1 stops: 1.8 km behind

    def pub(topic, payload):
        iot.publish(topic=topic, qos=1, payload=json.dumps(payload).encode())

    if args.drive_device:
        return drive_device(pub, ddb, t_alerts, args.delay, args.fog_report)

    def phones():
        now = int(time.time() * 1000)
        pub(f"$aws/rules/kohra_pos/v1/{B}", position(B, b_rows, b_i, now))
        pub(f"$aws/rules/kohra_pos/v1/{C}", position(C, c_rows, 10, now))

    print(f"run {run}: phones B (same carriageway, 1.8 km behind) and C (other carriageway) report positions")
    phones()
    time.sleep(1.5)
    print("vehicle A stops (expect: incident POSSIBLE, no alert: B is 86 s away)")
    pub(f"$aws/rules/kohra_pos/v1/{A}", stop_position(A, a_rows))
    time.sleep(0.4)
    pub(f"$aws/rules/kohra_stop/v1/{A}", stop(A, a_rows, int(time.time() * 1000)))
    time.sleep(4)
    phones()
    time.sleep(1.5)
    print("vehicle S1 stops 100 m behind A (expect: CONFIRMED, B gets confirmed_2000, C refused)")
    t_pub = int(time.time() * 1000)
    pub(f"$aws/rules/kohra_pos/v1/{S1}", stop_position(S1, s1_rows))
    time.sleep(0.4)
    pub(f"$aws/rules/kohra_stop/v1/{S1}", stop(S1, s1_rows, t_pub))

    alert = None
    for _ in range(40):
        time.sleep(0.5)
        # only an alert from THIS run's incident counts: an older incident still open on the same road may warn B too
        for item in scan_all(ddb.Table(t_alerts), FilterExpression=Attr("deviceId").eq(B)):
            inc = ddb.Table(t_inc).get_item(Key={"incidentId": item["incidentId"]}).get("Item", {})
            if item["level"] == "CONFIRMED" and (A in inc.get("stoppedDevices", []) or S1 in inc.get("stoppedDevices", [])):
                alert = item
        if alert:
            break
    decisions = [d for d in scan_all(ddb.Table(t_dec), FilterExpression=Attr("tsDevice").contains(run)) if any(x in d["tsDevice"] for x in (B, C, A, S1))]
    print("\nDecision log for this run:")
    for d in sorted(decisions, key=lambda d: d["tsDevice"]):
        who = d["tsDevice"].split("#", 1)[1].rsplit("-", 1)[-1]
        print(f"  phone {who:3} {d['decision']:5} {', '.join(d['determiningPolicies']) or '(no permit matched)'}")
    ok = True
    if alert:
        inc = ddb.Table(t_inc).get_item(Key={"incidentId": alert["incidentId"]}).get("Item", {})
        took = f"{int(alert['t3']) - int(inc['t1'])} ms after the backend received the confirming stop (server clock)" if "t1" in inc else "time not available"
        print(f"\nOK   B alerted: level {alert['level']}, {alert.get('alertId', '')[:8]}...; alert written {took}")
    else:
        print("\nFAIL no alert for B within 20 s"); ok = False
    c_dec = [d for d in decisions if d["tsDevice"].endswith(C)]
    if c_dec and all(d["decision"] == "DENY" for d in c_dec):
        print(f"OK   C refused: {', '.join(sorted({p for d in c_dec for p in d['determiningPolicies']}))}")
    else:
        print("FAIL C was not refused as expected"); ok = False
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
