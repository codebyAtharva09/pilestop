# Kohra Alert

**Stop the second crash.** A warning for the drivers behind a vehicle that has just stopped in fog.

![tests](https://github.com/codebyAtharva09/pilestop/actions/workflows/tests.yml/badge.svg)

> Say Ramesh drives a truck on the Yamuna Expressway at 5 am in December. Two kilometres ahead, a car has stopped and
> Ramesh cannot see it. If that car and the truck both run Kohra Alert, Ramesh is told before the car comes into view.
>
> (Ramesh is an illustration, not a user we have. No driver has trialled the app yet.)

*Kohra* is the Hindi word for fog. Android app and AWS backend, built for the WeMakeDevs x AWS **Winter Hacks**,
December 2026. Advisory only: it does not replace safe driving and can miss stops. The drives in our demo are replayed
and nothing has been tested in a moving vehicle.

## What happens, moment by moment

| Moment | What the drivers behind get | What does it on AWS |
|---|---|---|
| A phone ahead stops hard | A soft chime, "Traffic ahead may be slow" | IoT Core, Lambda, DynamoDB |
| A second stop, or the stopped driver sends SOS | A spoken warning, a full-screen distance, a marker on the map | Lambda, Step Functions, IoT Core |
| You are on the other carriageway | Nothing, and the refusal is logged with its reason | Cedar policy, DynamoDB |
| Your GPS is poor or the road match is ambiguous | Nothing, and the reason is logged | Cedar policy, DynamoDB |
| A stopped driver reports fog | The warning says a driver has reported fog | IoT Core, Lambda |
| Every 15 minutes | The app shows forecast and airport visibility for each road | EventBridge Scheduler, Lambda |
| The stopped vehicles move again | The incident closes | Step Functions, Lambda |

## Start here (for reviewers)

| I want to see | Go to |
|---|---|
| What is really running on AWS, read from the account | [docs/AWS_EVIDENCE.md](docs/AWS_EVIDENCE.md) |
| Everything live on one screen | The CloudWatch dashboard `KohraAlert` in the AWS console (ap-south-1): alarms, stop-to-sound latency, function activity, the incident log |
| How fast it is, with how each number was measured | [docs/latency.md](docs/latency.md) |
| What was attacked, load-tested and fixed, and how each claim was checked | [Reliability and security](#reliability-and-security-and-how-each-claim-was-checked) |
| What is real and what is simulated | [What's real and what's simulated](#whats-real-and-whats-simulated) |
| The writeup, and the AWS Builder Center post | [submission/WRITEUP.md](submission/WRITEUP.md), [submission/BLOG.md](submission/BLOG.md) |

Run the checks yourself against a deployed stack: `python scripts/cloud_smoke.py` (a phone warned, another refused),
`python scripts/abuse_check.py` (six cases: five refused or dropped, one forged expiry accepted but corrected by the server), `python scripts/load_test.py` (50 vehicles at once). The tests
need no AWS account: see "Run the tests" below.

## Status and measured speed

> Status (19 Dec 2026): **deployed and tested on real AWS (Mumbai, ap-south-1).** Honest scope up front: the drives are replayed traces and the other vehicles are simulated; nothing has been tested in a moving vehicle, and live GPS was tested only on an emulator (see Known limits). A real tablet's replayed stop
> got the spoken warning for two stopped vehicles simulated from a laptop; a laptop-only run of scenario I1 got
> the alert to the phone behind and refused the other carriageway. **Recorded cloud-only latency** was 113 ms median and 283 ms p95 (50 trials); a separate **20-run, two-device Wi-Fi replay** recorded 984 ms median and 1,563 ms p95 stop-to-sound (range 662–2,424 ms). These are small, replay-based results, not measurements from driving. See
> [docs/latency.md](docs/latency.md). Advisory only: Kohra Alert does not replace safe driving and can miss stops.

## The five judging criteria, and where each is answered

| Criterion (from the hackathon page) | Where to look |
|---|---|
| Idea and impact | [The problem](#the-problem), [What it does](#what-it-does), and [docs/ADOPTION.md](docs/ADOPTION.md) (how many drivers it takes, with no pilot done) |
| Built on AWS | [Architecture](#architecture) and [docs/AWS_EVIDENCE.md](docs/AWS_EVIDENCE.md): IoT Core, Lambda, DynamoDB, Step Functions, EventBridge, Cognito, API Gateway, S3, Polly, CloudWatch, Cedar, all deployed from code (CDK) |
| Design and usability | [The app](#the-app): one tap to start, spoken and full-screen warning, nothing to configure |
| Execution | [Run the checks](#start-here-for-reviewers) and [docs/latency.md](docs/latency.md). What is simulated is listed in [What's real and what's simulated](#whats-real-and-whats-simulated) |
| Demo video | Linked in the submission form |

## The app

> **Status of this section (19 Dec 2026):** the app merges a teammate's map-first screen with our warning changes. The newest home screen is a warning-first card ("Stop the second crash", one **Start Fog Drive** button, search behind an icon). It builds, but it has **not yet been checked on a phone**, and the screenshots below show the home screen before it.

<img src="docs/img/ui-splash.png" width="200"> <img src="docs/img/ui-home.png" width="200"> <img src="docs/img/ui-settings.png" width="200">

Left to right: the launch splash, the home screen (a dark map with the monitored expressway drawn in green, a destination search, quick chips for petrol pumps, hospitals and rest areas, 3D and layers buttons, and the Fog Drive sheet with a Start button), and the Map and appearance sheet (appearance, **warning voice: English or Hindi**, map type, perspective, overlays such as "Supported expressways"). These are screenshots from a real Android phone (Realme, Android 13); the status bar was cropped out. They show no warning and no drive.

What the screen does, and how well that is checked:

- **Fog Drive** (the Start / Stop sheet): sends the phone's position and detects sudden stops. Status dots for Fog Drive, GPS, network and fog forecast. *Checked by eye on the phone and by unit tests.*
- **Coverage and fog status:** a single fog statement for the road the phone is on or the route it plans, with distinct states: low, high, stale (a stale HIGH still says it was high), not received, unavailable (Fog Drive off or not connected), match uncertain, and "Outside monitored coverage: fog warnings cover two expressways only". Missing or doubtful data is never shown as "low". *Unit tests (CoverageFogTest and others); the outside-coverage text was seen on a phone in an earlier build.*
- **Warning:** the spoken clip, the warning card and the stopped vehicles marked on the map with the approximate distance. *Seen on a real phone on the merged build on 19 Dec with a replayed drive and the live backend: full-screen warning, distance counting down, and the alarm sound started (by the audio system's record, not by ear).*
- **Navigation:** search, route planning and turn-by-turn. This came with the teammate's branch and is covered by its unit tests. *We have not tried it on a phone and it is not part of the claim.*
- **Test tools:** a folded "Testing and diagnostics" panel (debug builds) with the replay buttons used in the demo. *See `docs/DEMO_RUNBOOK.md`.*

The warning on the merged build, from a real phone on 19 December (replayed drive, live AWS backend):

<img src="docs/img/ui-warning-merged.png" width="240">

Earlier build, for the warning itself (before the map-first screen): Fog Drive running, the full-screen warning, and the map after a warning with the distance counting down. The first of those three screens is from a real Android phone and the other two are from an Android emulator, both connected to the deployed AWS stack. The stopped vehicles were simulated, and the drive was replayed, not driven.

![The earlier build: Fog Drive, the warning, and the map](docs/img/screens.png)

## The problem

In dense fog one crash on an expressway becomes a chain collision, because drivers behind cannot see stopped
vehicles until it is too late.

- 15 Dec 2025, Delhi-Mumbai Expressway near Nuh: about 18 vehicles collided within 15 minutes, visibility 10-15 m,
  per an NHAI official. Reports of vehicle counts and deaths vary (18 to 20+ vehicles, 2 to 4 dead).
- 16 Dec 2025, Yamuna Expressway near Mathura: first reports 13 dead and 35 injured; a later toll was 19 dead and
  80 injured (Hindustan Times, 18 Dec 2025).
- Fog-related crashes in India: 34,266 in 2023 (14,617 deaths) and 33,955 in 2024 (15,115 deaths), MoRTH
  *Road Accidents in India*, Table 3.8. Re-open the table before quoting.

Every figure and its link is in [docs/SOURCES.md](docs/SOURCES.md). We never claim lives saved.

## What it does

1. The Android app (Fog Drive, started with one tap) sends the phone's position once a second.
2. A rule on the phone detects a **sudden stop**: at least 50 km/h held for 10 s, then 10 km/h or less within 4 s,
   with good GPS, away from toll plazas, fuel stations and rest areas. **Gradual braking is not detected**
   ([docs/DETECTION_ENVELOPE.md](docs/DETECTION_ENVELOPE.md)).
3. AWS matches the stop to the carriageway, opens an incident (POSSIBLE, then CONFIRMED by a second stop or an SOS) and finds
   the phones **behind it on the same carriageway**.
4. A **Cedar policy** decides each alert (Amazon Verified Permissions, or the open-source Cedar engine in the
   demo; see the status section). It **refuses** when unsure: poor GPS, the
   wrong or an ambiguous road, Fog Drive off, or an alert already sent. If a dependency fails, nothing is sent. Every
   ALLOW and DENY is logged with the policy that decided it.
5. The phone plays a cached English clip (or, if the driver switches the voice on the main screen, a Hindi one) (Amazon Polly, Kajal, Indian English) on the alarm stream with the screen off. A single
   unconfirmed stop gets a soft chime only, never an urgent voice.

Why not Google Maps or NHAI-Jio? They warn about delays and known risk zones; this warns the vehicles behind a stop
that happened seconds ago. See the research notes in docs/SOURCES.md.

## Fog evidence and stopped vehicles

These are two separate facts. A stopped vehicle never proves fog, and fog never proves why a vehicle stopped, so no
warning names a cause. Under "Vehicles stopped ahead" the app says one of:

| Evidence, fresh, for the road the driver is on | What it says |
|---|---|
| Nothing readable | Fog conditions unknown |
| Forecast or airport report, neither under 1,000 m | No current fog evidence |
| Model forecast under 1,000 m | Fog is forecast |
| Airport report under 1,000 m, observed within 2 h | The named airport, about 55 km away, reports low visibility |
| One vehicle near the stop reported fog | A driver has reported fog |
| Two signals, or two vehicles | Several signals point to fog |

A driver report is made only when stopped, keeps the place where it was made, lasts 30 minutes and counts within 1 km of
the stop. It is a claim from an unauthenticated demo identity: it can be faked, and several identities can fake several.
A warning is sent once per vehicle per incident, so a report made after it does not change it.
Status: unit tested and deployed on 19 Dec. **The report path has not been exercised live or on a second phone.** A report
counts only while the reporter stays stopped near the spot.

## Architecture

```
 Android phone (Kotlin)                     AWS ap-south-1 (Mumbai)
 ----------------------                    --------------------------------------------------------------
 FogDriveService (foreground, location)
  FusedSource | ReplaySource                $aws/rules/kohra_pos/v1/{id} --IoT rule--> DynamoDB Positions
  StopDetector -- stop/SOS --MQTT/WSS-->    $aws/rules/kohra_stop/v1/{id} --IoT rule--> Lambda candidate
  MqttClient (IoT Device SDK v2)                 |  SnapToRoads (Location Routes), corridor projection
  AlertPlayer (cached Polly mp3)                 |  create / confirm incident (DynamoDB, versioned)
  ClockSync (SNTP) <---- kohra/alert/{id} <------+- Lambda targets: geohash query, SnapToRoads for candidates,
                                                 |     Verified Permissions (Cedar) BatchIsAuthorized,
 ack with t0..t4 -------------------------->    |     AlertsSent (one alert per vehicle), Decisions (every reason)
 $aws/rules/kohra_ack/v1/{id} -> Trials + CloudWatch metrics (E2E and cloud latency)
                                              Step Functions (Standard): wait 5 s -> targets -> loop until CLOSED
                                              EventBridge Scheduler (15 min) -> fog-gate Lambda -> kohra/fog/{corridor}
                                              Cognito, CDK (everything above)
                                              S3 (hourly decision-log archive) + API Gateway (public read-only view)
```

In the demo deployment SnapToRoads is off and Cedar runs inside the Lambdas (see the status section).

The same thing as a picture (GitHub draws it from the text below):

```mermaid
flowchart LR
  subgraph Phones["Android phones (Kotlin)"]
    A["Phone A: sudden stop or SOS"]
    B["Phone B: warning, voice and map"]
  end
  subgraph AWS["AWS ap-south-1"]
    IOT["IoT Core<br/>rules check every message"]
    POS[("DynamoDB<br/>Positions")]
    CAND["Lambda: candidate<br/>make or join an incident"]
    SFN["Step Functions<br/>re-check every 5 s"]
    TGT["Lambda: targets<br/>who is behind, Cedar policy"]
    DEC[("DynamoDB<br/>Incidents, Alerts, Decisions")]
    FOG["Lambda: fog gate<br/>every 15 min, Open-Meteo"]
    API["API Gateway + Lambda<br/>public read-only view"]
    S3[("S3<br/>hourly decision archive")]
    COG["Cognito<br/>short-lived credentials"]
  end
  A -- "stop / SOS (t0)" --> IOT
  A -- "position, 1 per second" --> IOT
  IOT --> POS
  IOT -- "valid stops only" --> CAND
  CAND --> DEC
  CAND --> SFN
  SFN --> TGT
  CAND --> TGT
  POS --> TGT
  TGT --> DEC
  TGT -- "warning (t3)" --> IOT
  IOT -- "kohra/alert/phone" --> B
  FOG -- "retained forecast" --> IOT
  COG -. "credentials" .-> A
  COG -. "credentials" .-> B
  DEC --> API
  DEC --> S3
```

Hot path: phone A stop (t0) -> IoT rule -> `candidate` (t1) -> incident updated (t2) -> `targets` publishes (t3) ->
phone B audio starts (t4). Step Functions is **off** the hot path. **No Amazon Location tracker or geofence** is used:
they are charged per position update (the cost trap at 1 Hz); a CDK test enforces zero Location resources.

## Repository layout

| Path | What |
|---|---|
| `android/` | Kotlin app. `core/` is plain Kotlin (stop detector, messages, clock sync, replay), unit-tested on any JDK. `app/` is the Android module (needs the SDK). |
| `lambdas/` | TypeScript (Node 22) Lambdas: `candidate`, `targets`, `fog-gate`, a read-only `api` and an hourly `archive`, plus corridor maths. Jest tests. |
| `policies/` | Cedar: one permit, seven forbids, schema. Tested with the real Cedar engine. |
| `infra/` | AWS CDK (TypeScript), one stack. Jest assertions on the template. |
| `shared/` | JSON Schemas, fixtures and `config/defaults.json` (every threshold) used by all components. |
| `data/` | Corridors (`dme-nuh`, `yew-mathura`): the real carriageways from OpenStreetMap, plus a synthetic service road and placeholder toll/fuel/rest points. Replay traces are synthetic. |
| `replay/` | Corridor and trace builders, and `replay.py`, the trial runner for the two phones. |
| `scripts/` | Polly clips, latency report, fog backtest, config writer, cloud test and timing. |

## Run the tests (no AWS account needed)

```
npm install
npm test -w shared        # message schemas and defaults
npm test -w lambdas       # corridor, targeting, Cedar policies, candidate, targets, fog gate
npm test -w infra         # CDK template assertions (synthesises with esbuild)
python -m pytest replay/tests scripts/tests
cd android && ./gradlew :core:test      # Kotlin core; the :app module needs the Android SDK
```

What is really running in the AWS account, read from the account itself, is in [docs/AWS_EVIDENCE.md](docs/AWS_EVIDENCE.md)
(regenerate it with `python scripts/aws_evidence.py`; ids are masked).

## What is built, and what is not (honest status)

**Status at a glance** (implemented = in the repository; deployed = running in the AWS account; tested = checked by an automated or recorded test; simulated = replayed or invented data):

| Part | Implemented | Deployed | Tested | Simulated or limited |
|---|---|---|---|---|
| Stop rule on the phone, road matching, targeting, Cedar refusal policies | yes | yes | unit tests, live smoke test | replayed drives; thresholds untested on a real vehicle |
| Android app, map-first UI (a teammate's screens plus our changes): Fog Drive, coverage and fog states, Hindi voice choice, warning, first-run setup | yes | n/a | 302 core tests; warning seen on a real phone on 19 Dec with a replayed drive | the newest warning-first home screen has not been checked on a phone; navigation, search and route planning are the teammate's and untested by us; UI never used by someone outside the team |
| Android app, earlier screens (before the merge): Fog Drive, warning, map with distance | yes (earlier commits) | n/a | warning proven on replayed drives on a phone, a tablet and an emulator | replaced by the merged UI above |
| First warning before Step Functions, outbox retry for alerts, stricter input checks, fog freshness (UNAVAILABLE and stale states) | yes (19 Dec) | yes, deployed 19 Dec; smoke and abuse checks passed after it | unit tests; the failure paths have not been forced live |
| Public read-only API, hourly archive, alarms, dashboard | yes | yes | unit and CDK tests; checked live | read-only, no coordinates |
| Latency: 113 ms cloud only (50 trials); 984 ms phone to phone (20 runs) | yes | yes | measured on 18 Dec | Wi-Fi, replayed traces, small sample |
| Live GPS | test script only | n/a | passed for a sharp stop on an emulator (2 of 3 attempts) | gradual braking was missed; no real vehicle |
| Mobile-data run, moving-vehicle run, user trial | no | no | no | planned, not done |


- **Deployed to AWS ap-south-1** (CDK): IoT Core, Lambda, DynamoDB, Step Functions, EventBridge, Cognito,
  CloudWatch. `python scripts/cloud_smoke.py` drives the deployed stack and checks the decisions.
- **Verified so far on the deployed stack:** the alert reaches the phone behind on the same carriageway
  (`confirmed_2000`), the phone on the other carriageway is refused with `F-WRONG-CARRIAGEWAY`, a tablet's replayed
  stop opened a POSSIBLE incident and its SOS made one CONFIRMED.
- **Cedar runs with the open-source Cedar engine inside the Lambdas** (`policyEngine=local`), the same 8 policy files,
  because a new Free-plan AWS account has no Amazon Verified Permissions subscription. With a subscription, deploy
  without that flag and it uses Verified Permissions.
- **SnapToRoads is switched OFF in the demo** (`snapMode=off`): our own corridor projection (12 m, 30 degrees) and the refusal
  gate do the road matching instead, on the real OpenStreetMap carriageways. They still run, and refuse when unsure.
- **The Android app** builds (debug APK) and runs on a tablet, with a world map (MapLibre, free satellite or street
  tiles) showing the vehicle and, after a warning, where the stopped vehicles are about to be. In a replayed drive the tablet, acting as the vehicle
  behind, got the full-screen warning ("2000 m ahead") from the deployed stack; the two stopped vehicles were
  simulated from a laptop (`python scripts/cloud_smoke.py --drive-device`). Not run on a moving vehicle.
- **Public read-only view** (API Gateway, HTTP API, throttled to 5 requests a second): `GET /status` (fog forecast and the
  last hour's counts), `GET /decisions` and `GET /incidents`. No coordinates, no names, only a short anonymous label for
  each phone. **An hourly archive** copies the decision log to a private S3 bucket that deletes files after 7 days. Both
  can only read the tables; neither can change an alert.
- The GitHub workflow runs the Kotlin tests on Amazon Corretto 17.
- The recorded two-device phone-to-phone run has 20 Wi-Fi replay trials; a 50-trial phone-to-phone run and a mobile-data test have not been done. The 50-trial result below is cloud-only and does not include either phone's network or audio playback.

### Measured numbers

| Number | Value |
|---|---|
| **Cloud only** (server timestamps: backend receives the stop to alert published), p50 / p95, 50 warm trials on 18 Dec | 113 ms / 283 ms. This is not what a driver experiences: no phone and no mobile network are in it. |
| **Phone to phone** (stop to sound), median / p95, 20 of 31 rows (11 set aside, reasons in `docs/latency.md`), two real devices on one Wi-Fi network, replaying traces | 984 ms / 1,563 ms (min 662 ms, max 2,424 ms). Small sample; the stop time can be up to 1 s older than the SOS tap. These raw rows were selected by hand and are not regenerated by `scripts/latency_report.py` unless you run it against the account's Trials table. |
| Mobile data, a moving vehicle | not measured |
| False alerts in a real vehicle | not measured (the negative scenarios N1 to N5 are replayed traces, in `replay/tests`) |

Fog gate backtest on the Nuh and Mathura mornings: run `python scripts/fog_backtest.py > docs/backtest.csv`. It is
model forecast output, not an observation.

## Reliability and security, and how each claim was checked

| Claim | How it was checked |
|---|---|
| A phone can only use its own topics (CDK test on the IAM policy), and cannot choose how long its data is kept. | `npm test -w infra`; `python scripts/abuse_check.py` against the live stack |
| Impossible or stale messages (latitude 999, 9,000 km/h, 6 minutes old) are dropped by the IoT rules; a stop of an unknown type creates nothing; a forged expiry time is accepted but overwritten by the server's own TTL. | `scripts/abuse_check.py`, six cases on the live stack: five refused or dropped, one (the expiry) accepted and neutralised |
| Two vehicles that stop at the same moment make one confirmed incident, not two weak ones. | Found by `scripts/load_test.py` (50 vehicles), fixed, unit test added, load test rerun |
| An SOS from a car that is standing still is accepted (GPS wobble does not hide its heading). | Found on two real devices, fixed, unit tests added, then re-checked on the devices |
| A malformed, oversized or out-of-range stop event (text where a number belongs, latitude 95, a trace of 11 fixes, a trace running backwards in time, an unknown type, `replay` as text) is refused as MALFORMED and logged; one bad stored position is skipped. Neither can crash the function or stop other phones being warned. | `lambdas/test/validation.test.ts` (67 cases). Deployed 19 Dec |
| The fog line shows what an airport really measured. When neither forecast nor airport can be read, the server publishes an explicit UNAVAILABLE message and the phone shows "Fog status unavailable", never an old reading or "low". A retained message older than 45 minutes, or with a bad timestamp, is shown as out of date. | Unit tests (`lambdas/test/fog-gate.test.ts`, `android/core` FogFreshnessTest). The earlier airport line was run live and the phone showed `airport VIAG sees 1800 m`; the freshness contract was deployed on 19 Dec |
| A failed MQTT publish does not suppress an alert: the alert row is written PENDING, marked SENT only after the publish succeeds, and retried with the same alertId (lease and attempt cap). The phone ignores a repeat of an alertId it already played, but plays a legitimate update (the CONFIRMED voice after the POSSIBLE chime has a new alertId) and drops a late chime after the CONFIRMED warning. After 6 failed tries the alert is logged as `alert_delivery_exhausted`, written to the decision log as `DELIVERY-FAILED` and raises an alarm. This is retry plus idempotent handling, not exactly-once delivery. | `lambdas/test/reliability.test.ts`, `repo.test.ts`, `AlertHandlerTest`, CDK tests. Deployed 19 Dec |
| The first warning does not wait for Step Functions: targeting runs first; a workflow that fails to start is logged (`workflow_start_failed`, counted in a CloudWatch metric), the handler throws so Lambda's async retry (one retry, within 2 minutes) delivers the stop again, and the workflow is started then. A stop that still fails goes to a 7-day SQS queue with an alarm. The execution name is the incident id; for a STANDARD workflow AWS documents that a repeated start with the same name and input returns the existing execution (not verified against the live stack). | `lambdas/test/reliability.test.ts` (six cases) and the CDK tests. Deployed 19 Dec; this path not forced live |
| Every decision says whether it came from a replayed drive. | Unit test; the public `/decisions` page |
| Errors or throttling in any alert-path function raise a CloudWatch alarm (and an email if one is given at deploy time). | CDK test on the template |
| The public API and the archive can only read the tables; the API shows no coordinates and no full device ids. | CDK test on the IAM policies; unit tests on the output; checked on the live API |
| A pile-up that grows over several minutes stays ONE incident, so the cars behind are not warned twice (real drives only; replayed demo takes stay separate). | Unit tests, one of which fails on the old code; live smoke test after deploying |
| A stop or SOS from an identity that never reported a position near it is refused (NO-RECENT-POSITION). This raises the cost of a fake incident; it does not make one impossible (see Known limits). | Unit tests that fail without it; `scripts/abuse_check.py` on the live stack |
| A stop that reaches the function late (AWS retries a throttled call for hours) is refused as STALE, and the function's retry window is capped at 2 minutes. | Unit tests that fail without the fix; the live function refused a 3-hour-old stop; `get-function-event-invoke-config` |
| The production dependencies of the backend have no known vulnerabilities. | `npm audit --omit=dev` on 18 Dec 2026: 0 vulnerabilities (re-run before relying on it) |
| Lambda concurrency is capped by the account at 10, so a flood cannot run up a large Lambda bill. | `aws lambda get-account-settings` |

Not yet covered: a sustained flood of messages (IoT Core rate limits apply but are not tuned), and a vehicle that sends
false stops on purpose (only the two-stop confirmation and the policy gate limit its effect).

## What's real and what's simulated

| Real | Simulated or limited |
|---|---|
| The AWS stack is deployed in ap-south-1 and was driven end to end. | SnapToRoads is off and Cedar runs in the Lambdas, not in Verified Permissions (reasons above). |
| The Android app runs on a tablet and played the warning it got from that stack. | Two physical devices (a tablet and a phone) were used for the phone-to-phone runs, on Wi-Fi, replaying traces. Nothing on a moving vehicle, nothing on mobile data. |
| Sudden-stop rules, exclusion zones, clock sync, road projection, targeting and the refusal policies, all unit-tested. | **Only two ~10.7 km stretches work** (a Delhi-Mumbai Expressway stretch about 14 km from Nuh town, and a Yamuna Expressway stretch about 16 km from Mathura city; they are **not** the 2025 crash sites). The carriageways are the real roads from OpenStreetMap; the service road and the toll, fuel and rest points are synthetic placeholders. Anywhere else no warning works, although the phone still sends its position while Fog Drive is on. |
| Fog forecasts come from Open-Meteo (model output, not observations). | **Replay data is synthetic:** the drives and the extra vehicles are simulated. |
| English voice clips rendered with Amazon Polly (Kajal). | **The patrol receiver is simulated:** we found no public NHAI / 1033 / Dial 112 patrol API. |

## Known limits

- It only helps vehicles that carry the app.
- **Live GPS has been tested only on an emulator, and only for sharp stops.** `scripts/gps_drive_test.py` feeds an emulator a drive through its own location system. A sudden stop (75 km/h to 0 in a second) made the phone publish a stop and the cloud open a real (`replay=false`) incident: passed in 2 of 3 attempts (the failed attempt was not explained). Braking over 3 seconds failed, because the emulator smooths speed so that the drop takes about 8 s and neither stop rule fires. Real phones may smooth less; we have not measured one, and nothing has been tested on a moving vehicle. The thresholds were deliberately not loosened. What they do and do not detect, on synthetic profiles, is in [docs/DETECTION_ENVELOPE.md](docs/DETECTION_ENVELOPE.md): sudden stops of 1 to 6 seconds are detected, gentle braking over 15 seconds or more is not, and a speed signal that a location provider smooths over several seconds is missed. Firm braking from high speed (100 km/h to 0 over 8 to 10 s) also fires, which is why one stop is only a chime.
- A sudden stop is not proof of a crash; a single stop triggers only a chime (`POSSIBLE`) until a second stop or SOS confirms it.
- Only hard stops are caught. A vehicle that slows gently, or was already parked before Fog Drive started, is not detected.
- The warning distance is a band (500, 1000, 2000 or 3000 m), not a measurement: up to 750 m is announced as 500 m.
- A driver's fog report is counted only while that driver stays stopped near the spot.
- Poor GPS (`> 30 m` accuracy or `> 10 s` old) or ambiguous road matching (such as flyovers or parallel service roads) makes the Cedar policy gate withhold the alert.
- Mobile network gaps and aggressive OEM battery managers can interrupt background location and alerts unless the app is whitelisted.
- Android-only (no iPhone app).
- Fog forecasts are unreliable (the Open-Meteo backtest misses the Mathura morning). So the fog gate also reads the nearest airport's real visibility report (Delhi for the Nuh road, Agra for the Mathura road; free public METAR data, ignored when older than two hours) and arms on either. The airports are 56 to 57 km from the two stretches, and the gate only suggests Fog Drive: the driver's manual switch always works.
- **A false pile-up can still be forged.** Phones use anonymous Cognito identities, so anyone who has the app can make identities. A stop or SOS is now refused unless the sending phone has recently reported a position near it (a forged lone message fails, checked live), but an attacker who also forges positions with two identities can still create a confirmed incident. Closing that needs device attestation (Play Integrity) or signed-in fleet accounts, which this prototype does not have.

## Try it

The drive itself takes about 90 seconds; setting up takes longer. You need an AWS account, Node 22, Python, JDK 17,
the Android SDK and one Android phone or tablet with USB debugging.

1. Deploy (Mumbai): `npm install`, then in `infra/` run `npx cdk bootstrap` once and
   `npx cdk deploy -c policyEngine=local -c snapMode=off --outputs-file ../cdk-outputs.json`
2. Write the app config: `python scripts/write_config.py --outputs-file cdk-outputs.json`
3. Render the voice clip: `python scripts/render_clips.py --region ap-south-1` (one generic clip; the repo ships an interim offline-made WAV)
4. Build and install: `cd android && ./gradlew :app:assembleDebug`, then
   `adb install -r app/build/outputs/apk/debug/app-debug.apk`
5. Check the backend without a phone: `python scripts/cloud_smoke.py`
6. With the phone: finish setup, tap **Start** on the Fog Drive sheet, open **Testing and diagnostics** (drag the sheet up) and tap **Replay as approaching vehicle**, then within a few
   seconds run `python scripts/cloud_smoke.py --drive-device`. The warning plays about 80 s after the tap. (The app must be linked to AWS: `android/app/src/main/assets/config.json` is kept out of git and written by step 2. Without it the app says "Not linked to AWS".)

## Cost and clean-up

Everything runs on the AWS Free plan and is billed per use (IoT Core, Lambda, DynamoDB on-demand, Step Functions,
API Gateway, S3, CloudWatch), so an idle stack costs next to nothing. Nothing in the stack is a server that runs all the
time (no EC2, RDS, containers or notebooks). The account's Lambda limit is 10 at once, and the public API is throttled to
5 requests a second.

To remove everything the stack created (tables, functions, the bucket and its files, the API, the alarms):

```
cd infra
npx cdk destroy KohraAlert
```

The one thing it leaves is the CDK bootstrap bucket from `cdk bootstrap`, which is shared by any CDK project in the
account and can be deleted in the S3 console if you do not use CDK again.

## AI coding tools used

The hackathon rules require every AI coding tool the team used to be listed, truthfully.

**Not complete yet.** AI coding tools were used to write much of the code, tests and documentation in this repository. The team must add the full list here before the repository is made public or submitted.

The commit author names in this repository were assigned in rotation, so they do not show who wrote a given change. What each person did is in `submission/WRITEUP.md`, written by that person.

## Credits and licence

Geohash and Cedar are used as published; the SigV4/MQTT connection is the AWS IoT Device SDK for Java v2. The maps are
MapLibre with Esri imagery and street tiles (credited on screen). Fog forecasts are from Open-Meteo and airport reports from aviationweather.gov. Road shapes are © OpenStreetMap contributors, available under the Open Database Licence (ODbL, https://www.openstreetmap.org/copyright), and `data/NOTICE.md` says which files carry that licence; `replay/build_corridors_osm.py` rebuilds them. MIT licence for our own code, see LICENSE.
