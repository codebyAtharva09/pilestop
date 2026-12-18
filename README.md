# Kohra Alert

**When a vehicle stops suddenly in fog, every phone behind it hears a Hindi warning within seconds.**

*Kohra* is the Hindi word for fog. Built for the WeMakeDevs x AWS **Winter Hacks**, December 2026.

> Status (18 Dec 2026): the code and tests are in this repo. **Nothing has been deployed to AWS yet and no
> latency has been measured**, so this README quotes no latency number. The numbers table below is filled in
> only after the 50-trial run. Advisory only: Kohra Alert does not replace safe driving and can miss stops.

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
3. AWS snaps the stop to the road, opens an incident (POSSIBLE, then CONFIRMED by a second stop or an SOS) and finds
   the phones **behind it on the same carriageway**.
4. A **Cedar policy** (Amazon Verified Permissions) decides each alert. It **refuses** when unsure: poor GPS, the
   wrong or an ambiguous road, Fog Drive off, or an alert already sent. If a dependency fails, nothing is sent. Every
   ALLOW and DENY is logged with the policy that decided it.
5. The phone plays a cached Hindi clip (Amazon Polly, Kajal) on the alarm stream with the screen off. A single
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
                                              EventBridge bus "kohra" -> dash-publisher -> kohra/dash/incidents
                                              Cognito, Amplify Hosting (dashboard), CDK (everything above)
