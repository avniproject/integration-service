# UAT and Go-Live Checklist — JSS Bahmni → Avni (Phase 1)

What has to be in place before UAT, and again before go-live, when the Bahmni we connect to is **JSS's own** (their pre-prod for UAT, their production for go-live) and JSS gives access through **VPN**.
The detailed commands for each step are in [07-deployment-runbook.md](07-deployment-runbook.md); this page says *what* is needed, *from whom*, and *why*.

**Phase 1 scope:** only people whose Bahmni ID has been entered on the Avni "Individual ID Update" form are linked. For them, Bahmni visits (final-list forms, prescriptions, lab results) are copied into Avni as read-only "Bahmni - …" visits. The only thing written to Bahmni is the person's Avni UUID (one patient attribute).

---

## 1. Access — the most important thing to agree with JSS IT

Two different kinds of access are needed. A VPN login for a person covers only the first.

| | Who uses it | What for | How |
|---|---|---|---|
| **A. People access** | Samanvay team (setup, checks, support) | One-time Bahmni setup, read-only DB checks, looking at patients | JSS VPN account per person |
| **B. Service access** | Our integration server (runs every 15 min, day and night) | Reading the visit feed and patients, writing the Avni UUID | See options below |

Our integration server runs on AWS and is shared with other projects, so a person's VPN login cannot be used by it. Options for B, in order of preference:

| Option | What JSS IT does | What we do | Notes |
|---|---|---|---|
| **1. HTTPS open to our server only** (recommended) | Allow Bahmni's HTTPS (port 443) from our server's fixed IP only | Share the IP | Simplest; nothing else on their network is exposed |
| 2. Site-to-site VPN | Set up an IPsec VPN between their network and our AWS network | Himesh sets up the AWS side | More work on both sides; stays up permanently |
| 3. Run the integration inside JSS | Give a machine in their network | Deploy and support it there | Most support effort for us; last resort |

**Only HTTPS is needed.** The service does not need the Bahmni database for Phase 1 (see section 6, note 1).

| Ask JSS IT | Needed for |
|---|---|
| Bahmni URL for pre-prod and for production | Service settings |
| Service access by option 1 or 2 above | Sync |
| VPN accounts for Samanvay team members | Setup and support |
| Is pre-prod a recent copy of production (same Bahmni version, forms, patients)? | UAT results must hold for production |

---

## 2. Bahmni (JSS side) — once per environment

| # | Item | Who | Why |
|---|---|---|---|
| B1 | Back-up / snapshot before changes | JSS | Safe rollback |
| B2 | Bahmni API user for the integration (read patients, encounters, concepts; edit person attributes) | JSS creates, shares password privately | The service logs in as this user |
| B3 | Person attribute type "Avni Subject UUID" (UUID `ceddfccf-7913-4a63-b60e-d3114f867e4b`, Text, not on the registration screen) | JSS runs our script, or we do it over VPN | This is where the link is stored |
| B4 | "View in Avni" section on the patient dashboard | JSS config team (also commit to `jss-config` for production) | Doctors open the person in Avni from Bahmni |
| B5 | Forms in Bahmni match the export our mappings were built from (10 Dec 2026 export) | JSS confirms; we compare if they changed since | A new answer that isn't mapped makes that visit fail |

## 3. Avni — once per org (UAT org first, then production org)

| # | Item | Who | Why |
|---|---|---|---|
| A1 | Metadata bundle + add-on uploaded (Bahmni forms, visit types) | Samanvay | Synced visits need these forms |
| A2 | Integration user in the org | Samanvay | The service writes visits as this user |
| A3 | "Individual ID Update" form has the Bahmni ID check `^(GAN\|SEM\|SIV\|BAM\|EME)[0-9]+$` | Samanvay | Bad IDs are stopped on the phone |
| A4 | Bahmni IDs seeded for the Phase 1 people | JSSCP field team | Only seeded people are linked |
| A5 | Avni web logins for doctors/testers who use "View in Avni" | Samanvay | The link opens Avni web |

**For UAT:** the IDs seeded in the UAT Avni org must exist in JSS pre-prod Bahmni, or nothing will link. Agree a list of 10–20 test people with JSS.

## 4. Integration DB and service — Samanvay / Himesh

| # | Item | Who | Why |
|---|---|---|---|
| S1 | Back up the integration DB | Himesh | Rollback |
| S2 | `int_env` row for Bahmni equal to the server's `AVNI_INT_ENV` (prerelease: `deploy/bahmni-int-env-prerelease.sql`; production needs none, default is `prod`) | Samanvay script, Himesh runs | Otherwise the Bahmni job is never scheduled |
| S3 | Settings: `OPENMRS_BASE_URL`, `OPENMRS_USER`/`PASSWORD` (B2), `BAHMNI_AVNI_API_*` (A2), `BAHMNI_INT_APP_TASKS=JssIdUpdateLink,BahmniEncounter,BahmniErrorRecords`, `BAHMNI_SCHEDULE_CRON` | Himesh | Passwords are never put in the code |
| S4 | Deploy branch `jss_ganiyari_dev` (migrations run on start) | Himesh | |
| S5 | Read-only checks `deploy/avni-int-checks.sql` | Samanvay | Confirms migrations, mappings, bookmark |

## 5. First run and UAT

| # | Check | Pass when |
|---|---|---|
| U1 | Startup log | "Bahmni: Main job SCHEDULED" |
| U2 | Link a test person (seed ID in Avni) | After the next run: "Avni Subject UUID" set on the Bahmni patient; "View in Avni" opens the right person |
| U3 | Past visits | That person's earlier Bahmni visits appear in Avni as "Bahmni - …" visits with the right answers |
| U4 | New visit | A visit entered in Bahmni after linking appears in Avni within one run |
| U5 | Edited visit | Changing a Bahmni visit updates the same Avni visit (no duplicate) |
| U6 | Unlinked person | Their visits do **not** appear in Avni, and no error is recorded |
| U7 | Wrong ID / ID not in Bahmni / same ID on two people | Shows in the "Bahmni link errors" report; nothing linked |
| U8 | Corrected ID | Editing the ID Update re-links to the right patient and removes the link from the old one |
| U9 | Prescriptions and lab results | Appear as "Bahmni - Medication" and "Bahmni - All_Tests_and_Panels" |
| U10 | Fields are read-only and the Bahmni visit types cannot be started by hand in Avni | |

UAT sign-off by JSS (doctors + JSSCP) on U2–U10.

## 6. Go-live differences

| Item | UAT | Go-live |
|---|---|---|
| Bahmni | JSS pre-prod | JSS production (same access steps, section 1) |
| Avni | prerelease, JSSCP_UAT_Org | app.avniproject.org, JSSCP production org |
| Bundle | current bundle | Rebuilt from production Bahmni data if forms changed since UAT |
| Integration DB change | Himesh | Script reviewed on the card, Himesh opens a write window, we run it |
| First run | Small | Processes every existing ID Update and copies all past visits — plan a quiet time, expect hours |

**Notes**
1. **Lab results:** the separate lab-results task (`BahmniLabResult`) reads the Bahmni database directly, and is not set up for JSS (no lab SQL file, no bookmark). It is left out of the task list. Past lab results still arrive when a person is linked (the catch-up reads all their visits through HTTPS). Whether *new* lab results arrive through the visit feed must be checked in UAT (U9); if not, it is a Phase 2 item, done over HTTPS rather than database access.
2. Photos/PDFs (e.g. ECG images) are not synced in Phase 1.
