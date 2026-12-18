#!/usr/bin/env python3
"""Run a replay scenario through the real decision code.

    python replay/run_replay.py replay/scenarios/nuh_pileup.json
    python replay/run_replay.py replay/scenarios/*.json --write replay/results

Prints who was warned and with how many seconds to spare. With --write it also saves
the full decision log (one JSON event per line) so every decision can be replayed
and audited. Re-running gives identical output: there is no randomness.

LABEL: vehicles, their movement and arrival times are simulated; see each
scenario's "assumptions". Network latency is not included.
"""
import argparse
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "backend"))

from kohra.sim import Scenario, run  # noqa: E402


def report(path: Path, out_dir: Path | None) -> dict:
    sc = Scenario.load(path)
    res = run(sc)
    s = res.summary()
    print(f"\n=== {res.scenario}")
    print(f"    arriving vehicles:               {s['arriving']}")
    print(f"    warned before reaching the stop: {s['warned_before_reaching_stop']}")
    print(f"    not warned in time:              {s['not_warned_in_time'] or 'none'}")
    print(f"    seconds to spare (min / median): {s['spare_seconds_min']} / {s['spare_seconds_median']}")
    print(f"    wrong-direction alerts:          {s['wrong_direction_alerts'] or 'none'}")
    print("    assumptions (SIMULATED, read before quoting any number):")
    for a in res.assumptions:
        print(f"      - {a}")
    if out_dir:
        out_dir.mkdir(parents=True, exist_ok=True)
        log_path = out_dir / f"{path.stem}.jsonl"
        with log_path.open("w", encoding="utf-8", newline="\n") as f:
            for e in res.log:
                f.write(json.dumps(e, ensure_ascii=False) + "\n")
        print(f"    decision log: {log_path.relative_to(ROOT) if log_path.is_relative_to(ROOT) else log_path}")
    return {"scenario": res.scenario, "file": path.name, **s, "assumptions": res.assumptions,
            "vehicles": [{"device": v.device_id, "arrival_s": v.arrival_s, "alerted_at_s": v.alerted_at_s,
                          "alert_distance_m": None if v.alert_distance_m is None else round(v.alert_distance_m),
                          "spare_s": res.spare_seconds(v)} for v in res.vehicles]}


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("scenarios", nargs="+", type=Path)
    ap.add_argument("--write", type=Path, metavar="DIR", help="save decision logs and summary.json here")
    args = ap.parse_args()
    summaries = [report(p, args.write) for p in args.scenarios]
    if args.write:
        (args.write / "summary.json").write_text(json.dumps(summaries, indent=2, ensure_ascii=False) + "\n",
                                                 encoding="utf-8", newline="\n")


if __name__ == "__main__":
    main()
