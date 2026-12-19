# Submission checklist (from the event rules, https://www.wemakedevs.org/aws/winter)

Deadline: **midnight IST, Sunday 20 December 2026.** Aim to submit by Sunday evening. Tick each line only when it is true.

## Every member, today
- [ ] Checked in on the event page with their **own** WeMakeDevs account (a captain cannot register the others).
- [ ] AWS Builder Center profile exists, and **student verification is done** (the page links a two-minute check; faking it disqualifies).
- [ ] Everyone is 18 or over and a university student in India.

## The submission form (found after check-in; the public page shows no link)
- [ ] Open it now and read every question. Copy the questions into `submission/` so the answers can be drafted.
- [ ] One submission for the whole team.

## The app the video shows
- [x] `main` (which holds the merged map-first app) is pushed to GitHub, and the README, writeup and runbook match it.
- [ ] On that exact build, on a real phone: the spoken warning, the on-screen warning and the stopped vehicles on the map have been **seen** (not yet done: the phone's battery died during the test). Then take a screenshot of the warning for the README (the screenshots now there show the launch, home screen and settings only).
- [ ] The build is linked to AWS (`config.json` present; the app does not say "Not linked to AWS").
- [ ] Whoever built the map-first screen and navigation writes their own contribution line.

## The three required items
**1. Public repository**
- [ ] Repo is **public** (Settings, Danger Zone, Change visibility). Open it in a signed-out browser. (Not checked from here: nobody has verified the remote's visibility. Do not write "public" anywhere until you have seen it signed out.)
- [ ] Commit history, on GitHub, starts after 8 AM IST on 17 December and has no rewritten dates (checked locally: first commit 18 Dec 13:42 IST; check the remote too).
- [ ] **Teammates' personal email addresses are in the commit history** (a handful of commits were made with real addresses). Making the repo public publishes them. Each person decides; do not rewrite history to hide it (the history must match the event dates). New commits can use the GitHub no-reply address.
- [ ] No secrets in files or history (last scan: none found). Re-run before publishing:
      `git log --all -p | grep -iE "AKIA|aws_secret|session_token"`.
- [ ] History matches the event dates (first commit is after 8 AM IST, 17 December: yes).
- [ ] Anything borrowed is credited (libraries are listed in the README credits; add any code you copied).
- [ ] README has no `TODO` left (today `README.md` still has `TODO(story, task T6)`: the AI-tools list, which only the team can complete truthfully; the draft is in `submission/WRITEUP.md`).

**2. Demo video**
- [ ] Under **3:00**, on **YouTube** (public or unlisted).
- [ ] **Shows AWS being used** on screen. Naming it in the writeup alone does not count.
- [ ] Shows what it does, who it is for, where AWS fits (see `docs/VIDEO_SCRIPT.md`).
- [ ] Opened in a **signed-out** browser and it plays.

**3. Writeup** (`submission/WRITEUP.md`)
- [ ] Covers the problem, what you built, where AWS fits.
- [ ] **Lists the AI coding tools used.** Required. Be truthful and complete. **The list is not in the repo yet: paste it into the README and writeup before making the repo public.** Every teammate adds any other tool they actually used; if none, say none. Do not guess for other people.
- [ ] Describes only features that exist in the repo.
- [ ] Each member's contribution is written by that member, truthfully. The commit author names are not evidence of who wrote what.

## Optional but recommended (five of twelve past winners had one)
- [ ] Blog post on AWS Builder Center (`submission/BLOG.md` is a draft; replace the two links).

## Last hour
- [ ] Submit the form. Save the confirmation.
- [x] 19 Dec backend deployed (19 Dec evening); `cloud_smoke.py` and `abuse_check.py` passed on it. Latency and load not re-measured.
- [ ] Do **not** upgrade the AWS plan or request paid services. If credits run low, use the credits request form on the event page.
