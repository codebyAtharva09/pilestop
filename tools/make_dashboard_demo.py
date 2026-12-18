#!/usr/bin/env python3
"""Build the dashboard's replay data from the scenarios and their decision logs.

    python replay/run_replay.py replay/scenarios/*.json --write replay/results
    python tools/make_dashboard_demo.py

Everything shown in replay mode is SIMULATED and the dashboard says so. The decisions in
the event log come from the real backend code; the vehicles are scripted.
"""
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "backend"))

from kohra.roads import load_corridor  # noqa: E402
from kohra.sim import Scenario  # noqa: E402
from kohra.zone import upstream_zone  # noqa: E402

SCENARIOS = ["demo_two_phones", "nuh_pileup", "nuh_pileup_sos"]
TITLES = {
    "demo_two_phones": "Two-phone demo (phone A stops, phone B behind it)",
    "nuh_pileup": "Nuh pile-up replay, no SOS (1 km zone)",
    "nuh_pileup_sos": "Nuh pile-up replay, with SOS (3 km zone)",
}


def main() -> None:
    out = ROOT / "dashboard" / "demo"
    out.mkdir(parents=True, exist_ok=True)
    for name in SCENARIOS:
        sc = Scenario.load(ROOT / "replay" / "scenarios" / f"{name}.json")
        raw = json.loads((ROOT / "replay" / "scenarios" / f"{name}.json").read_text(encoding="utf-8"))
        events = [json.loads(line) for line in
                  (ROOT / "replay" / "results" / f"{name}.jsonl").read_text(encoding="utf-8").splitlines()]
        net, _ = load_corridor(sc.corridor_path)
        radius = 3000.0 if sc.sos_at_s is not None else 1000.0
        ring = upstream_zone(net.carriageways[sc.road_id].polyline, sc.tail_chainage_m, radius)
        data = {
            "title": TITLES[name], "incident_label": "sim-incident-1", "road_id": sc.road_id,
            "tail_chainage_m": sc.tail_chainage_m, "visibility_m": sc.visibility_m,
            "duration_s": sc.duration_s, "stopper": raw["stopper"], "vehicles": raw["vehicles"],
            "assumptions": sc.assumptions, "zone": ring, "events": events,
        }
        (out / f"{name}.json").write_text(json.dumps(data, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")
        print(f"wrote dashboard/demo/{name}.json ({len(events)} events)")
    (out / "index.json").write_text(json.dumps({"scenarios": SCENARIOS}) + "\n", encoding="utf-8", newline="\n")


if __name__ == "__main__":
    main()
