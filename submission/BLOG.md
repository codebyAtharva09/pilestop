# Warning the drivers behind a sudden stop in fog, with AWS IoT Core, Lambda and Cedar

*Draft for AWS Builder Center. Replace the repo and video links before posting.*

In dense fog, one vehicle stops and the ones behind cannot see it in time. On 15 and 16 December 2025 two expressway
pile-ups in India made that very concrete. Maps and signboards warn about fog zones and jams; nothing tells the driver
behind that a car stopped in front of them half a minute ago. We built an Android app for exactly that, for the WeMakeDevs
x AWS Winter Hacks. It is an advisory tool, not a safety system, and it was tested on replayed drives only.

## How it works

The phone watches its own speed. A fast-to-stopped drop, with good GPS and away from toll plazas, becomes a stop event.
Phones talk to **AWS IoT Core** over MQTT with short-lived **Cognito** credentials that only allow their own topics.
IoT rules check every message before it goes anywhere (impossible coordinates, stale timestamps and unknown event types are
dropped, and the server, not the phone, sets how long a position is kept). A **Lambda** turns a stop into an incident; a
second confirming stop or an SOS makes it CONFIRMED. Another **Lambda** finds the phones behind the stop on the same
carriageway and asks eight **Cedar** policies whether each one may be warned: one permit, seven forbids (poor GPS, wrong
or ambiguous road, already warned, and so on). **Step Functions** keeps re-checking an open incident every five seconds.
The phone plays an **Amazon Polly** clip and draws the stopped vehicles on a map. Everything is defined in **CDK**.

The part we like best is that the system is built to say nothing when it is unsure, and to write down why.

## What we measured

In the cloud, 50 trials: **113 ms median, 283 ms at the 95th percentile** from the backend receiving the confirming stop
to publishing the warning. On two real devices over Wi-Fi, a tablet's stop and SOS reached a second phone as a spoken
warning in **1.0 s at the median and 1.6 s at the 95th percentile** (20 runs, 0.7 to 2.4 s). The drives were replayed and the network was Wi-Fi, so treat these
as best cases.

## What went wrong, and what we learned

- **Every Lambda shipped the same code.** CDK fingerprinted the shared source folder, so four functions got one asset hash
  and ran the candidate code. Hashing the bundled output fixed it, and a test now checks the functions' code differs.
- **Verified Permissions was not available** on a new Free plan account, so we run the same Cedar files in the Lambda with
  the open-source engine.
- **A retained MQTT message needs its own permission** (`iot:RetainPublish`), and a phone subscribing with a wildcard topic
  did not receive the stored message. Subscribing by exact topic did.
- **An SOS from a standing car was refused as "ambiguous road".** GPS wobble made two nearby positions look like movement
  in a random direction. We now trust the last GPS heading from before the stop.
- **Two cars stopping at the same moment made two weak incidents instead of one confirmed one.** A 50-vehicle load test found
  it, and a re-check after creating an incident fixed it.
- **The tests lied until they used real data.** Our first SOS test used a trace of moving cars. The real one did not.

## Try it

The repo has the CDK stack, the Android app, the replay traces and the scripts that attack and load-test the deployed stack:
`cloud_smoke.py`, `abuse_check.py` and `load_test.py`. Everything runs on the AWS Free plan.

Repo: <link>. Video: <link>.
