#!/usr/bin/env python3
"""Cloud-only alert latency on the DEPLOYED stack, from a laptop (no phones needed).

    python scripts/cloud_latency.py --trials 50 > docs/latency.md

Each trial is a CONFIRMED pile-up with its own vehicles, all labelled replay=true with ids starting "lat-": a vehicle
1.8 km behind reports its position, vehicle A stops, vehicle S1 stops 100 m behind A. The number measured is
t3 - t1: the backend receives the confirming stop, the backend publishes the alert. Both stamps are server time, so no
clock of this laptop or of a phone is involved. It is NOT the phone-to-phone time (that needs two phones, see
latency_report.py). After each trial A and S1 report that they drive off, so the incident closes.
"""
import argparse
import json
import math
import sys
import time
import uuid

from cloud_smoke import ROOT, geohash
from ddbscan import scan_all
from latency_report import _stats

BEHIND_M = 1800
REUSE_S = 125          # longer than the 120 s window in which a stop joins an existing incident
SPOT_STEP_M = 600      # distance between test places; stops within 200 m of each other would share an incident
CLEAR_OF_EXCLUSION_M = 400
CLEAR_OF_SERVICE_M = 20
STOP_SPEEDS = (75, 75, 75, 75, 75, 60, 45, 30, 15, 0)


def load_line(corridor: str, direction: str) -> list[tuple[float, float]]:
    """(lat, lon) every 10 m along one carriageway, in the direction of travel."""
    fc = json.loads((ROOT / "data" / "corridors" / f"{corridor}.geojson").read_text(encoding="utf-8"))
    f = next(f for f in fc["features"] if f["properties"].get("dir") == direction and "chainageM" in f["properties"])
    return [(lat, lon) for lon, lat in f["geometry"]["coordinates"]]


