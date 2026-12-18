"""Replay simulator: runs the REAL decision code against scripted vehicles.

What is real: sudden-stop detection, refusal gate, road snapping, incident levels,
targeting, fog gate, policy rules (the Python mirror of the Cedar policy, checked
against the real Cedar engine in tests) and the Hindi messages.

What is simulated: the vehicles, their movement and their arrival times; the
network (zero latency here; measured latency comes from tools/latency_test.py); and
the highway patrol recipient. Scenario assumptions are listed in each scenario file
and copied into every result so they are never lost.

One tick = one second. Phones report once per second, like Fog Drive.
"""
from __future__ import annotations

import json
import statistics
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any, Optional

from . import incident as inc_mod
from . import messages
from .config import DEFAULTS, Thresholds
from .detect import Sample, SuddenStopDetector
from .fog import fog_armed
from .geo import Polyline
from .incident import Incident, StopRecord
from .models import Report
from .policy import AlertContext, decide_alert, decide_patrol
from .refusal import check_report
from .roads import RoadNetwork, load_corridor
from .targeting import Skip, Target, assess_vehicle

KMH = 1000.0 / 3600.0


@dataclass
class Vehicle:
    device_id: str
    road_id: str
    speed_kmh: float
    arrive_at_tail_s: Optional[float] = None   # when it would reach the stopped queue at speed
    start_chainage_m: Optional[float] = None   # alternative: where it is at t=0 (other carriageway)
    # filled in by the simulator
    arrival_s: Optional[float] = None
    alerted_at_s: Optional[float] = None
    alert_distance_m: Optional[float] = None


@dataclass
class Scenario:
    name: str
    corridor_path: Path
    road_id: str
    tail_chainage_m: float
    visibility_m: float
    stopper_id: str
    stopper_speed_kmh: float
    stop_at_s: float
    decel_s: float
    sos_at_s: Optional[float]
    duration_s: int
    vehicles: list[Vehicle]
    assumptions: list[str] = field(default_factory=list)

    @classmethod
    def load(cls, path: str | Path) -> "Scenario":
        path = Path(path)
        d = json.loads(path.read_text(encoding="utf-8"))
        stop = d["stopper"]
        return cls(
            name=d["name"], corridor_path=(path.parent / d["corridor"]).resolve(),
            road_id=d["road_id"], tail_chainage_m=d["tail_chainage_m"],
            visibility_m=d["fog"]["visibility_m"], stopper_id=stop["device_id"],
            stopper_speed_kmh=stop["speed_kmh"], stop_at_s=stop["stop_at_s"], decel_s=stop["decel_s"],
            sos_at_s=d.get("sos_at_s"), duration_s=d["duration_s"],
            vehicles=[Vehicle(**v) for v in d["vehicles"]], assumptions=d.get("assumptions", []))


@dataclass
class SimResult:
    scenario: str
    assumptions: list[str]
    log: list[dict[str, Any]]
    vehicles: list[Vehicle]
    incident: Optional[Incident]

    @property
    def arriving(self) -> list[Vehicle]:
        return [v for v in self.vehicles if v.arrive_at_tail_s is not None]

    def spare_seconds(self, v: Vehicle) -> Optional[float]:
        """Seconds between the alert and the moment the vehicle would reach the queue."""
        if v.alerted_at_s is None or v.arrival_s is None:
            return None
        return v.arrival_s - v.alerted_at_s

    def summary(self) -> dict[str, Any]:
        arriving = self.arriving
        warned = [v for v in arriving if (self.spare_seconds(v) or -1) > 0]
        spares = sorted(self.spare_seconds(v) for v in warned)
        return {
            "arriving": len(arriving),
            "warned_before_reaching_stop": len(warned),
            "not_warned_in_time": [v.device_id for v in arriving if v not in warned],
            "spare_seconds_min": spares[0] if spares else None,
            "spare_seconds_median": statistics.median(spares) if spares else None,
            "wrong_direction_alerts": [v.device_id for v in self.vehicles
                                       if v.arrive_at_tail_s is None and v.alerted_at_s is not None],
        }


def _position(line: Polyline, chainage: float) -> tuple[float, float, float]:
    """(lat, lon, heading) at a chainage, heading = travel direction of that stretch."""
    c = max(0.0, min(line.length_m - 1.0, chainage))
    lat, lon = line.point_at(c)
    lat2, lon2 = line.point_at(c + 1.0)
    from .geo import bearing_deg
    return lat, lon, bearing_deg(lat, lon, lat2, lon2)


