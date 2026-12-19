# Kohra Alert

**When a vehicle stops suddenly in fog, every phone behind it hears a spoken warning within seconds.**

*Kohra* is the Hindi word for fog. Built for the WeMakeDevs x AWS **Winter Hacks**, December 2026.

> Status (19 Dec 2026): **deployed and tested on real AWS (Mumbai, ap-south-1).** Honest scope up front: the drives are replayed traces and the other vehicles are simulated; nothing has been tested in a moving vehicle, and live GPS was tested only on an emulator (see Known limits). A real tablet's replayed stop
> got the spoken warning for two stopped vehicles simulated from a laptop; a laptop-only run of scenario I1 got
> the alert to the phone behind and refused the other carriageway. **Recorded cloud-only latency** was 113 ms median and 283 ms p95 (50 trials); a separate **20-run, two-device Wi-Fi replay** recorded 984 ms median and 1,563 ms p95 stop-to-sound (range 662–2,424 ms). These are small, replay-based results, not measurements from driving. See
> [docs/latency.md](docs/latency.md). Advisory only: Kohra Alert does not replace safe driving and can miss stops.

![tests](https://github.com/codebyAtharva09/pilestop/actions/workflows/tests.yml/badge.svg)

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
`python scripts/abuse_check.py` (five attacks, all stopped), `python scripts/load_test.py` (50 vehicles at once). The tests
need no AWS account: see "Run the tests" below.

## The five judging criteria, and where each is answered

| Criterion (from the hackathon page) | Where to look |
|---|---|
| Idea and impact | [The problem](#the-problem), [What it does](#what-it-does), and [docs/ADOPTION.md](docs/ADOPTION.md) (how many drivers it takes, with no pilot done) |
| Built on AWS | [Architecture](#architecture) and [docs/AWS_EVIDENCE.md](docs/AWS_EVIDENCE.md): IoT Core, Lambda, DynamoDB, Step Functions, EventBridge, Cognito, API Gateway, S3, Polly, CloudWatch, Cedar, all deployed from code (CDK) |
| Design and usability | [The app](#the-app): one tap to start, spoken and full-screen warning, nothing to configure |
| Execution | [Run the checks](#start-here-for-reviewers) and [docs/latency.md](docs/latency.md). What is simulated is listed in [What's real and what's simulated](#whats-real-and-whats-simulated) |
| Demo video | Linked in the submission form |

## The app

Left to right: Fog Drive running (speed, GPS, network and fog risk, with the fog line showing what a nearby airport measured), the full-screen warning, and the map after a warning with the distance to the stopped vehicles counting down. The first screen is from a real Android phone and the other two are from an Android emulator, both connected to the deployed AWS stack. The stopped vehicles were simulated, and the drives are replayed.

![The app: Fog Drive, the warning, and the map](docs/img/screens.png)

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
2. A rule on the phone detects a **sudden stop**: at least 50 km/h held for 10 s, then 10 km/h or less within 4 s
   (or 40 km/h to 5 km/h held for 10 s), with good GPS, away from toll plazas, fuel stations and rest areas.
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
| Cloud-only alert time, backend receives confirming stop to alert publish (50 warm trials; does not include phones or network) | p50 113 ms; p95 283 ms; range 59–300 ms |
| Phone-to-phone stop-to-sound, two devices replaying traces over Wi-Fi (20 recorded runs; see [measurement method and limits](docs/latency.md)) | p50 984 ms; p95 1,563 ms; range 662–2,424 ms |
| False alerts in the negative tests (N1 to N5) | not measured yet |

Fog gate backtest on the Nuh and Mathura mornings: run `python scripts/fog_backtest.py > docs/backtest.csv`. It is
model forecast output, not an observation.

## Reliability and security, and how each claim was checked

| Claim | How it was checked |
|---|---|
| A phone can only use its own topics (CDK test on the IAM policy), and cannot choose how long its data is kept. | `npm test -w infra`; `python scripts/abuse_check.py` against the live stack |
| Impossible or stale messages (latitude 999, 9,000 km/h, 6 minutes old) are dropped by the IoT rules; a stop of an unknown type creates nothing. | `scripts/abuse_check.py`: 5 of 5 attacks failed on the live stack |
| Two vehicles that stop at the same moment make one confirmed incident, not two weak ones. | Found by `scripts/load_test.py` (50 vehicles), fixed, unit test added, load test rerun |
| An SOS from a car that is standing still is accepted (GPS wobble does not hide its heading). | Found on two real devices, fixed, unit tests added, then re-checked on the devices |
| A malformed or oversized stop event, or one bad stored position, is refused or skipped and logged; it cannot crash the function or stop other phones being warned. | Unit tests that fail without the fix; smoke test and a real phone run after deploying |
| The fog line shows what an airport really measured, and a missing or old report changes nothing. | Unit tests on the METAR reader and the gate; the live function was run and the phone showed `airport VIAG sees 1800 m` |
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
| The Android app played the warning from the deployed stack in a 20-run, two-device Wi-Fi replay (tablet sends the stop/SOS; Realme phone replays the following vehicle and plays the warning). | The phone-to-phone run used replayed traces, not live driving; it is a small sample and mobile data was not tested. Live GPS stop detection was tested only on an emulator (see Known limits). |
| Sudden-stop rules, exclusion zones, clock sync, road projection, targeting and the refusal policies, all unit-tested. | **Only two ~10.7 km stretches work** (a Delhi-Mumbai Expressway stretch about 14 km from Nuh town, and a Yamuna Expressway stretch about 16 km from Mathura city; they are **not** the 2025 crash sites). The carriageways are the real roads from OpenStreetMap; the service road and the toll, fuel and rest points are synthetic placeholders. Anywhere else the app does nothing. |
| Fog forecasts come from Open-Meteo (model output, not observations). | **Replay data is synthetic:** the drives and the extra vehicles are simulated. |
| English voice clips rendered with Amazon Polly (Kajal). | **The patrol receiver is simulated:** we found no public NHAI / 1033 / Dial 112 patrol API. |

## Known limits

- It only helps vehicles that carry the app.
- **Live GPS has been tested only on an emulator, and only for sharp stops.** `scripts/gps_drive_test.py` feeds an emulator a drive through its own location system. A sudden stop (75 km/h to 0 in a second) made the phone publish a stop and the cloud open a real (`replay=false`) incident: passed in 2 of 3 attempts (the failed attempt was not explained). Braking over 3 seconds failed, because the emulator smooths speed so that the drop takes about 8 s and neither stop rule fires. Real phones may smooth less; we have not measured one, and nothing has been tested on a moving vehicle. The thresholds (`dropWithinS` 4 s) may need loosening once there is real-vehicle data.
- A sudden stop is not proof of a crash; a single stop triggers only a chime (`POSSIBLE`) until a second stop or SOS confirms it.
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
3. Render the voice clips: `python scripts/render_clips.py --region ap-south-1`
4. Build and install: `cd android && ./gradlew :app:assembleDebug`, then
   `adb install -r app/build/outputs/apk/debug/app-debug.apk`
5. Check the backend without a phone: `python scripts/cloud_smoke.py`
6. With the phone: finish setup, tap **START FOG DRIVE**, tap **Replay as approaching vehicle**, and within a few
   seconds run `python scripts/cloud_smoke.py --drive-device`. The warning plays about 80 s after the tap.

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

TODO(story, task T6): the hackathon rules require every AI coding tool the team used to be listed here, truthfully.

## Credits and licence

Geohash and Cedar are used as published; the SigV4/MQTT connection is the AWS IoT Device SDK for Java v2. The maps are
MapLibre with Esri imagery and street tiles (credited on screen). Fog forecasts are from Open-Meteo and airport reports from aviationweather.gov. Road shapes are © OpenStreetMap contributors, available under the Open Database Licence (ODbL, https://www.openstreetmap.org/copyright), and `data/NOTICE.md` says which files carry that licence; `replay/build_corridors_osm.py` rebuilds them. MIT licence for our own code, see LICENSE.
