#!/usr/bin/env python3
"""Replay runner (TRD 9.1, Build Plan D3): start trials on the two real phones and publish synthetic vehicles.

    python replay/replay.py --scenario I1 --trials 1 --dry-run     # print the schedule, connect to nothing
    python replay/replay.py --scenario I1 --trials 50              # the 50-trial latency run (L1)

What it does for each trial: sends START_REPLAY to phone A and phone B (kohra/control/{deviceId}) with
startAtMs = now + 5 s (both phones correct it by their clock offset, so they start together), and publishes the
synthetic vehicles itself, always with replay=true and synthetic device ids, so they can never be mistaken for
real traffic. It waits 60 s between trials so incidents can close.

Scenarios (traces in data/traces/dme-nuh):
  I1  A stops, a synthetic S1 stops 100 m behind it 45 s later, B approaches from 1.8 km  -> B plays confirmed_2000
  I2  A stops, B starts 700 m behind                                                      -> B gets the chime only
  N1  A stops inside the toll plaza                                                       -> no incident
  N2  B is on the opposite carriageway                                                    -> DENY F-WRONG-CARRIAGEWAY
  N3  B drives the parallel service road                                                  -> DENY F-AMBIGUOUS-ROAD / F-WRONG-CARRIAGEWAY
  N4  A's GPS accuracy is 45 m                                                            -> no incident
  N5  as I1 but Fog Drive is switched OFF on phone B by hand                              -> DENY F-FOG-DRIVE-OFF

Connects to AWS IoT Core with YOUR developer credentials (an IAM user or SSO profile), not Cognito, so it can
publish for synthetic device ids: that profile needs iot:Publish on $aws/rules/kohra_* and kohra/control/* and
iot:Connect. Requires `pip install awsiotsdk`. Everything the synthetic vehicles do is simulated and labelled so.
"""
import argparse
import csv
import json
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
TRACES = ROOT / "data" / "traces" / "dme-nuh"
CORRIDOR = "dme-nuh"
SPACING_S = 60
LEAD_MS = 5_000

# scenario -> (trace for A, trace for B, synthetic vehicles)
SCENARIOS = {
    "I1": ("A_stop", "B_approach", ["S1_second_stop"]),
    "I2": ("A_stop", "B_far_possible", []),
    "N1": ("N1_toll_stop", "B_approach", []),
    "N2": ("A_stop", "N2_opposite", []),
    "N3": ("A_stop", "N3_service_road", []),
    "N4": ("N4_bad_gps", "B_approach", []),
    "N5": ("A_stop", "B_approach", ["S1_second_stop"]),
}


def load_trace(name: str) -> list[dict]:
    with (TRACES / f"{name}.csv").open(encoding="utf-8") as f:
        return [{"t": int(r["tOffsetMs"]), "lat": float(r["lat"]), "lon": float(r["lon"]), "accM": float(r["accM"]),
                 "speedKmh": float(r["speedKmh"]), "headingDeg": float(r["headingDeg"]) if r["headingDeg"] else None}
                for r in csv.DictReader(f)]


def synthetic_id(trial_id: str, name: str) -> str:
    return f"replay-{trial_id}-{name}"


def stop_event(trial_id: str, device: str, rows: list[dict], start_ms: int) -> tuple[int, dict]:
    """(offset ms of the stop, a kohra_stop message) for a synthetic vehicle: its stop is when speed first drops under 5."""
    i = next(k for k, r in enumerate(rows) if r["speedKmh"] < 5)
    r = rows[i]
    trace = [{"ts": start_ms + x["t"], "lat": x["lat"], "lon": x["lon"], "speedKmh": x["speedKmh"], "headingDeg": x["headingDeg"]} for x in rows[max(0, i - 9):i + 1]]
    return r["t"], {"eventId": f"{trial_id}-{device}", "deviceId": device, "type": "STOP", "t0": start_ms + r["t"], "lat": r["lat"],
                    "lon": r["lon"], "accM": r["accM"], "fixAgeMs": 500, "trace": trace, "rule": "DROP_4S", "replay": True}


def build_schedule(scenario: str, trial: int, devices: dict, now_ms: int) -> list[dict]:
    """Everything to do for one trial: [{at_ms, topic, payload, note}], sorted by time."""
    a_trace, b_trace, synth = SCENARIOS[scenario]
    trial_id = f"T{trial:03d}"
    start = now_ms + LEAD_MS
    sched = []
    for who, trace in (("A", a_trace), ("B", b_trace)):
        dev = devices[who]
        sched.append({"at_ms": now_ms, "topic": f"kohra/control/{dev}", "note": f"START_REPLAY {CORRIDOR}/{trace} on phone {who}",
                      "payload": {"cmd": "START_REPLAY", "trialId": trial_id, "traceId": f"{CORRIDOR}/{trace}", "startAtMs": start}})
    for name in synth:
        dev = synthetic_id(trial_id, name)
        off, msg = stop_event(trial_id, dev, load_trace(name), start)
        sched.append({"at_ms": start + off, "topic": f"$aws/rules/kohra_stop/v1/{dev}", "note": f"SIMULATED {name} stops",
                      "payload": msg})
    return sorted(sched, key=lambda s: s["at_ms"])


def run(args) -> int:
    devices = json.loads(Path(args.devices).read_text(encoding="utf-8"))
    if args.scenario == "N5":
        print("N5: switch Fog Drive OFF on phone B by hand, then press Enter.")
        if not args.dry_run:
            input()
    conn = None
    if not args.dry_run:
        from awsiot import mqtt_connection_builder
        from awscrt import auth, mqtt
        creds = auth.AwsCredentialsProvider.new_default_chain()
        conn = mqtt_connection_builder.websockets_with_default_aws_signing(
            endpoint=args.endpoint, region=args.region, credentials_provider=creds, client_id=f"kohra-replay-{int(time.time())}")
        conn.connect().result()
    for n in range(1, args.trials + 1):
        now = int(time.time() * 1000)
        sched = build_schedule(args.scenario, n, devices, now)
        print(f"\ntrial T{n:03d} ({args.scenario}) starts at t+{LEAD_MS // 1000} s")
        for s in sched:
            print(f"  t+{(s['at_ms'] - now) / 1000:5.1f} s  {s['note']}  -> {s['topic']}")
        if conn:
            for s in sched:
                time.sleep(max(0, (s["at_ms"] - int(time.time() * 1000)) / 1000))
                conn.publish(topic=s["topic"], payload=json.dumps(s["payload"]), qos=mqtt.QoS.AT_LEAST_ONCE)[0].result()
            if n < args.trials:
                time.sleep(SPACING_S)
    if conn:
        conn.disconnect().result()
    return 0


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--scenario", required=True, choices=sorted(SCENARIOS))
    ap.add_argument("--trials", type=int, default=1)
    ap.add_argument("--dry-run", action="store_true", help="print the schedule and connect to nothing")
    ap.add_argument("--devices", default=str(ROOT / "replay" / "devices.json"))
    ap.add_argument("--endpoint", help="IoT endpoint (config.json iotEndpoint)")
    ap.add_argument("--region", default="ap-south-1")
    args = ap.parse_args()
    if not Path(args.devices).exists() and args.dry_run:
        args.devices = str(ROOT / "replay" / "devices.example.json")
    return run(args)


if __name__ == "__main__":
    sys.exit(main())
