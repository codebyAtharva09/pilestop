#!/usr/bin/env python3
"""Drive the REAL GPS pipeline of an Android emulator, then ask the cloud what it decided.

The in-app replay buttons feed recorded fixes straight into the detector. This test does not: it sends one GPS fix a second to
the emulator's location system (console `geo fix`), so the phone's own location provider, speed and heading handling, background
service and detector are all in the path, exactly as on a drive. It plays a trace of a vehicle at 75 km/h that brakes hard
and stops (data/traces/dme-nuh/A_stop.csv), then reads DynamoDB to see whether the backend opened an incident there.

    python scripts/gps_drive_test.py --adb /path/to/adb --serial emulator-5554 [--region ap-south-1]

RESULTS (19 Dec 2026), both observed:
  default (sharp stop, 75 km/h to 0 in one second): PASS. The backend opened a NEW incident with replay=false at the stop
  point, so GPS, the phone's location handling, the service, the stop rule, MQTT and the cloud all worked on live fixes.
  --gradual (the trace's 3-second braking): FAIL, and that is a finding. The emulator's fused location smooths speed:
  braking from 75 km/h reads 57, 50, 21, 0.2 km/h over about 8 s, so the "drop to 10 km/h within 4 s" rule and the
  "hold" rule (which needs a 40 km/h fix just before the slow stretch) both stay silent. Real phones may smooth less;
  that is not measured. See "Known limits" in the README.

Wait 5 minutes between runs (the phone ignores a second stop for 2 minutes, and a second stop near an open incident joins it
instead of creating a new one, which this script would report as a failure). Start Fog Drive on the emulator first (setup done, location allowed). Uses your AWS developer credentials to read only.
"""
import argparse
import csv
import subprocess
import sys
import time
from pathlib import Path

from ddbscan import scan_all

ROOT = Path(__file__).resolve().parents[1]


def load(path: Path) -> list[dict]:
    with path.open(encoding="utf-8") as f:
        return [{"lat": float(r["lat"]), "lon": float(r["lon"]), "kmh": float(r["speedKmh"]),
                 "hdg": float(r["headingDeg"] or 0)} for r in csv.DictReader(f)]


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--adb", required=True)
    ap.add_argument("--serial", default="emulator-5554")
    ap.add_argument("--region", default="ap-south-1")
    ap.add_argument("--stack", default="KohraAlert")
    ap.add_argument("--gradual", action="store_true", help="play the trace's 3-second braking instead of a sharp stop")
    ap.add_argument("--trace", default=str(ROOT / "data" / "traces" / "dme-nuh" / "A_stop.csv"))
    a = ap.parse_args()
    import boto3
    ddb = boto3.resource("dynamodb", region_name=a.region)
    cf = boto3.client("cloudformation", region_name=a.region)
    tables = {r["LogicalResourceId"]: r["PhysicalResourceId"]
              for r in cf.describe_stack_resources(StackName=a.stack)["StackResources"] if r["ResourceType"] == "AWS::DynamoDB::Table"}
    inc_table = ddb.Table(next(v for k, v in tables.items() if k.startswith("DataIncidents")))
    before = {i["incidentId"] for i in scan_all(inc_table)}

    pts = load(Path(a.trace))
    if not a.gradual:  # keep the 75 km/h part, then stop dead in one second
        fast = [p for p in pts if p["kmh"] >= 70]
        pts = fast + [dict(fast[-1], kmh=0.0)] * 25
    stop = pts[-1]
    print(f"playing {len(pts)} s of GPS into {a.serial}: {pts[0]['kmh']:.0f} km/h, then stopping at {stop['lat']:.4f},{stop['lon']:.4f}")
    for p in pts + [pts[-1]] * 6:  # hold the stop a little longer
        t0 = time.time()
        # emulator console: geo fix <lon> <lat> <altitude> <satellites> <speed in knots>
        subprocess.run([a.adb, "-s", a.serial, "emu", "geo", "fix", f"{p['lon']:.7f}", f"{p['lat']:.7f}", "200", "12",
                        f"{p['kmh'] / 1.852:.1f}"], capture_output=True, text=True)
        time.sleep(max(0, 1 - (time.time() - t0)))

    print("waiting for the backend ...")
    deadline = time.time() + 40
    while time.time() < deadline:
        for i in scan_all(inc_table):
            if i["incidentId"] in before:
                continue
            lat, lon = float(i.get("lat", 0)), float(i.get("lon", 0))
            if abs(lat - stop["lat"]) < 0.01 and abs(lon - stop["lon"]) < 0.01:
                print(f"OK: a NEW incident was opened by the emulator's own GPS: level {i.get('level')}, replay={i.get('replay')}")
                return 0
        time.sleep(3)
    print("FAIL: no new incident near the stop; check that Fog Drive is running, and the emulator's location setting")
    return 1


if __name__ == "__main__":
    sys.exit(main())
