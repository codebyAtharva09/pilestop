"""The seams between decision logic and AWS.

Handlers talk to these small interfaces. lambdas/aws.py implements them with boto3;
tests/fakes.py implements them in memory, so every flow is tested without AWS.
"""
from __future__ import annotations

import time
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any, Callable, Optional, Protocol

from kohra.config import DEFAULTS, Thresholds
from kohra.detect import ExclusionZone
from kohra.incident import Incident
from kohra.models import Report
from kohra.policy import AlertContext, PolicyDecision
from kohra.roads import RoadNetwork, load_corridor

import json

DEFAULT_CORRIDOR = Path(__file__).resolve().parents[1] / "kohra" / "data" / "demo_corridor.json"


@dataclass(frozen=True)
class Corridor:
    network: RoadNetwork
    zones: list[ExclusionZone]
    road_segment: dict[str, str]          # road_id -> fog segment id
    fog_segments: list[dict[str, Any]]    # [{segment_id, lat, lon, road_ids}]


def load_corridor_file(path: Path = DEFAULT_CORRIDOR, th: Thresholds = DEFAULTS) -> Corridor:
    network, zones = load_corridor(path, th)
    raw = json.loads(Path(path).read_text(encoding="utf-8"))
    return Corridor(network, zones,
                    {r["road_id"]: r.get("segment_id", r["road_id"]) for r in raw["roads"]},
                    raw.get("fog_segments", []))


class Store(Protocol):
    def get_incident(self, incident_id: str) -> Optional[Incident]: ...
    def put_incident(self, inc: Incident, *, create: bool = False) -> bool:
        """Write the incident. With create=True fail (return False) if it already exists."""
    def open_incidents(self, road_id: str) -> list[Incident]: ...
    def put_refusal(self, device_id: str, reason: str, detail: str, t: float,
                    incident_id: Optional[str] = None) -> None: ...
    def try_put_alert(self, item: dict[str, Any]) -> bool:
        """Record an alert exactly once per (incident, device). False if it already exists."""
    def alerted_devices(self, incident_id: str) -> set[str]: ...
    def get_alert(self, incident_id: str, device_id: str) -> Optional[dict[str, Any]]: ...
    def update_alert(self, incident_id: str, device_id: str, fields: dict[str, Any]) -> None: ...
    def get_fog(self, segment_id: str) -> Optional[dict[str, Any]]: ...
    def put_fog(self, item: dict[str, Any]) -> None: ...
    def recent_positions(self, now: float, max_age_s: float) -> list[Report]: ...
    def get_position(self, device_id: str) -> Optional[Report]: ...
    def list_items(self, kind: str, limit: int) -> list[dict[str, Any]]:
        """kind: incidents | alerts | refusals | fog. Newest first. For the dashboard API."""


class Publisher(Protocol):
    def publish_alert(self, device_id: str, payload: dict[str, Any]) -> None: ...
    def publish_patrol(self, subject: str, text_en: str, text_hi: str) -> None: ...


class Geofences(Protocol):
    def put(self, incident_id: str, ring: list[list[float]]) -> None: ...
    def delete(self, incident_id: str) -> None: ...


class Workflow(Protocol):
    def start(self, incident_id: str) -> None: ...


class Policy(Protocol):
    def check_alert(self, device_id: str, ctx: AlertContext) -> PolicyDecision: ...
    def check_patrol(self, incident_id: str, level: str) -> PolicyDecision: ...


@dataclass
class Context:
    store: Store
    publisher: Publisher
    geofences: Geofences
    workflow: Workflow
    policy: Policy
    corridor: Corridor
    th: Thresholds = DEFAULTS
    clock: Callable[[], float] = field(default=time.time)

    def now(self) -> float:
        return self.clock()
