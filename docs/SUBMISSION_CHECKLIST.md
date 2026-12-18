# Submission checklist (from the event rules, https://www.wemakedevs.org/aws/winter)

Deadline: **midnight IST, Sunday 20 December 2026.** Aim to submit by Sunday evening. Tick each line only when it is true.

## Every member, today
- [ ] Checked in on the event page with their **own** WeMakeDevs account (a captain cannot register the others).
- [ ] AWS Builder Center profile exists, and **student verification is done** (the page links a two-minute check; faking it disqualifies).
- [ ] Everyone is 18 or over and a university student in India.

## The submission form (found after check-in; the public page shows no link)
- [ ] Open it now and read every question. Copy the questions into `submission/` so the answers can be drafted.
- [ ] One submission for the whole team.

## The three required items
**1. Public repository**
- [ ] Repo is **public** (Settings, Danger Zone, Change visibility). Open it in a signed-out browser.
- [ ] No secrets in files or history (last scan: none found). Re-run before publishing:
      `git log --all -p | grep -iE "AKIA|aws_secret|session_token"`.
- [ ] History matches the event dates (first commit is after 8 AM IST, 17 December: yes).
- [ ] Anything borrowed is credited (libraries are listed in the README credits; add any code you copied).
- [ ] README has no `TODO` left.

**2. Demo video**
- [ ] Under **3:00**, on **YouTube** (public or unlisted).
- [ ] **Shows AWS being used** on screen. Naming it in the writeup alone does not count.
- [ ] Shows what it does, who it is for, where AWS fits (see `docs/VIDEO_SCRIPT.md`).
- [ ] Opened in a **signed-out** browser and it plays.

**3. Writeup** (`submission/WRITEUP.md`)
- [ ] Covers the problem, what you built, where AWS fits.
- [ ] **Lists the AI coding tools used.** Required. Be truthful and complete.
- [ ] Describes only features that exist in the repo.
- [ ] Each member's contribution is written by that member, truthfully. The commit author names are not evidence of who wrote what.

## Optional but recommended (five of twelve past winners had one)
- [ ] Blog post on AWS Builder Center (`submission/BLOG.md` is a draft; replace the two links).

## Last hour
- [ ] Submit the form. Save the confirmation.
- [ ] Do not change the repo in a way that breaks what the video shows. Keep the deployed stack as it is until results.
- [ ] Do **not** upgrade the AWS plan or request paid services. If credits run low, use the credits request form on the event page.
