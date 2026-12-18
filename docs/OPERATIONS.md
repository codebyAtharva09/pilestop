# Operating Kohra Alert

How to see what the deployed stack is doing and what to do when something looks wrong. Every query below was run
against the live stack in `ap-south-1`.

## Where to look

| I want to know | Look here |
|---|---|
| Is anything failing? | CloudWatch alarms (`CandidateErrors`, `TargetsErrors`, the `...Throttles` ones, latency) |
| What happened to one incident? | CloudWatch Logs Insights, the query below |
| Why was a phone not warned? | The `Decisions` table or `GET /decisions` on the public API: every ALLOW and DENY has its reason |
| How is the whole thing doing right now? | `GET /status` on the public API, and `python scripts/aws_evidence.py` |
| Is the fog gate working? | `GET /status`: the `fog` list shows the forecast and the airport reading |

## Logs Insights queries

Select the log groups of the `Candidate` and `Targets` functions (`/aws/lambda/KohraAlert-FnCandidate...`,
`...FnTargets...`) and run:

Trace one incident from its first stop to its close:

```
fields @timestamp, evt, level, why, sent, denied, candidates, deviceId
| filter incidentId = "<incident id>"
| sort @timestamp asc
```

Every refused stop and why:

```
fields @timestamp, reason, type, deviceId
| filter evt = "stop_refused"
| stats count() by reason
```

Incidents that closed, and why (`POSSIBLE_TIMEOUT`, `MAX_AGE`, `VEHICLES_MOVING_AGAIN`):

```
fields @timestamp, incidentId, level, why, ageS
| filter evt = "incident_closed"
| sort @timestamp desc
```

Alerts sent per targeting run:

```
fields @timestamp, incidentId, candidates, sent, denied
| filter evt = "targets_run" and sent > 0
| sort @timestamp desc
```

The events are `stop_refused`, `incident_created`, `incident_updated`, `incident_merged`, `targets_run` and
`incident_closed`. A log line never contains coordinates or a full device id (only the last six characters).

## Things that looked like bugs and were not

- **A test fails right after a deploy.** IoT rule changes take about a minute to reach every message server. Wait a
  minute, then retest.
- **A second warning for the same road.** An incident from an earlier test can still be open on the same stretch (a
  confirmed incident stays open until its stopped vehicles drive off, or 20 minutes). Each incident warns a phone once.
- **"POSSIBLE then CONFIRMED" is two warnings.** That is the one allowed upgrade: a soft chime, then the spoken warning.
- **Two test runs within two minutes share one incident.** A second run's stops join the first run's open incident, so its
  phone is warned about a pile-up confirmed earlier, and the printed time looks long. Wait two minutes between runs.
- **Fewer concurrent runs than expected.** The account allows 10 Lambda executions at once. It caps cost too.

## Known sharp edges

- The public API scans the Decisions and Incidents tables for the last hour. That is fine at demo size; at fleet size it
  needs a time-ordered index instead of a scan.
- The first alert after a quiet spell takes about 0.4 s longer (a Lambda cold start).
- Positions are stored for 5 minutes, but DynamoDB can take a few days to physically erase expired items.
