#!/usr/bin/env python3
"""Latency report from the Trials table (TRD 6.8, 10 test L1): DEVICE-TO-DEVICE trials only.

    python scripts/latency_report.py                       # reads the Trials table named in the stack outputs
    python scripts/latency_report.py --file trials.json    # or a saved list of rows
    python scripts/latency_report.py --exclude-joined      # also drop runs that joined an older open incident
    python scripts/latency_report.py > docs/latency.md

Every timestamp in a trial is already phone clock + the ClockSync offset (the app applies it before sending), so
nothing is corrected here. Per trial: end to end = t4 - t0 (stopped phone event to audio on the receiving phone), made of
  to AWS    = t1 - t0   (event sent, backend receives it)
  inside    = t3 - t1   (backend receives it to alert published)
  to sound  = t4 - t3   (alert published to audio start on the receiving phone).

Rows that are left out, and why, are always counted in the report:
  - no clock offset (clockOffsetMs is null): the time sync failed, so the trial cannot be trusted. Always excluded.
  - "joined an older incident": t1 - t0 over 5 s means the stop that confirmed the incident joined one opened earlier, so t0
    belongs to that earlier stop. These are only excluded with --exclude-joined, and are reported either way.
This is a DIFFERENT measurement from `scripts/cloud_latency.py` (server timestamps only, no phone). Do not mix them.

The 20-run figures in docs/latency.md were produced by hand from the Trials table (11 of 31 rows set aside). This script
reports the same counts for the same reasons, but the exclusion there was a manual choice; whether the rows still exist in the
account is checked by running this script against the stack, not by this repository. With no usable trials the report says
"no data"; it never prints a number it has not measured.
"""
import argparse
import json
import math
import sys
from typing import Iterable, Optional

MIN_TRIALS = 50
JOINED_OLDER_MS = 5_000    # t1 - t0 above this: the incident was opened by an earlier stop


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


def summarise(trials: Iterable[dict], exclude_joined: bool = False) -> dict:
    rows = list(trials)
    with_offset = [t for t in rows if t.get("clockOffsetMs") is not None]
    joined = [t for t in with_offset if float(t["t1"]) - float(t["t0"]) > JOINED_OLDER_MS]
    usable = [t for t in with_offset if not (exclude_joined and t in joined)]
    out = _stats([float(t["t4"]) - float(t["t0"]) for t in usable])
    out.update({
        "excluded": len(rows) - len(with_offset),            # no clock offset
        "joined_older": len(joined),
        "joined_excluded": exclude_joined,
        "cloud": _stats([float(t["t3"]) - float(t["t1"]) for t in usable]),   # kept under this name for older callers
        "to_aws": _stats([float(t["t1"]) - float(t["t0"]) for t in usable]),
        "to_sound": _stats([float(t["t4"]) - float(t["t3"]) for t in usable]),
    })
    return out


def render(s: dict, network: Optional[str] = None) -> str:
    def line(label, st):
        if st["n"] == 0:
            return f"| {label} | no data | no data | no data | no data |"
        return f"| {label} | {st['p50']:.0f} ms | {st['p95']:.0f} ms | {st['min']:.0f} ms | {st['max']:.0f} ms |"
    lines = ["# Measured alert latency, device to device", ""]
    if network:
        lines += [f"Network: {network}", ""]
    joined_note = (f"{s['joined_older']} joined an older incident and were left out (--exclude-joined)" if s["joined_excluded"]
                   else f"{s['joined_older']} joined an older incident but are INCLUDED (use --exclude-joined to drop them)")
    lines += [f"Trials used: {s['n']}.   Left out, no clock offset: {s['excluded']}.   {joined_note}.", "",
              "| Measure | p50 | p95 | min | max |", "|---|---|---|---|---|",
              line("Sending phone to AWS (t1 - t0)", s["to_aws"]), line("Inside AWS (t3 - t1)", s["cloud"]),
              line("AWS to sound on the receiving phone (t4 - t3)", s["to_sound"]), line("End to end (t4 - t0)", s), ""]
    if s["n"] < MIN_TRIALS:
        lines.append(f"SMALL SAMPLE: {s['n']} trials, fewer than {MIN_TRIALS}. Quote the median together with the range and the sample size, never as a guarantee.")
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
    ap.add_argument("--exclude-joined", action="store_true", help="drop runs whose stop joined an older open incident (t1 - t0 over 5 s)")
    args = ap.parse_args()
    trials = json.load(open(args.file, encoding="utf-8")) if args.file else _scan_trials()
    sys.stdout.write(render(summarise(trials, args.exclude_joined), args.network))
    return 0


if __name__ == "__main__":
    sys.exit(main())