def run(sc: Scenario, th: Thresholds = DEFAULTS, epoch0: float = 1_800_000_000.0) -> SimResult:
    network, zones = load_corridor(sc.corridor_path, th)
    line = network.carriageways[sc.road_id].polyline
    log: list[dict[str, Any]] = []

    def emit(t: float, kind: str, **kw):
        log.append({"t": t, "type": kind, **kw})

    emit(0, "scenario", name=sc.name, visibility_m=sc.visibility_m, assumptions=sc.assumptions)
    armed = fog_armed(sc.visibility_m, False, th)
    emit(0, "fog_gate", visibility_m=sc.visibility_m, armed=armed)

    brake_dist = sc.stopper_speed_kmh * KMH * sc.decel_s / 2.0
    stop_start_chainage = sc.tail_chainage_m - brake_dist
    v_stop = sc.stopper_speed_kmh * KMH
    for v in sc.vehicles:
        if v.arrive_at_tail_s is not None:
            v.arrival_s = v.arrive_at_tail_s

    detector = SuddenStopDetector(th)
    incident: Optional[Incident] = None
    alerted: set[str] = set()
    patrol_sent = False

    for tick in range(0, sc.duration_s + 1):
        t = float(tick)
        now = epoch0 + t

        # --- stopper: drives, brakes hard, stands still ---------------------------------
        if t < sc.stop_at_s:
            s_ch, s_speed = stop_start_chainage - v_stop * (sc.stop_at_s - t), sc.stopper_speed_kmh
        elif t < sc.stop_at_s + sc.decel_s:
            dt = t - sc.stop_at_s
            s_speed = sc.stopper_speed_kmh * (1 - dt / sc.decel_s)
            s_ch = stop_start_chainage + v_stop * dt - 0.5 * (v_stop / sc.decel_s) * dt * dt
        else:
            s_ch, s_speed = sc.tail_chainage_m, 0.0
        lat, lon, hdg = _position(line, s_ch)
        stopper_report = Report(sc.stopper_id, lat, lon, s_speed, hdg, 6.0, now)

        ev = detector.push(Sample(t=t, speed_kmh=s_speed, accuracy_m=6.0, lat=lat, lon=lon,
                                  heading_deg=hdg,
                                  decel_ms2=(v_stop / sc.decel_s) if sc.stop_at_s <= t <= sc.stop_at_s + sc.decel_s else 0.0))
        if ev is not None:
            emit(t, "stop_detected", device=sc.stopper_id, from_kmh=round(ev.from_speed_kmh, 1),
                 drop_s=round(ev.drop_s, 1), avg_decel_ms2=round(ev.avg_decel_ms2, 1),
                 stopped_at_s=ev.t, confidence=ev.confidence)
            stop_report = Report(sc.stopper_id, lat, lon, 0.0, ev.heading_deg, 6.0, now)
            gate = check_report(stop_report, now, network, zones, th, check_zones=True)
            if not gate.ok:
                emit(t, "refusal", device=sc.stopper_id, reason=gate.reason, detail=gate.detail)
            else:
                rec = StopRecord(sc.stopper_id, now, gate.match.chainage_m)
                if incident is not None and inc_mod.can_join(incident, gate.match.road_id, rec, th):
                    incident = inc_mod.add_stop(incident, rec, th)
                else:
                    incident = inc_mod.open_incident("sim-incident-1", gate.match.road_id, rec, th)
                emit(t, "incident", id=incident.incident_id, level=incident.level,
                     chainage_m=round(rec.chainage_m))

        if sc.sos_at_s is not None and tick == int(sc.sos_at_s) and incident is not None:
            incident = inc_mod.add_sos(incident, th)
            emit(t, "sos", device=sc.stopper_id)
            emit(t, "incident", id=incident.incident_id, level=incident.level,
                 chainage_m=round(incident.tail_chainage_m))

        if incident is None or incident.level == inc_mod.CLOSED:
            continue

        # --- every other vehicle reports its position; the backend targets ----------------
        reports: list[tuple[Vehicle, Report]] = []
        for v in sc.vehicles:
            if v.arrive_at_tail_s is not None:
                ch = sc.tail_chainage_m - v.speed_kmh * KMH * (v.arrive_at_tail_s - t)
                if ch > sc.tail_chainage_m:          # already past the queue: stop tracking
                    continue
                vl = line
            else:
                vl = network.carriageways[v.road_id].polyline
                ch = v.start_chainage_m + v.speed_kmh * KMH * t
            if ch < 0:
                continue                             # has not entered the corridor yet
            la, lo, hd = _position(vl, ch)
            reports.append((v, Report(v.device_id, la, lo, v.speed_kmh, hd, 8.0, now)))

        for v, rep in reports:
            if v.device_id in alerted:
                continue
            r = assess_vehicle(incident, rep, network, now, alerted, th)
            if isinstance(r, Skip):
                if r.reason not in ("NOT_UPSTREAM", "OUT_OF_RADIUS"):
                    # these two are normal while traffic approaches; log the rest once
                    if not any(e["type"] == "skip" and e.get("device") == v.device_id
                               and e["reason"] == r.reason for e in log):
                        emit(t, "skip", device=v.device_id, reason=r.reason, detail=r.detail)
                continue
            assert isinstance(r, Target)
            ctx = AlertContext(fog_armed=armed, fog_drive_on=False, same_carriageway=True,
                               upstream=True, already_alerted=False)
            decision = decide_alert(ctx)
            if not decision.allow:
                emit(t, "policy_denied", device=v.device_id, reasons=list(decision.reasons))
                continue
            msg = messages.alert(r.distance_m, incident.level)
            alerted.add(v.device_id)
            v.alerted_at_s, v.alert_distance_m = t, r.distance_m
            emit(t, "alert", device=v.device_id, distance_m=round(r.distance_m),
                 clip=msg["clip"], text_hi=msg["text_hi"], level=incident.level)

        if not patrol_sent and inc_mod.patrol_due(incident, now, th):
            if decide_patrol(incident.level).allow:
                msg = messages.patrol(network.carriageways[incident.road_id].name,
                                      incident.tail_chainage_m / 1000.0,
                                      network.carriageways[incident.road_id].towards,
                                      len(incident.stopped_devices),
                                      int((now - incident.opened_at) // 60) or 1)
                emit(t, "patrol_message", text_en=msg["text_en"], text_hi=msg["text_hi"],
                     recipient="SIMULATED highway patrol")
                patrol_sent = True

        reason = inc_mod.should_close(incident, {sc.stopper_id: s_speed}, now, th)
        if reason:
            incident = inc_mod.close(incident, now, reason)
            emit(t, "incident_closed", reason=reason)

    return SimResult(sc.name, sc.assumptions, log, sc.vehicles, incident)
