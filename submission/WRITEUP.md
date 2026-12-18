# Kohra Alert: submission writeup

## The problem

In dense fog a driver on an expressway can see only a few metres. One vehicle stops, and the ones behind cannot see it
in time. On 15 December 2025 about 18 vehicles collided near Nuh on the Delhi-Mumbai Expressway, and on 16 December
2025 a pile-up on the Yamuna Expressway near Mathura killed 19 people (sources in `docs/SOURCES.md`). Signboards and
maps warn about fog zones and traffic jams. They do not tell the driver behind that a vehicle has just stopped.

## What we built

An Android app. While Fog Drive is on, the phone watches its own speed for a sudden stop. The cloud finds the phones
behind that stop on the same carriageway and each one plays a spoken warning (English, or Hindi if the driver switches it), shows a full-screen message and marks the
place on a satellite map, with the distance counting down. A single unconfirmed stop only gives a soft chime. When the
system is unsure (poor GPS, wrong or ambiguous road, already warned) it sends nothing and records why.

## Where AWS fits

- **IoT Core**: phones send positions and stops, and receive warnings, over MQTT. IoT rules start the functions.
- **Lambda**: one function turns a stop into an incident, one decides who is warned, one checks the fog forecast and the nearest airport's visibility report.
- **DynamoDB**: positions, incidents, alerts sent and every allow or deny decision.
- **Step Functions**: keeps re-checking an open incident every 5 seconds until it closes.
- **EventBridge Scheduler**: runs the fog forecast check every 15 minutes.
- **Cedar**: eight policy files decide each warning (run by the open-source Cedar engine inside the functions).
- **Cognito**: each phone gets short-lived credentials that only allow its own topics.
- **Polly**: the spoken warning clips. **CDK**: all of the above is defined as code. **CloudWatch**: latency alarms.

## Results

In the cloud the decision took 113 ms at the median and 283 ms at the 95th percentile over 50 trials
(`docs/latency.md`). On two real devices over Wi-Fi, a tablet's stop and SOS reached a second phone as a spoken
warning in 1.0 s at the median and 1.6 s at the 95th percentile (20 runs, 0.7 to 2.4 s). Both are replayed drives, nothing was tested on a moving vehicle,
and mobile data was not tested.

## What is real and what is simulated

Real: the app on an Android device, the AWS services, every decision. Simulated: the drives (replayed traces), the
other vehicles. The road shapes of the two 11 km stretches are real OpenStreetMap data (ODbL); only the service road and toll points on them are placeholders. Nothing was tested on a moving vehicle. It only helps
vehicles that carry the app.

## Feedback on AWS

- A new Free plan account could not use Amazon Verified Permissions, so we ran the same Cedar files in Lambda.
- All our functions first shipped the same code: bundling from one source folder gave every CDK asset the same hash.
  Hashing the bundled output fixed it.
- Publishing a retained MQTT message needs the separate `iot:RetainPublish` permission, which was easy to miss.
- A phone subscribing with a wildcard topic did not receive the stored message; subscribing by exact topic did.

## AI coding tools used

To be completed by the team before submitting. The rules require every tool to be listed.

## Team contributions

To be completed by each member, describing what they actually did.
