# Kohra Alert: submission writeup

**Stop the second crash.** The first stopped vehicle in fog is the start of a pile-up; Kohra Alert is for the drivers behind it.

## The problem

Picture a truck driver on the Yamuna Expressway at 5 am in December, with a stopped car 2 km ahead that they cannot
see. (An illustration, not a user we have.)

In dense fog a driver on an expressway can see only a few metres. One vehicle stops, and the ones behind cannot see it
in time. On 15 December 2025 about 18 vehicles collided near Nuh on the Delhi-Mumbai Expressway, and on 16 December
2025 a pile-up on the Yamuna Expressway near Mathura killed 19 people (sources in `docs/SOURCES.md`). Signboards and
maps warn about fog zones and traffic jams. They do not tell the driver behind that a vehicle has just stopped.

## What we built

An Android app with a map-first screen: a dark map with the monitored expressway drawn on it, a destination search, a layers and appearance sheet (including the warning voice, English or Hindi), and a Fog Drive sheet with a Start button. While Fog Drive is on, the phone watches its own speed for a sudden stop. The cloud finds the phones
behind that stop on the same carriageway and each one plays a spoken warning, shows a warning on screen and marks the
approximate place of the stopped vehicles on the map, with the distance counting down. A single unconfirmed stop only gives a soft chime. When the
system is unsure (poor GPS, wrong or ambiguous road, already warned) it sends nothing and records why.

**What the screen says about coverage and fog.** It shows one fog statement for the road the phone is on, in distinct states: low, high, stale (never reassurance), not received, unavailable, match uncertain, and "Outside monitored coverage: fog warnings cover two expressways only". Missing or doubtful data is never shown as low risk.

**What was checked on the final screen.** The merged app (a teammate's map-first screen plus our reliability, fog-freshness and voice changes) builds and passes 299 core tests. On 19 December a real phone replaying a drive showed the full-screen warning from the live stack, with the distance counting down and the alarm audio started. The warning-first home screen added after that has not yet been checked on a phone. Navigation, place search and route planning come from the teammate's branch: they are covered by that branch's unit tests and were not tried on a phone by the team, so they are not part of what we claim.

**Fog and the stopped vehicle are separate facts.** The warning states what fog evidence exists for that road (forecast,
an airport report about 55 km away, drivers' reports, several of these, or unknown) and never that fog caused the stop.
Driver reports are unit tested and deployed, not yet exercised live, and they can be faked.

## Where AWS fits

- **IoT Core**: phones send positions and stops, and receive warnings, over MQTT. IoT rules start the functions.
- **Lambda**: one function turns a stop into an incident, one decides who is warned, one checks the fog forecast and the nearest airport's visibility report.
- **DynamoDB**: positions, incidents, alerts sent and every allow or deny decision.
- **Step Functions**: keeps re-checking an open incident every 5 seconds until it closes. In the code the first warning is attempted before the workflow is started, so a failed start cannot delay it (19 Dec change; see the status note below).
- **EventBridge Scheduler**: runs the fog forecast check every 15 minutes.
- **Cedar**: eight policy files decide each warning (run by the open-source Cedar engine inside the functions).
- **Cognito**: each phone gets short-lived credentials that only allow its own topics.
- **Polly**: the spoken warning clips. **CDK**: all of the above is defined as code. **CloudWatch**: latency alarms.

## Results

Two different measurements (`docs/latency.md`). **Inside AWS**, from the backend receiving the confirming stop to the alert being published (server timestamps only, no phone, 50 warm trials on 18 Dec): 113 ms at the median, 283 ms at the 95th percentile. **Stop to sound on two real devices over one Wi-Fi network** (a tablet replays a stop and presses SOS; a phone plays the spoken warning): 0.98 s at the median and 1.6 s at the 95th percentile, from 20 runs (0.7 to 2.4 s) chosen from 31 rows (11 set aside, with reasons, in `docs/latency.md`). The drives were replayed traces, the sample is small, the stop time can be up to a second older than the SOS tap, nothing was tested on a moving vehicle and mobile data was not tested. These are measurements, not guarantees.

## What is real and what is simulated

Real: the app on an Android device, the AWS services, every decision. Simulated: the drives (replayed traces), the
other vehicles. The road shapes of the two 11 km stretches are real OpenStreetMap data (ODbL); only the service road and toll points on them are placeholders. Nothing was tested on a moving vehicle. It only helps
vehicles that carry the app. It works on two expressway stretches only (about 11 km each) and says so on screen.

**Deployed (19 December).** The latency numbers above were measured on the 18 December build. The 19 December backend
(alert retry, first warning before Step Functions, stricter input checks, fog freshness, driver fog reports) is now
deployed; the smoke test and the abuse checks passed on it. Latency and load were not re-measured, and the failure paths
were not forced live.

## Feedback on AWS

- A new Free plan account could not use Amazon Verified Permissions, so we ran the same Cedar files in Lambda.
- All our functions first shipped the same code: bundling from one source folder gave every CDK asset the same hash.
  Hashing the bundled output fixed it.
- Publishing a retained MQTT message needs the separate `iot:RetainPublish` permission, which was easy to miss.
- A phone subscribing with a wildcard topic did not receive the stored message; subscribing by exact topic did.

## AI coding tools used

**Not complete yet.** AI coding tools were used to write much of the code, tests and documentation in this repository. The team must add the full list here before the repository is made public or submitted.

**How to read the commit history.** The author names on commits in this repository were assigned in rotation by the team so
that every member's name appears. They do **not** show who wrote a given change. What each person actually did is described
in this writeup (next section).

## Team contributions

Be exact here: the judges can compare this with the repository.

**What the team did** (team: confirm or correct this paragraph; each member also writes their own line below, including who built the map-first screen and navigation: the commit author names do not show it). Chose the problem and the scope (Android only, free services only, English warnings with an optional Hindi voice, no web app);
created and verified the AWS account and student status; supplied and operated the test devices (a tablet and a phone);
pressed the buttons, watched the screens and judged the results during every device test; decided what was acceptable and what
to fix; and owns the submission.

**What the AI coding tools did.** Much of the code; see the section above (team: complete it).

**Per member** (each person replaces their line with their own true account, one or two sentences):
- codebyAtharva09 (repository owner): ...
- Mrudula211: ...
- THRILL3R: ...
- guruchiwate06: ...

Do not claim work you did not do. The commit author names are not evidence of it (see the note in the README).
