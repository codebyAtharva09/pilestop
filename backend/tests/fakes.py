"""In-memory stand-ins for the AWS ports, so every Lambda flow runs without AWS."""
from __future__ import annotations

from typing import Any, Iterable, Optional

from kohra.geohash import encode
from kohra.incident import Incident
from kohra.models import Report
from kohra.policy import AlertContext, PolicyDecision, PolicyUnavailable, decide_alert, decide_patrol
from lambdas.ports import Context, Corridor
from tests.helpers import network

T0 = 1_800_000_000.0


class MemoryStore:
    def __init__(self):
        self.incidents: dict[str, Incident] = {}
        self.extras: dict[str, dict[str, Any]] = {}
        self.refusals: list[dict[str, Any]] = []
        self.alerts: dict[tuple[str, str], dict[str, Any]] = {}
        self.fog: dict[str, dict[str, Any]] = {}
        self.devices: dict[str, dict[str, Any]] = {}
        self.positions: dict[str, tuple[str, Report]] = {}

    # ---- the Store port
    def get_incident(self, incident_id):
        return self.incidents.get(incident_id)

    def put_incident(self, inc, *, create=False, extra=None):
        if create and inc.incident_id in self.incidents:
            return False
        self.incidents[inc.incident_id] = inc
        if extra:
            self.extras.setdefault(inc.incident_id, {}).update(extra)
        return True

    def open_incidents(self, road_id):
        return [i for i in self.incidents.values() if i.road_id == road_id and i.level != "CLOSED"]

    def put_refusal(self, device_id, reason, detail, t, incident_id=None):
        self.refusals.append({"device_id": device_id, "reason": reason, "detail": detail, "t": t,
                              "incident_id": incident_id})

    def try_put_alert(self, item):
        key = (item["incident_id"], item["device_id"])
        if key in self.alerts:
            return False
        self.alerts[key] = dict(item)
        return True

    def alerted_devices(self, incident_id):
        return {d for (i, d) in self.alerts if i == incident_id}

    def get_alert(self, incident_id, device_id):
        return self.alerts.get((incident_id, device_id))

    def update_alert(self, incident_id, device_id, fields):
        self.alerts[(incident_id, device_id)].update(fields)

    def put_device(self, item):
        self.devices[item["device_id"]] = item

    def get_fog(self, segment_id):
        return self.fog.get(segment_id)

    def put_fog(self, item):
        self.fog[item["segment_id"]] = item

    def recent_positions(self, cells: Iterable[str], now, max_age_s):
        cells = set(cells)
        return [r for (cell, r) in self.positions.values()
                if cell in cells and now - r.fix_time <= max_age_s]

    def list_items(self, kind, limit):
        src = {"incidents": [{"incident_id": i.incident_id, "level": i.level, "road_id": i.road_id}
                             for i in self.incidents.values()],
               "alerts": list(self.alerts.values()), "refusals": list(self.refusals),
               "fog": list(self.fog.values())}[kind]
        return src[:limit]

    # ---- test helper
    def put_position(self, r: Report):
        self.positions[r.device_id] = (encode(r.lat, r.lon), r)


class FakePublisher:
    def __init__(self):
        self.alerts: list[tuple[str, dict[str, Any]]] = []
        self.patrol: list[tuple[str, str, str]] = []

    def publish_alert(self, device_id, payload):
        self.alerts.append((device_id, payload))

    def publish_patrol(self, subject, text_en, text_hi):
        self.patrol.append((subject, text_en, text_hi))


class FakeSnapper:
    """snapped=None means 'service unavailable'; a (lat, lon) is returned as-is."""
    def __init__(self, snapped: Optional[tuple[float, float]] = None):
        self.snapped, self.calls = snapped, []

    def snap(self, trace):
        self.calls.append(trace)
        return self.snapped


class FakeWorkflow:
    def __init__(self):
        self.started: list[str] = []

    def start(self, incident_id):
        self.started.append(incident_id)


class FakePolicy:
    """Uses the Python mirror of the Cedar policy; can be told to be unreachable."""
    def __init__(self, down=False):
        self.down = down

    def check_alert(self, device_id: str, ctx: AlertContext) -> PolicyDecision:
        if self.down:
            raise PolicyUnavailable("policy service unreachable")
        return decide_alert(ctx)

    def check_patrol(self, incident_id: str, level: str) -> PolicyDecision:
        if self.down:
            raise PolicyUnavailable("policy service unreachable")
        return decide_patrol(level)


class Clock:
    def __init__(self, t=T0):
        self.t = t

    def __call__(self):
        return self.t

    def advance(self, s):
        self.t += s


def make_ctx(*, snapper=None, policy=None, zones=(), fog_visibility_m: Optional[float] = None):
    clock = Clock()
    store = MemoryStore()
    corridor = Corridor(network(), list(zones), {"nb": "seg", "sb": "seg"},
                        [{"segment_id": "seg", "lat": 28.1, "lon": 77.0, "road_ids": ["nb", "sb"]}])
    if fog_visibility_m is not None:
        store.put_fog({"segment_id": "seg", "visibility_m": fog_visibility_m, "updated_at": clock()})
    ctx = Context(store=store, publisher=FakePublisher(), snapper=snapper or FakeSnapper(),
                  workflow=FakeWorkflow(), policy=policy or FakePolicy(),
                  corridor=corridor, clock=clock)
    return ctx, clock