def point(line: list, chainage_m: float, speed_kmh: float) -> dict:
    i = min(max(int(chainage_m // 10), 0), len(line) - 2)
    (lat, lon), (lat2, lon2) = line[i], line[i + 1]
    east = (lon2 - lon) * math.cos(math.radians(lat))
    heading = math.degrees(math.atan2(east, lat2 - lat)) % 360
    return {"lat": lat, "lon": lon, "speedKmh": speed_kmh, "headingDeg": round(heading, 1), "accM": 6}


def stop_rows(line: list, chainage_m: float) -> list[dict]:
    """Ten one-second fixes braking from 75 km/h to rest at chainage_m."""
    at, rows = chainage_m, []
    for speed in reversed(STOP_SPEEDS):
        rows.append(point(line, at, speed))
        at -= max(speed, 15) / 3.6
    return rows[::-1]


def _metres(p: tuple, q: tuple) -> float:
    return math.hypot((q[0] - p[0]) * 111_195, (q[1] - p[1]) * 111_195 * math.cos(math.radians(p[0])))


def spots(corridor: str, direction: str) -> list[int]:
    """
    Places (chainage of vehicle A) where a warning is expected: the stops are clear of toll plazas, fuel stations and
    rest areas, and neither the stops nor the follower are beside a service road (the app refuses there, rightly).
    Read from the map data, because a southbound distance counts from the other end of the road.
    """
    data = ROOT / "data" / "corridors"
    line = load_line(corridor, direction)
    roads = json.loads((data / f"{corridor}.geojson").read_text(encoding="utf-8"))["features"]
    service = [(lat, lon) for f in roads if f["properties"].get("kind") == "service" for lon, lat in f["geometry"]["coordinates"]]
    excluded = [(f["geometry"]["coordinates"][1], f["geometry"]["coordinates"][0])
                for f in json.loads((data / f"{corridor}.exclusions.geojson").read_text(encoding="utf-8"))["features"]]
    end = (len(line) - 1) * 10
    out = []
    for x in range(BEHIND_M + 200, end - 100, SPOT_STEP_M):
        stops = [line[m // 10] for m in (x, x - 100)]
        follower = line[(x - BEHIND_M) // 10]
        if any(_metres(p, e) < CLEAR_OF_EXCLUSION_M for p in stops for e in excluded):
            continue
        if any(_metres(p, v) < CLEAR_OF_SERVICE_M for p in stops + [follower] for v in service):
            continue
        out.append(x)
    return out


def schedule(trials: int) -> list[dict]:
    lanes = {(c, d): spots(c, d) for c in ("dme-nuh", "yew-mathura") for d in ("N", "S")}
    slots = [(c, d, xs[i]) for i in range(max(map(len, lanes.values()))) for (c, d), xs in lanes.items() if i < len(xs)]
    return [dict(zip(("corridor", "dir", "chainageM"), slots[i % len(slots)]), trial=i) for i in range(trials)]


def _device(device: str, corridor: str, r: dict, now_ms: int) -> dict:
    return {"deviceId": device, "ts": now_ms, **r, "geohash5": geohash(r["lat"], r["lon"]), "corridorHint": corridor,
            "fogDrive": True, "vehicleType": "CAR", "recent": [], "expiresAt": now_ms // 1000 + 300, "replay": True}


def _position(device: str, corridor: str, line: list, chainage_m: float, speed: float) -> dict:
    now = int(time.time() * 1000)
    body = _device(device, corridor, point(line, chainage_m, speed), now)
    body["recent"] = [{"ts": now - k * 1000, **point(line, chainage_m - k * speed / 3.6, speed)} for k in range(5, 0, -1)]
    return body


def _stop(device: str, line: list, chainage_m: float) -> dict:
    now = int(time.time() * 1000)
    rows = stop_rows(line, chainage_m)
    fixes = [{"ts": now - (len(rows) - 1 - k) * 1000, **r} for k, r in enumerate(rows)]
    return {"eventId": str(uuid.uuid4()), "deviceId": device, "type": "STOP", "t0": now, "lat": rows[-1]["lat"],
            "lon": rows[-1]["lon"], "accM": 6, "fixAgeMs": 500, "trace": fixes, "rule": "DROP_4S", "replay": True}


def main() -> int:
    import boto3
    from boto3.dynamodb.conditions import Attr
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--trials", type=int, default=50)
    ap.add_argument("--stack", default="KohraAlert")
    ap.add_argument("--region", default="ap-south-1")
    args = ap.parse_args()

    cf = boto3.client("cloudformation", region_name=args.region)
    res = cf.describe_stack_resources(StackName=args.stack)["StackResources"]
    table = lambda name: next(r["PhysicalResourceId"] for r in res if r["ResourceType"] == "AWS::DynamoDB::Table" and r["LogicalResourceId"].startswith(f"Data{name}"))
    ddb = boto3.resource("dynamodb", region_name=args.region)
    alerts, incidents = ddb.Table(table("AlertsSent")), ddb.Table(table("Incidents"))
    endpoint = boto3.client("iot", region_name=args.region).describe_endpoint(endpointType="iot:Data-ATS")["endpointAddress"]
    iot = boto3.client("iot-data", region_name=args.region, endpoint_url=f"https://{endpoint}")

    def pub(rule, device, body):
        iot.publish(topic=f"$aws/rules/{rule}/v1/{device}", qos=1, payload=json.dumps(body).encode())

    run, used, cloud, missed = uuid.uuid4().hex[:6], {}, [], 0
    for t in schedule(args.trials):
        corridor, line, x = t["corridor"], load_line(t["corridor"], t["dir"]), t["chainageM"]
        slot = (corridor, t["dir"], x)
        time.sleep(max(0.0, used.get(slot, 0) + REUSE_S - time.time()))
        a, s1, b = (f"lat-{run}-{t['trial']}-{n}" for n in ("A", "S1", "B"))
        pub("kohra_pos", b, _position(b, corridor, line, x - BEHIND_M, 75))
        time.sleep(1.0)
        pub("kohra_pos", a, _position(a, corridor, line, x, 0))
        time.sleep(0.4)
        pub("kohra_stop", a, _stop(a, line, x))
        time.sleep(2.0)
        pub("kohra_pos", b, _position(b, corridor, line, x - BEHIND_M, 75))
        pub("kohra_pos", s1, _position(s1, corridor, line, x - 100, 0))
        time.sleep(0.4)
        pub("kohra_stop", s1, _stop(s1, line, x - 100))
        used[slot] = time.time()

        sent = None
        for _ in range(16):
            time.sleep(0.5)
            for i in scan_all(alerts, FilterExpression=Attr("deviceId").eq(b)):
                inc = incidents.get_item(Key={"incidentId": i["incidentId"]})["Item"]
                if i["level"] == "CONFIRMED" and a in inc["stoppedDevices"]:     # this trial's pile-up, not an older one
                    sent = float(i["t3"]) - float(inc["t1"])
            if sent is not None:
                break
        if sent is not None:
            cloud.append(sent)
        else:
            missed += 1
        print(f"trial {t['trial'] + 1:2} {corridor} {t['dir']} {x} m: " + (f"{sent:.0f} ms" if sent is not None else "no alert"), file=sys.stderr, flush=True)
        for device, at in ((a, x), (s1, x - 100)):       # they drive off, so the incident closes
            pub("kohra_pos", device, _position(device, corridor, line, at, 60))

    s = _stats(cloud)
    print("# Measured cloud latency\n")
    print(f"Measured {time.strftime('%d %b %Y')}, region {args.region}, {args.trials} trials of a two-vehicle pile-up, "
          "SnapToRoads off, Cedar engine inside the Lambdas. Server timestamps only (alert published minus confirming stop received).\n")
    print("| Trials with an alert | Trials without | p50 | p95 | min | max |\n|---|---|---|---|---|---|")
    if s["n"]:
        print(f"| {s['n']} | {missed} | {s['p50']:.0f} ms | {s['p95']:.0f} ms | {s['min']:.0f} ms | {s['max']:.0f} ms |")
    else:
        print(f"| 0 | {missed} | no data | no data | no data | no data |")
    print("\nTrials ran back to back, so the functions were already warm; the first alert after an idle spell takes longer.")
    print("This is not the phone-to-phone time: the mobile network on both sides is not included.")
    return 0 if s["n"] else 1


if __name__ == "__main__":
    sys.exit(main())
