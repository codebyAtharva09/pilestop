# AWS evidence

Read from the deployed stack `KohraAlert` in `ap-south-1` on 18 Dec 2026 18:30 UTC by `scripts/aws_evidence.py` (read only). Account ids, endpoints and the API address are masked.

Stack status: **UPDATE_COMPLETE**, last updated 18 Dec 2026 18:27 UTC.

This is a snapshot of the account at the time above. It shows what is deployed, not what is in the repository: compare the last-updated time with the latest commit, and regenerate it after any deploy. The 19 Dec code changes (alert retry, first warning before Step Functions, stricter input checks, fog freshness states) are **not** in this snapshot.

## What is deployed

| Resource type | Count |
|---|---|
| ApiGatewayV2::Api | 1 |
| ApiGatewayV2::Integration | 1 |
| ApiGatewayV2::Route | 3 |
| ApiGatewayV2::Stage | 1 |
| CloudWatch::Alarm | 8 |
| Cognito::IdentityPool | 1 |
| Cognito::IdentityPoolRoleAttachment | 1 |
| DynamoDB::Table | 6 |
| IAM::Policy | 11 |
| IAM::Role | 12 |
| IoT::TopicRule | 3 |
| Lambda::EventInvokeConfig | 1 |
| Lambda::Function | 7 |
| Lambda::Permission | 4 |
| Logs::LogGroup | 5 |
| S3::Bucket | 1 |
| S3::BucketPolicy | 1 |
| Scheduler::Schedule | 2 |
| StepFunctions::StateMachine | 1 |

## Lambda functions

| Function | Runtime | Memory | Timeout | Code size | Last changed |
|---|---|---|---|---|---|
| Api | nodejs22.x | 512 MB | 10 s | 1498 KB | 2026-12-18 |
| Archive | nodejs22.x | 512 MB | 60 s | 1497 KB | 2026-12-18 |
| Candidate | nodejs22.x | 512 MB | 20 s | 1509 KB | 2026-12-18 |
| FogGate | nodejs22.x | 512 MB | 30 s | 1502 KB | 2026-12-18 |
| Targets | nodejs22.x | 512 MB | 30 s | 1507 KB | 2026-12-18 |

(Two more functions are CDK helpers for the S3 clean-up and the IoT endpoint lookup, left out here.)

## IoT rules (what every phone message passes through)

- `kohra_ack`: `SELECT *, topic(2) AS deviceId, t4 - t0 AS e2eMs, t3 - t1 AS cloudMs FROM 'v1/+' WHERE t4 >= t0 AND t4 - t0 < 3600000`
- `kohra_pos`: `SELECT *, topic(2) AS deviceId, floor(timestamp() / 1000) + 300 AS expiresAt FROM 'v1/+' WHERE lat >= -90 AND lat <= 90 AND lon >= -180 AND lon <= 180 AND speedKmh >= 0 AND speedKmh <= 400 AND accM >= 0 AND abs(ts - timestamp()) <= 300000`
- `kohra_stop`: `SELECT *, topic(2) AS deviceId FROM 'v1/+' WHERE lat >= -90 AND lat <= 90 AND lon >= -180 AND lon <= 180 AND (type = 'STOP' OR type = 'SOS') AND abs(t0 - timestamp()) <= 300000`

## DynamoDB tables

| Table | Billing | Items (approximate) | Expiry (TTL) |
|---|---|---|---|
| AlertsSent | PAY_PER_REQUEST | 184 | ENABLED |
| Decisions | PAY_PER_REQUEST | 946 | ENABLED |
| FogGate | PAY_PER_REQUEST | 2 | DISABLED |
| Incidents | PAY_PER_REQUEST | 95 | ENABLED |
| Positions | PAY_PER_REQUEST | 0 | ENABLED |
| Trials | PAY_PER_REQUEST | 3 | DISABLED |

DynamoDB refreshes the item count about every six hours, so it can lag. Positions expire after 5 minutes, so it is usually near zero.

## Alarms

8 alarms: {'OK': 8}.

| Alarm | State |
|---|---|
| CandidateErrors | OK |
| CandidateThrottles | OK |
| CloudP95 | OK |
| E2EP95 | OK |
| FogGateErrors | OK |
| FogGateThrottles | OK |
| TargetsErrors | OK |
| TargetsThrottles | OK |

## Step Functions

State machine type STANDARD; the last 100 executions: {'SUCCEEDED': 98, 'RUNNING': 2}.

## Archive bucket

3 hourly files, 689 KB; files expire after 7 days; all four public-access blocks on: True.

## Public read-only API (live answer)

`GET /status` returned:

```json
{
  "service": "kohra-alert",
  "fog": [
    {
      "corridorId": "dme-nuh",
      "source": "open-meteo",
      "armed": false,
      "visibilityM": 3200,
      "validAt": "2026-12-18T23:00:00+05:30",
      "observed": {
        "observedAt": "2026-12-18T18:00:00.000Z",
        "station": "VIDP",
        "visibilityM": 3200
      }
    },
    {
      "corridorId": "yew-mathura",
      "source": "open-meteo",
      "armed": false,
      "visibilityM": 1200,
      "validAt": "2026-12-18T23:00:00+05:30",
      "observed": {
        "observedAt": "2026-12-18T17:30:00.000Z",
        "station": "VIAG",
        "visibilityM": 1200
      }
    }
  ],
  "lastHour": {
    "decisions": 200,
    "allowed": 13,
    "denied": 187,
    "incidents": 5
  },
  "note": "Fog forecast is model output (Open-Meteo), not an observation. Replayed drives are labelled replay."
}
```

## How to check this yourself

```
aws cloudformation describe-stack-resources --stack-name KohraAlert --region ap-south-1
python scripts/cloud_smoke.py
python scripts/abuse_check.py
python scripts/load_test.py
```
