#!/usr/bin/env python3
"""Fifty vehicles on one road at the same time, against the DEPLOYED stack (replayed, ids starting "load-").

    python scripts/load_test.py [--vehicles 50] [--seconds 40]

Every vehicle reports its position once a second. Two vehicles stop 100 m apart 8 seconds in, which confirms an
incident. The rest are spread 300 m to 3 km behind them, driving at 75 km/h. The script then reads the tables and
reports, from server timestamps only: how many vehicles were warned, that nobody was warned twice, and how many decisions were refused and
why. (Alert delay is measured by cloud_latency.py; here cars come into range at different times, so a per-car time would mislead.) It does not decide who SHOULD be warned
(that is the policy's job, tested elsewhere); it checks that the system stays correct and fast under load.
"""
import argparse
import json
import sys
import time
import uuid
from collections import Counter
from concurrent.futures import ThreadPoolExecutor

from cloud_latency import _position, _stop, load_line
from ddbscan import scan_all

SPOT_M = 5600          # where vehicle A stops; clear of the toll, fuel and rest areas and of the service road
GAP_M = 100


def layout(n: int) -> list[int]:
    """Chainage of each follower at the start: evenly from 300 m to 3 km behind the first stop."""
    followers = max(n - 2, 0)
    if followers == 0:
        return []
    step = (3000 - 300) / max(followers - 1, 1)
    return [int(SPOT_M - 300 - i * step) for i in range(followers)]


def main() -> int:
    import boto3
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--vehicles", type=int, default=50)
    ap.add_argument("--seconds", type=int, default=40)
    args = ap.parse_args()
    cf = boto3.client("cloudformation", region_name="ap-south-1")
    res = cf.describe_stack_resources(StackName="KohraAlert")["StackResources"]
    table = lambda n: boto3.resource("dynamodb", region_name="ap-south-1").Table(
        next(r["PhysicalResourceId"] for r in res if r["ResourceType"] == "AWS::DynamoDB::Table" and r["LogicalResourceId"].startswith(f"Data{n}")))
    ep = boto3.client("iot", region_name="ap-south-1").describe_endpoint(endpointType="iot:Data-ATS")["endpointAddress"]
    iot = boto3.client("iot-data", region_name="ap-south-1", endpoint_url=f"https://{ep}")

    run = uuid.uuid4().hex[:6]
    line = load_line("dme-nuh", "N")
    stoppers = [(f"load-{run}-A", SPOT_M), (f"load-{run}-S1", SPOT_M - GAP_M)]
    movers = [(f"load-{run}-{i:02d}", c) for i, c in enumerate(layout(args.vehicles))]
    began = int(time.time() * 1000)

    def pub(rule: str, device: str, body: dict) -> None:
        iot.publish(topic=f"$aws/rules/{rule}/v1/{device}", qos=1, payload=json.dumps(body).encode())

    errors = 0
    pool = ThreadPoolExecutor(24)
    t_start = time.time()
    stopped = False
    for sec in range(args.seconds):
        tick = time.time()
        # a follower drives at 75 km/h and queues up (speed 0) 150 m short of the second stopped vehicle instead of driving through it
        pos = lambda c: min(c + sec * 75 / 3.6, SPOT_M - GAP_M - 150)
        jobs = [pool.submit(pub, "kohra_pos", d, _position(d, "dme-nuh", line, pos(c), 75 if c + sec * 75 / 3.6 < SPOT_M - GAP_M - 150 else 0)) for d, c in movers]
        jobs += [pool.submit(pub, "kohra_pos", d, _position(d, "dme-nuh", line, c, 0 if sec >= 8 else 75)) for d, c in stoppers]
        if sec == 8 and not stopped:
            jobs += [pool.submit(pub, "kohra_stop", d, _stop(d, line, c)) for d, c in stoppers]
            stopped = True
        for j in jobs:
            try:
                j.result()
            except Exception:
                errors += 1
        time.sleep(max(0.0, 1.0 - (time.time() - tick)))
    time.sleep(6)
    pool.shutdown()

    ids = {d for d, _ in movers}
    # only this run's own incidents: another incident still open on the same road (from an earlier test) may warn these cars too
    incidents = [i for i in scan_all(table("Incidents")) if any(d in i["stoppedDevices"] for d, _ in stoppers)]
    mine = {i["incidentId"] for i in incidents}
    alerts = [a for a in scan_all(table("AlertsSent")) if a["deviceId"] in ids and a["incidentId"] in mine]
    per_device = Counter(a["deviceId"] for a in alerts)
    decisions = [d for d in scan_all(table("Decisions")) if d["incidentId"] in mine and int(d["tsDevice"].split("#")[0]) >= began]
    reasons = Counter(",".join(d["determiningPolicies"]) or "(no permit matched)" for d in decisions if d["decision"] == "DENY")

    print(f"run {run}: {len(movers)} moving vehicles + 2 stopped, {args.seconds} s, {errors} failed publishes")
    print(f"incidents: {[(i['level'], i['status']) for i in incidents]}")
    print(f"vehicles warned: {len(per_device)} of {len(movers)}; warned more than once by this run's incident: {sum(1 for c in per_device.values() if c > 1)}")
    print(f"refusals by reason: {dict(reasons.most_common(5))}")
    open_confirmed = [i for i in incidents if i["level"] == "CONFIRMED" and i["status"] == "OPEN"]
    ok = errors == 0 and len(open_confirmed) == 1 and len(per_device) > 0 and all(c == 1 for c in per_device.values())
    print("OK   no failures, ONE confirmed incident from the two stops, every warned car warned once" if ok else "FAIL see the lines above")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
