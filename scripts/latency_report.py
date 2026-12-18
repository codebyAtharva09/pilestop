#!/usr/bin/env python3
"""Latency report from the Trials table (TRD 6.8, 10 test L1).

    python scripts/latency_report.py                       # reads the Trials table named in the stack outputs
    python scripts/latency_report.py --file trials.json    # or a saved list of rows
    python scripts/latency_report.py > docs/latency.md

Every timestamp in a trial is already phone clock + the ClockSync offset (the app applies it before sending), so
nothing is corrected here:  end-to-end = t4 - t0 (stopped phone event to audio on the receiving phone) and
cloud = t3 - t1 (backend receives it to alert published). Trials whose clockOffsetMs is null are counted as
"excluded" and left out of the percentiles: a wrong number is worse than a missing one. With no usable trials the
report says "no data"; it never prints a number it has not measured.
"""
import argparse
import json
import math
import sys
from typing import Iterable, Optional

MIN_TRIALS = 50


def percentile(values: list[float], p: float) -> float:
    """Nearest-rank percentile: the result is always one of the measured values."""
    if not values:
        raise ValueError("no values")
    if not 0 < p <= 100:
        raise ValueError("p must be in (0, 100]")
    xs = sorted(values)
    return xs[max(1, math.ceil(p / 100.0 * len(xs))) - 1]


def _stats(values: list[float]) -> dict:
    if not values:
        return {"n": 0, "p50": None, "p95": None, "min": None, "max": None}
    return {"n": len(values), "p50": percentile(values, 50), "p95": percentile(values, 95), "min": min(values), "max": max(values)}


def summarise(trials: Iterable[dict]) -> dict:
    rows = list(trials)
    usable = [t for t in rows if t.get("clockOffsetMs") is not None]
    e2e = [float(t["t4"]) - float(t["t0"]) for t in usable]
    cloud = [float(t["t3"]) - float(t["t1"]) for t in usable]
    out = _stats(e2e)
    out.update({"excluded": len(rows) - len(usable), "cloud": _stats(cloud)})
    return out


def render(s: dict, network: Optional[str] = None) -> str:
    def line(label, st):
        if st["n"] == 0:
            return f"| {label} | no data | no data | no data | no data |"
        return f"| {label} | {st['p50']:.0f} ms | {st['p95']:.0f} ms | {st['min']:.0f} ms | {st['max']:.0f} ms |"
    lines = ["# Measured alert latency", ""]
    if network:
        lines += [f"Network: {network}", ""]
    lines += [f"Trials used: {s['n']}   excluded (no clock offset): {s['excluded']}", "",
              "| Measure | p50 | p95 | min | max |", "|---|---|---|---|---|",
              line("End to end (t4 - t0)", s), line("Cloud only (t3 - t1)", s["cloud"]), ""]
    if s["n"] < MIN_TRIALS:
        lines.append(f"NOT ENOUGH TRIALS: {s['n']} of {MIN_TRIALS}. Do not quote these numbers.")
    return "\n".join(lines) + "\n"


def _scan_trials() -> list[dict]:
    import boto3
    cf = boto3.client("cloudformation")
    res = cf.describe_stack_resources(StackName="KohraAlert")["StackResources"]
    table = next(r["PhysicalResourceId"] for r in res if r["ResourceType"] == "AWS::DynamoDB::Table" and "Trials" in r["LogicalResourceId"])
    ddb = boto3.client("dynamodb")
    items, kw = [], {"TableName": table}
    while True:
        resp = ddb.scan(**kw)
        items += resp.get("Items", [])
        if "LastEvaluatedKey" not in resp:
            break
        kw["ExclusiveStartKey"] = resp["LastEvaluatedKey"]
    from boto3.dynamodb.types import TypeDeserializer
    d = TypeDeserializer()
    return [{k: (float(v) if hasattr(v, "as_integer_ratio") and not isinstance(v, bool) else v) for k, v in ((k, d.deserialize(v)) for k, v in it.items())} for it in items]


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--file")
    ap.add_argument("--network", default=None, help="e.g. '4G (Jio)'")
    args = ap.parse_args()
    trials = json.load(open(args.file, encoding="utf-8")) if args.file else _scan_trials()
    sys.stdout.write(render(summarise(trials), args.network))
    return 0


if __name__ == "__main__":
    sys.exit(main())
