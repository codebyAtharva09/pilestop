"""Percentiles for the latency numbers. Nearest-rank, no interpolation, so a reported
p95 is always a value that was actually measured."""
from __future__ import annotations

import math
from typing import Iterable, Optional


def percentile(values: Iterable[float], p: float) -> Optional[float]:
    xs = sorted(values)
    if not xs:
        return None
    if not 0 < p <= 100:
        raise ValueError("p must be in (0, 100]")
    rank = max(1, math.ceil(p / 100.0 * len(xs)))
    return xs[rank - 1]


def latency_summary(values_ms: Iterable[float]) -> dict:
    xs = list(values_ms)
    return {"n": len(xs), "p50_ms": percentile(xs, 50), "p95_ms": percentile(xs, 95),
            "min_ms": min(xs) if xs else None, "max_ms": max(xs) if xs else None}
