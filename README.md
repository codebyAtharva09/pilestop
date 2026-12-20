# Kohra Alert · कोहरा अलर्ट

**Stop the second crash.** In dense fog, the driver behind a stopped vehicle cannot see it until it is too late.
Kohra Alert warns the phones behind a sudden stop, on the same road, within about a second, with a spoken Hindi
warning, a full-screen distance that counts down, and a recommended speed that falls to STOP.

[![tests](https://github.com/codebyAtharva09/pilestop/actions/workflows/tests.yml/badge.svg)](https://github.com/codebyAtharva09/pilestop/actions/workflows/tests.yml)
![licence](https://img.shields.io/badge/licence-MIT-blue)
![AWS](https://img.shields.io/badge/built%20on-AWS%20ap--south--1-ff9900)
![CDK](https://img.shields.io/badge/infrastructure-AWS%20CDK-ff9900)
![Android](https://img.shields.io/badge/app-Android%20(Kotlin)-3ddc84)

**▶ [Watch the demo video (under 3 minutes)](https://youtu.be/SZddgyU6Xd0)** · **Team Regnum Carya:** Atharva Sarde (leader), Mrudula Gharat, Rajguru Chiwate, Sanket Deka

Built for **WeMakeDevs x AWS Winter Hacks** (17-20 December 2026). *Kohra* is Hindi for fog.
**Advisory only:** it does not replace safe driving and can miss stops. The demo drives are replayed, and nothing has
been tested in a moving vehicle (see [What is real and what is simulated](#what-is-real-and-what-is-simulated)).

| Measured | Value | How |
|---|---|---|
| Stop to sound, phone to phone | **0.98 s median**, 1.56 s p95 | 20 runs, two real devices, one Wi-Fi network, replayed drives ([latency](docs/latency.md)) |
| Inside AWS only | **113 ms median**, 283 ms p95 | 50 warm trials, server timestamps ([latency](docs/latency.md)) |
| Automated tests | **826 test cases**, all passing in CI | 417 Kotlin, 279 Lambda, 35 CDK, 22 schema, 73 Python ([CI run](https://github.com/codebyAtharva09/pilestop/actions/workflows/tests.yml)) |
| Abuse and load checks on the live stack | 6 abuse cases, 50 vehicles at once | `scripts/abuse_check.py`, `scripts/load_test.py` |

---

## The 30-second version

> Say Ramesh drives a truck on an expressway at 5 am in December. Two kilometres ahead, a car has stopped and Ramesh
> cannot see it. If that car and the truck both run Kohra Alert, Ramesh's phone speaks before the car comes into view.
> *(Ramesh is an illustration. No driver has trialled the app yet.)*

| Moment | The drivers behind get | Done on AWS by |
|---|---|---|
| A phone ahead stops hard in fog | A soft chime, "traffic ahead may be slow" | IoT Core, Lambda, DynamoDB |
| A second vehicle stops, or the stopped driver taps SOS | A spoken Hindi warning, a red full-screen card, the stopped vehicle as a red dot on the map, the distance counting down and a recommended speed | Lambda, Step Functions, IoT Core |
| You are on the other side of the road, or going the other way | Nothing, and the refusal is logged with its reason | Cedar policies, DynamoDB |
| Your GPS is poor, or the road match is unsure | Nothing, and the reason is logged | Cedar policies, DynamoDB |
| Fog is forecast 5 to 20 km ahead | A yellow stretch on the road ahead and a Low / Medium / High fog level | Open-Meteo forecast read by the phone; airport visibility read by a Lambda |
| The stopped vehicles move on | The incident closes | Step Functions, Lambda |

## The five judging criteria, answered

The event asks for *a working project with AWS that makes winter easier for someone*. Here is our answer to each
criterion, in the event's own words.

**01 · Idea and impact.** *Who is it for, and why would they use it this season?*
For the drivers of trucks, buses and cars on north India's highways and expressways in the fog season (roughly late
November to February, worst before dawn), and for the fleets that employ them. Winter fog is the problem itself: the
driver behind cannot see a stopped vehicle in time. They would use it because it asks nothing of them: one tap at the
start of the drive, then silence until a vehicle ahead has really stopped. Evidence: [the problem](#the-problem), the
[crash patterns it targets](#the-problem), [why existing tools miss it](#why-existing-tools-do-not-cover-this), and an
honest [adoption model](docs/ADOPTION.md).

**02 · Built on AWS.** *AWS open-source tools, or deployed on AWS services.* Both.
- **Deployed on 11 AWS services** in ap-south-1 (Mumbai), each with a job: IoT Core, Lambda, DynamoDB, Step Functions,
  EventBridge Scheduler, Cognito, API Gateway, S3, SQS, CloudWatch and Polly ([table](#aws-services-and-why-each-one)).
- **Built with AWS open-source projects:** the **AWS CDK** defines the whole stack, **Cedar** (AWS's open-source policy
  language and engine) decides every alert, and the **AWS IoT Device SDK for Java v2** connects the phone.
- Read from the account, not just claimed: [docs/AWS_EVIDENCE.md](docs/AWS_EVIDENCE.md); alarms and a dashboard:
  [docs/OPERATIONS.md](docs/OPERATIONS.md). Everything runs on the Free plan, pay per use.

**03 · Design and usability.** *Would someone who isn't on your team know what to do with it?*
There is one thing to do: tap **Start Fog Drive**. Nothing to configure, no destination to type, no report to file. The
warning speaks in Hindi on the alarm stream with the screen off, shows the distance in large type, and puts a red dot
where the vehicles stopped ([the app](#the-app)). Honest gap: nobody outside the team has used it yet.

**04 · The execution.** *Does it work? One feature that runs beats five that almost do.*
The one feature works end to end: **a sudden stop on one phone becomes a spoken warning on the phone behind it,
through the deployed AWS stack, in under a second at the median** (0.98 s, 20 runs on two real devices). Features that
were not ready to show were switched off rather than left half-working (turn-by-turn navigation). Proof:
[measured results](#measured-results), [reliability and security checks and how each was verified](#reliability-and-security-and-how-each-claim-was-checked),
826 automated tests passing in CI, and scripts that check the live stack.

**05 · The demo video.** *Three minutes: what it does, who it is for, where AWS fits.*
**[Watch it on YouTube](https://youtu.be/SZddgyU6Xd0).** The warning screen in the video is the app's own preview, and it
says so on screen. The script it follows: [docs/VIDEO_SCRIPT.md](docs/VIDEO_SCRIPT.md).

---

## The problem

In dense fog, one stopped vehicle on a fast road becomes a chain collision, because the drivers behind cannot see it.

- **India reports about 34,000 fog-related road crashes a year.** MoRTH, *Road Accidents in India*, Table 3.8:
  34,266 crashes and 14,617 deaths in 2023; 33,955 crashes and 15,115 deaths in 2024
  ([sources](docs/SOURCES.md); re-open the table before quoting).
- **15 December 2025, Delhi-Mumbai Expressway near Nuh:** about 18 vehicles collided within 15 minutes, visibility
  10-15 m, according to an NHAI official. Reports of deaths vary from 2 to 4.
- **16 December 2025, Yamuna Expressway near Mathura, about 4 am:** two cars collided, then buses behind hit them and
  caught fire. First reports gave 13 dead; later reports gave 17 to 19 dead and 80 or more injured.

**The pattern we target.** The team compiled news reports of fog crashes on Indian expressways from 2018 to December
2026 (Yamuna, Agra-Lucknow, Eastern Peripheral, Delhi-Mumbai, Purvanchal, Delhi-Meerut and others; secondary sources,
not independently verified). The same sequences recur:

1. **A stopped, broken-down or overturned vehicle becomes an invisible obstacle**, and the vehicles behind reach it too late.
2. **Chain rear-end collisions:** the first crash is the obstacle for the next, and so on down the queue.
3. **Buses and trucks** multiply the harm, and **fire** after the impact makes it worse.
4. **A second crash during the rescue**, when the scene itself is not yet protected.

Kohra Alert addresses the part a phone can: telling the vehicles behind that something has **just stopped**, before
they can see it. It does not claim to prevent crashes, and **we never claim lives saved**. Every figure and link is in
[docs/SOURCES.md](docs/SOURCES.md).

### Why existing tools do not cover this

| Tool | What it does | What it misses |
|---|---|---|
| Google Maps | Traffic delays, user-reported incidents, fog alerts | Not a seconds-old stop, and not only for the vehicles behind it |
| NHAI and Jio telecom alerts | Alerts for known risk zones | Static zones, not a vehicle that stopped a moment ago |
| Variable message signs, fog lights, winter speed limits | Fixed warnings on the roadside | They cannot say *where* the queue starts tonight |

No real-road trial of a phone-only stopped-vehicle warning was found in our research ([sources 13-20](docs/SOURCES.md)).

---

## The app

One tap on **Start Fog Drive**, then the phone stays quiet until it has something to say.

<img src="docs/img/ui-warning-merged.png" width="240" alt="The red full-screen warning on a real phone: vehicles stopped ahead, the distance counting down">

*The warning on a real phone, 19 December (replayed drive, live AWS backend). The map, colours and fog layer have
been refined since; earlier screens are in [docs/img](docs/img).*

What the driver gets:

- **A spoken Hindi warning** on the alarm stream, with the screen off, from pre-recorded clips (no network needed to
  play it). One unconfirmed stop gives only a soft chime; the urgent voice needs a second stop or an SOS.
- **A red warning card** with the live distance to the stopped vehicles, counting down as the driver approaches.
- **A recommended speed** that falls towards STOP as the distance shrinks, limited by the visibility band
  (High fog below 200 m, Medium 200-500 m, Low 500-1000 m). *The safe-speed constants are our own, not from a
  published standard.*
- **A heading-up map:** a blue dot for the driver, a red dot where the vehicles stopped, and a yellow stretch where
  fog is forecast on the road ahead.
- **Fog ahead:** a forecast every 2.5 km up to 20 km along the direction of travel, shown as Low, Medium or High.
  Missing or unreadable data is shown as unknown, never as "clear".
- **SOS:** a stopped driver can confirm an incident with one tap.

What was deliberately left out of this build: destination search and turn-by-turn navigation are built (Ferrostar on
MapLibre) but switched off with a flag (`DESTINATION_NAVIGATION = false`), so the screen does one job.

---

## How it works

1. **Fog Drive** (one tap) sends the phone's position once a second over MQTT.
2. **A rule on the phone detects a sudden stop:** at least 50 km/h held for 10 s, then 10 km/h or less within 4 s,
   with two slow readings in a row (one glitched reading is not a stop) and good GPS. A stop is reported only **on a
   highway** (the map's road class) and **on a foggy road** (the forecast for the phone's own area); labelled test
   replays are let through. Gentle braking is not detected
   ([detection envelope](docs/DETECTION_ENVELOPE.md)).
3. **AWS opens an incident** (POSSIBLE, then CONFIRMED by a second stop or an SOS) and finds the phones **behind it,
   going the same way:**
   - **Any road in India:** a phone is behind the stop when it travels within 30 degrees of the stopped vehicle's
     direction, the stop lies ahead of it (within 30 degrees), and it is within 150 m of the line of travel. Stops
     within about 200 m and 45 degrees join one incident.
   - **Mapped stretches (two, from OpenStreetMap):** the stop is matched to the exact carriageway, with toll plaza,
     fuel station and rest area exclusions. Corridor files are an optional precision upgrade for any road.
4. **A Cedar policy decides every alert** (one permit, seven forbids). It refuses when unsure: poor GPS at either end,
   the wrong carriageway, an ambiguous road, Fog Drive off, or an alert already sent. If a dependency fails, nothing
   is sent. Every ALLOW and DENY is written down with the policy that decided it.
5. **The phone behind plays the warning**, shows the card and the red dot, and counts down.

**Fog and the stopped vehicle are separate facts.** A stopped vehicle never proves fog, and fog never proves why a
vehicle stopped, so no warning names a cause. The warning says what fog evidence exists: a model forecast, an airport
visibility report (Delhi and Agra airports for the two mapped stretches, ignored when older than two hours), a driver's
report, several of these, or nothing.

---

## Architecture

```mermaid
flowchart LR
  subgraph Phones["Android phones (Kotlin)"]
    A["Phone A: sudden stop or SOS"]
    B["Phone B: Hindi warning, red dot, countdown"]
  end
  subgraph AWS["AWS ap-south-1 (Mumbai), one CDK stack"]
    COG["Cognito<br/>short-lived credentials"]
    IOT["IoT Core<br/>rules check every message"]
    POS[("DynamoDB<br/>Positions")]
    CAND["Lambda: candidate<br/>make or join an incident"]
    TGT["Lambda: targets<br/>who is behind, Cedar decides"]
    SFN["Step Functions<br/>re-check every 5 s until closed"]
    DEC[("DynamoDB<br/>Incidents, Alerts, Decisions")]
    FOG["Lambda: fog gate<br/>every 15 min (EventBridge Scheduler)"]
    API["API Gateway + Lambda<br/>public read-only view"]
    S3[("S3<br/>hourly decision archive")]
    CW["CloudWatch<br/>alarms, latency, dashboard"]
  end
  A -- "position, 1 per second" --> IOT
  A -- "stop / SOS" --> IOT
  IOT --> POS
  IOT -- "valid stops only" --> CAND
  CAND --> DEC
  CAND --> TGT
  CAND --> SFN
  SFN --> TGT
  POS --> TGT
  TGT --> DEC
  TGT -- "warning" --> IOT
  IOT -- "kohra/alert/phone" --> B
  FOG -- "retained fog status" --> IOT
  COG -. "credentials" .-> A
  COG -. "credentials" .-> B
  DEC --> API
  DEC --> S3
  TGT -.-> CW
```

**Hot path:** stop on phone A, IoT rule, `candidate`, incident written, `targets` publishes, audio starts on phone B.
The first warning does **not** wait for Step Functions. No Amazon Location tracker or geofence is used: they are
charged per position update, which is the cost trap at one update a second, and a CDK test enforces zero Location
resources.

### AWS services and why each one

| Service | Its job here |
|---|---|
| **AWS IoT Core** | MQTT over WebSockets for positions, stops and warnings; IoT rules drop impossible or stale messages before any code runs |
| **AWS Lambda** | `candidate` (stop to incident), `targets` (who is behind, policy decision, publish), `fog-gate`, `api`, `archive` |
| **Amazon DynamoDB** | Positions (with TTL), incidents (versioned), alerts sent (one per vehicle per incident), every decision |
| **AWS Step Functions** | Keeps an open incident under watch every 5 s until it closes; off the hot path |
| **Amazon EventBridge Scheduler** | Runs the fog check every 15 minutes |
| **Amazon Cognito** | Short-lived credentials; each phone can use only its own topics |
| **Cedar** (Amazon Verified Permissions' policy language) | Eight policy files decide every alert; run with the open-source Cedar engine inside Lambda in this deployment, Verified Permissions with a subscription |
| **Amazon Polly** | Rendered the warning voice clips (Kajal, neural) |
| **Amazon API Gateway** | Public read-only view: fog status, recent decisions and incidents, no coordinates, throttled |
| **Amazon S3** | Hourly archive of the decision log, deleted after 7 days |
| **Amazon SQS** | Holds a stop that still failed after retry, with an alarm |
| **Amazon CloudWatch** | Alarms on errors and throttles in the alert path, stop-to-sound latency, a dashboard |
| **AWS CDK** | Everything above, as one TypeScript stack, with Jest assertions on the template |

---

## Measured results

| Number | Value |
|---|---|
| **Phone to phone** (stop to sound), two real devices on one Wi-Fi network, replaying traces, 20 of 31 rows (11 set aside with reasons) | 984 ms median, 1,563 ms p95 (662 to 2,424 ms) |
| **Inside AWS only** (backend receives the stop to alert published), 50 warm trials | 113 ms median, 283 ms p95. No phone or mobile network in this number |
| Mobile data, a moving vehicle, false alerts in a real vehicle | **not measured** |

Measured on 18 December on the build of that day. Method and raw rows: [docs/latency.md](docs/latency.md). Small,
replay-based samples, not driving measurements.

## Reliability and security, and how each claim was checked

| Claim | How it was checked |
|---|---|
| A phone can use only its own topics and cannot choose how long its data is kept | CDK test on the IAM policy; `scripts/abuse_check.py` on the live stack |
| Impossible or stale messages (latitude 999, 9,000 km/h, 6 minutes old) are dropped by IoT rules; a forged expiry is overwritten by the server's TTL | `scripts/abuse_check.py`: six cases on the live stack, five refused or dropped, one accepted and neutralised |
| Two vehicles stopping at the same moment make one confirmed incident, not two | Found by `scripts/load_test.py` (50 vehicles), fixed, unit test added, load test rerun |
| A malformed, oversized or out-of-range stop is refused and logged; one bad stored position cannot stop others being warned | `lambdas/test/validation.test.ts` (67 cases) |
| A failed publish does not lose an alert: written PENDING, marked SENT after the publish, retried with the same id; the phone plays each alert once | `lambdas/test/reliability.test.ts`, `repo.test.ts`, Kotlin `AlertHandlerTest` |
| The first warning does not wait for Step Functions; a failed workflow start is retried, then queued in SQS with an alarm | `lambdas/test/reliability.test.ts` and CDK tests |
| A stop from an identity that never reported a position near it is refused | Unit tests that fail without it; live abuse check |
| A late stop (old retries) is refused as STALE; the retry window is capped at 2 minutes | Unit tests; a 3-hour-old stop was refused by the live function |
| A pile-up that grows over minutes stays one incident, so nobody is warned twice | Unit tests, one of which fails on the old code |
| The public API and the archive can only read, and show no coordinates or full device ids | CDK test on the IAM policies; unit tests on the output |
| Fog data that is missing or old is shown as unavailable or out of date, never as "clear" | `lambdas/test/fog-gate.test.ts`, Kotlin fog freshness tests |
| No known vulnerabilities in the backend's production dependencies | `npm audit --omit=dev`, 18 Dec: 0 (re-run before relying on it) |

Not yet covered: a sustained message flood (IoT Core limits apply but are not tuned), and a determined attacker with
several identities who also forges positions (closing that needs device attestation; see Known limits).

---

## What is real and what is simulated

| Real | Simulated or limited |
|---|---|
| The AWS stack, deployed in ap-south-1 from CDK and driven end to end | The drives are **replayed traces**; the extra vehicles are simulated |
| The app on real Android devices (a Lenovo tablet, phones) receiving warnings from that stack | Nothing tested in a moving vehicle or on mobile data |
| Every decision, ALLOW or DENY, with its reason | Cedar runs in Lambda (a new Free-plan account has no Verified Permissions subscription); SnapToRoads is off and our own road matching is used |
| Fog forecasts from Open-Meteo and airport visibility reports | Forecasts are model output, not observations, and missed the Mathura morning in our backtest |
| Road shapes of the two mapped stretches, from OpenStreetMap | Their toll, fuel and rest points are placeholders |

**Deployment status.** The last deploy recorded in the repository is 19 December ([AWS_EVIDENCE.md](docs/AWS_EVIDENCE.md),
regenerate with `python scripts/aws_evidence.py`). The 20 December changes (any-road incidents, fog ahead, live
distance and recommended speed, Hindi-only voice) pass every test in CI; check that file's date against the latest
commit before assuming they are live.

## Known limits

- It only helps vehicles that carry the app. At 5% app share it warns about 5 of the next 100 drivers
  ([adoption model](docs/ADOPTION.md)); a fleet or one stretch is where it starts.
- Only hard stops are caught. Gentle braking, or a vehicle already parked before Fog Drive started, is not detected.
  A location provider that smooths speed can hide a stop; live GPS was tested only on an emulator.
- A single stop is not proof of a crash, so it is only a chime until a second stop or SOS confirms it.
- On roads without a mapped corridor there are no toll, fuel or rest exclusions, and distance is straight-line, so on a
  bend a warning comes a little early.
- Poor GPS (worse than 30 m, or older than 10 s) or an unsure road match withholds the alert.
- A false pile-up can still be forged by someone who controls two identities and forges positions; closing that needs
  Play Integrity or signed-in fleet accounts.
- The Hindi wording was reviewed by AI, not yet by a native speaker ([HINDI_REVIEW.md](docs/HINDI_REVIEW.md)).
- Android only.

---

## Try it

**Run the tests (no AWS account needed):**

```
npm ci
npm test -w shared        # message schemas and defaults
npm test -w lambdas       # targeting, any-road incidents, Cedar policies, reliability, fog gate, API
npm test -w infra         # CDK template assertions
python -m pytest replay/tests scripts/tests
cd android && ./gradlew :core:test      # Kotlin core; :app needs the Android SDK
```

**Deploy and drive it** (AWS account, Node 22, Python, JDK 17, Android SDK, one Android device):

1. `npm ci`, then in `infra/`: `npx cdk bootstrap` once, and
   `npx cdk deploy -c policyEngine=local -c snapMode=off --outputs-file ../cdk-outputs.json`
2. `python scripts/write_config.py --outputs-file cdk-outputs.json` (writes the app's `config.json`, kept out of git)
3. `cd android && ./gradlew :app:assembleDebug`, then `adb install -r app/build/outputs/apk/debug/app-debug.apk`
4. Check the backend without a phone: `python scripts/cloud_smoke.py` (one phone warned, one refused)
5. With a device: tap **Start Fog Drive**, open the testing panel, tap **Replay as approaching vehicle**, then run
   `python scripts/cloud_smoke.py --drive-device`. The full steps for two devices are in
   [docs/DEMO_RUNBOOK.md](docs/DEMO_RUNBOOK.md).

## Repository layout

| Path | What |
|---|---|
| `android/core` | Plain Kotlin, tested on any JDK: stop detector, alert handling, fog ahead, area fog, road snapping, clock sync, replay |
| `android/app` | The Android app: Fog Drive service, MQTT client, alert player, map (MapLibre) |
| `lambdas/` | TypeScript (Node 22): `candidate`, `targets`, `fog-gate`, `api`, `archive`, any-road and corridor matching |
| `policies/` | Cedar: one permit, seven forbids, schema, tested with the real Cedar engine |
| `infra/` | AWS CDK, one stack, with template assertions |
| `shared/` | JSON Schemas, fixtures and every threshold (`config/defaults.json`) |
| `data/` | Two corridors from OpenStreetMap, map styles, replay traces |
| `scripts/` | Live checks (smoke, abuse, load, latency), voice clips, evidence page, fog backtest, adoption model |
| `docs/` | Sources, latency, detection envelope, adoption, AWS evidence, operations, demo runbook, video script |

## Cost and clean-up

Everything is pay per use on the AWS Free plan (IoT Core, Lambda, DynamoDB on demand, Step Functions, API Gateway, S3,
CloudWatch). Nothing runs all the time: no EC2, RDS or containers. Lambda concurrency is capped at 10 by the account and
the public API at 5 requests a second. Remove everything with `cd infra && npx cdk destroy KohraAlert`.

## AI coding tools used

The hackathon rules ask for every AI coding tool the team used, listed truthfully.

- **Claude Code** (Anthropic): used to write much of the code, tests and documentation in this repository.

The commit author names were assigned in rotation, so they do not show who wrote a change. What each person did is in
[submission/WRITEUP.md](submission/WRITEUP.md), written by that person.

## Credits and licence

Cedar and geohash are used as published; the MQTT connection is the AWS IoT Device SDK for Java v2; navigation code is
Ferrostar (built, switched off in this build). Maps: MapLibre with OpenFreeMap / OpenMapTiles vector tiles and Esri
imagery, credited on screen. Fog forecasts: Open-Meteo. Airport reports: aviationweather.gov. Road shapes:
© OpenStreetMap contributors, ODbL (see `data/NOTICE.md`). Our own code: MIT, see [LICENSE](LICENSE).
