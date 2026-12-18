"""The messages. Hindi is stored in Devanagari in messages.json; English is for the
dashboard and README. Wording says "vehicles stopped", never "crash": a sudden stop
is not always a crash, but in fog any stop on the carriageway is a hazard.

Driver alerts are pre-recorded with Amazon Polly (Kajal) and cached on the phone, one
clip per 100 m distance bucket and incident level, so the warning plays instantly with
no network call. A single POSSIBLE stop gets softer wording ("may be stopped"): one
unconfirmed stop should not trigger an urgent warning that could cause harsh braking.
The wording says "reduce speed", never "brake".
"""
from __future__ import annotations

import json
from pathlib import Path
from typing import Any

_TEXT: dict[str, dict[str, str]] = json.loads(
    Path(__file__).with_name("messages.json").read_text(encoding="utf-8"))

BUCKET_M = 100
MIN_BUCKET_M = 100
MAX_BUCKET_M = 3000


def distance_bucket(distance_m: float) -> int:
    """Round to the nearest 100 m, clamped to the clips we record (100..3000)."""
    b = int(distance_m / BUCKET_M + 0.5) * BUCKET_M
    return max(MIN_BUCKET_M, min(MAX_BUCKET_M, b))


LEVELS = ("possible", "confirmed")


def clip_name(level: str, distance_bucket_m: int) -> str:
    return f"alert_{level.lower()}_{distance_bucket_m:04d}"


def all_alert_clips() -> list[tuple[str, int, str]]:
    """(clip name, distance, level) for every clip the Polly script must generate."""
    return [(clip_name(lv, d), d, lv) for lv in LEVELS
            for d in range(MIN_BUCKET_M, MAX_BUCKET_M + 1, BUCKET_M)]


def alert(distance_m: float, level: str = "CONFIRMED") -> dict[str, Any]:
    lv = "confirmed" if level.upper() == "CONFIRMED" else "possible"
    b = distance_bucket(distance_m)
    t = _TEXT[f"alert_{lv}"]
    return {"distance_m": b, "clip": clip_name(lv, b), "level": lv.upper(),
            "text_hi": t["hi"].format(distance=b), "text_en": t["en"].format(distance=b)}


def fixed(key: str) -> dict[str, str]:
    """fog_drive_on or sos_confirmed."""
    return {"clip": key, "text_hi": _TEXT[key]["hi"], "text_en": _TEXT[key]["en"]}


def patrol(road: str, km: float, direction: str, n_vehicles: int, minutes: int) -> dict[str, str]:
    kw = dict(road=road, km=f"{km:.1f}", direction=direction, n=n_vehicles, minutes=minutes)
    return {"text_hi": _TEXT["patrol"]["hi"].format(**kw), "text_en": _TEXT["patrol"]["en"].format(**kw)}