```

Hot path: phone A stop (t0) -> IoT rule -> `candidate` (t1) -> incident updated (t2) -> `targets` publishes (t3) ->
phone B audio starts (t4). Step Functions is **off** the hot path. **No Amazon Location tracker or geofence** is used:
they are charged per position update (the cost trap at 1 Hz); a CDK test enforces zero Location resources.

## Repository layout

| Path | What |
|---|---|
| `android/` | Kotlin app. `core/` is plain Kotlin (stop detector, messages, clock sync, replay), unit-tested on any JDK. `app/` is the Android module (needs the SDK). |
| `lambdas/` | TypeScript (Node 22) Lambdas: `candidate`, `targets`, `fog-gate`, `dash-publisher`, plus corridor maths. Jest tests. |
| `policies/` | Cedar: one permit, seven forbids, schema. Tested with the real Cedar engine. |
| `infra/` | AWS CDK (TypeScript), one stack. Jest assertions on the template. |
| `shared/` | JSON Schemas, fixtures and `config/defaults.json` (every threshold) used by all components. |
| `data/` | Corridors (`dme-nuh`, `yew-mathura`) with exclusions, and replay traces. **Synthetic**, see below. |
| `replay/` | Corridor and trace builders, and `replay.py`, the trial runner for the two phones. |
| `scripts/` | Polly clips, latency report, fog backtest, config writer. |

## Run the tests (no AWS account needed)

```
npm install
npm test -w shared        # message schemas and defaults
npm test -w lambdas       # corridor, targeting, Cedar policies, candidate, targets, fog gate
npm test -w infra         # CDK template assertions (synthesises with esbuild)
python -m pytest replay/tests scripts/tests
cd android && ./gradlew :core:test      # Kotlin core; the :app module needs the Android SDK
```

## What is built, and what is not (honest status)

- Tested here: all of the above suites. The Cedar policies are evaluated with the real Cedar engine; the Lambdas'
  AWS calls are type-checked against the AWS SDK v3 and exercised through fakes.
- **Not run against a real AWS account yet** (deploy, IoT round trip, SnapToRoads on the corridors, Polly in the
  account, Verified Permissions in the account).
- **The Android `app` module has not been compiled or run on a phone.** The pure logic in `android/core` is tested; the
  service, MQTT wiring, audio and screens still need the go/no-go tests below.
- No latency, battery or false-alert measurement exists yet.

### Go/no-go tests (first two hours of the build)

1. Background location: Fog Drive keeps sending fixes for 10 minutes with the screen off on both phones.
2. IoT round trip: phone A publishes, a Lambda republishes, phone B receives, 10 of 10.
3. `python scripts/render_clips.py` returns an mp3 on the account (Polly, Kajal, ap-south-1).
4. SnapToRoads on one hand-made trace near Nuh snaps to the expected carriageway.

### Measured numbers (to be filled in by the 50-trial run)

| Number | Value |
|---|---|
| Alert time p50, stopped phone at rest to audio on phone B | not measured yet |
| Alert time p95 | not measured yet |
| Cloud only p95 (backend receive to publish) | not measured yet |
| False alerts in the negative tests (N1 to N5) | not measured yet |

Fog gate backtest on the Nuh and Mathura mornings: run `python scripts/fog_backtest.py > docs/backtest.csv`. It is
model forecast output, not an observation.

## What's real and what's simulated

“In the repo” means the implementation or design is present in code. It does not mean the system has been deployed or verified in a live demo.

| Real (in the repo) | Simulated or limited |
|---|---|
| Sudden-stop rules, exclusion zones, and clock sync are implemented in `android/core`; the core has unit tests. | **AWS is not deployed.** The Lambdas and CDK stack are in the repo; AWS behavior has not been verified in a live account. |
| Road projection and targeting logic are implemented in `lambdas/`. | **Android app not tested on a phone.** The `android/app` module has not been run on a device. |
| The Cedar refusal policies and decision logging are in `policies/` and the Lambda code. | **Latency not measured.** The 50-trial run has not been completed. |
| Message schemas and shared settings are in `shared/`. | **Road shapes are synthetic:** hand-placed corridor data in `data/corridors/`, not surveyed road data. |
| The AWS stack and Lambda handlers are defined in `infra/` and `lambdas/`. | **Replay data is synthetic:** traces and extra vehicles are simulated; there has been no real-drive recording or highway test. |
| Hindi warning text and the Polly voice rendering script are in `scripts/render_clips.py`. | **Patrol receiver is simulated.** Project research found no public NHAI / 1033 / Dial 112 patrol integration API. |

## Known limits

- It only helps vehicles that carry the app.
- A sudden stop is not proof of a crash; a single stop triggers only a chime (`POSSIBLE`) until a second stop or SOS confirms it.
- Poor GPS (`> 30 m` accuracy or `> 10 s` old) or ambiguous road matching (such as flyovers or parallel service roads) makes the Cedar policy gate withhold the alert.
- Mobile network gaps and aggressive OEM battery managers can interrupt background location and alerts unless the app is whitelisted.
- Android-only (no iPhone app).
- Fog forecasts are unreliable (the Open-Meteo backtest misses the Mathura morning), so the fog gate only suggests Fog Drive and the driver's manual switch always works.
- Demo-grade auth: unauthenticated Cognito identities are used for the prototype; production requires signed-in fleet accounts and rate limits.

## Try it in 90 seconds

*Note: Full AWS deployment, clip rendering, and two-phone setup take longer than 90 seconds and have not been run end-to-end yet.*

1. **Deploy the AWS stack from CloudShell (`ap-south-1`):**
   `bash scripts/cloudshell_deploy.sh` (runs go/no-go checks, installs `infra/`, bootstraps CDK, deploys `KohraAlert`, and checks the 8 Cedar policies and 3 IoT rules).
2. **Write the deployment config for the app:**
   `python3 scripts/write_config.py` (writes `android/app/src/main/assets/config.json` from the stack outputs).
3. **Render the Hindi voice clips (Amazon Polly `Kajal`, `ap-south-1`):**
   `python3 scripts/render_clips.py --region ap-south-1` (writes `android/app/src/main/res/raw/confirmed_*.mp3`).
4. **Build and install the Android APK on two phones:**
   `(TODO)` Confirm the exact Android SDK build and `adb install` commands with the team (`android/app` has not been compiled or installed on a device yet).
5. **Pair the two phones and start Fog Drive:**
   Copy `replay/devices.example.json` to `replay/devices.json` and fill in Phone A and Phone B's Cognito identity IDs (`(TODO)` confirm with the team how to read each phone's `identityId` for pairing). Complete the setup screen and tap **START FOG DRIVE** on both phones.
6. **Run the replay and hear Phone B:**
   `python3 replay/replay.py --scenario I1 --trials 1 --endpoint <iotEndpoint>` (use `--dry-run` first to preview the schedule; requires `pip install awsiotsdk` and AWS credentials). Phone B (screen off) should play `confirmed_2000.mp3`.

## AI coding tools used

TODO(story, task T6): the hackathon rules require every AI coding tool the team used to be listed here, truthfully.

## Facts for the sections above

- Real: the stop rule, the corridor projection, the Cedar policy gate and its logging, the message contracts, the
  IoT/Lambda/DynamoDB/Step Functions design as code, Hindi clip wording.
- Simulated or limited: **road geometry is synthetic** (hand-placed, not surveyed, see `data/corridors`), **replay
  traces are synthetic**, the extra vehicles in a replay, and the highway-patrol recipient (there is no public patrol
  API). Nothing is a recording of a real drive. No test is run on a real highway.
- Limits: only vehicles that carry the app are warned; Android only; fog forecasts are unreliable (the backtest may
  show the gate staying closed), so the driver's Fog Drive switch always works; unauthenticated Cognito identities are
  demo grade (production needs signed-in fleet accounts and rate limits); phones need battery-manager whitelisting.

## Credits and licence

Geohash and Cedar are used as published; the SigV4/MQTT connection is the AWS IoT Device SDK for Java v2. Map tiles
(dashboard, when added) are OpenStreetMap. MIT licence, see LICENSE.
