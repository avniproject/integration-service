# UAT and Go-Live Checklist — JSS Bahmni → Avni (Phase 1)

What has to be in place before UAT and before go-live. As in the original plan (project tracker: "Integration Service Deployment — Linux service setup on JSS server with DB configuration"), the **integration service runs on a JSS machine**, next to their Bahmni, and we reach it through JSS's **VPN / jumpbox**.
Detailed commands are in [07-deployment-runbook.md](07-deployment-runbook.md); this page says *what* is needed, *from whom*, and *why*.

**Phase 1 scope:** only people whose Bahmni ID has been entered on the Avni "Individual ID Update" form are linked. For them, Bahmni visits (final-list forms, prescriptions, lab results) are copied into Avni as read-only "Bahmni - …" visits. The only thing written to Bahmni is the person's Avni UUID (one patient attribute).

**Plan:** UAT on JSS **pre-prod**, with the service installed on a pre-prod machine. That install is also the rehearsal for production: go-live repeats the same steps on the production machine.

```
JSS network (LAN)                                    Internet
┌─────────────────────────────────────────┐
│  Bahmni ◄──── Integration service ──────┼──HTTPS──► Avni (prerelease for UAT,
│                │                        │           app.avniproject.org for prod)
│                ▼                        │
│        Integration DB (PostgreSQL)      │
└──────────────▲──────────────────────────┘
               │ VPN / jumpbox (Samanvay team: install, upgrades, support)
```

---

## 1. From JSS IT — once per environment (pre-prod, then production)

| # | Item | Why |
|---|---|---|
| J1 | Linux machine or VM on the same network as Bahmni (2 CPU, 4 GB RAM, 20 GB disk is enough) — can be the Bahmni machine itself if it has room | Runs the integration service |
| J2 | Java 17 and PostgreSQL on it (or Docker), and a sudo/deploy login for us | Service + its database |
| J3 | VPN / jumpbox access for the Samanvay team — VPN: one shared profile, setup in [09-jss-vpn-access.md](09-jss-vpn-access.md) | Install, upgrade, look at logs and errors |
| J4 | **Outbound HTTPS** from that machine to Avni (`prerelease.avniproject.org` for UAT, `app.avniproject.org` for prod) and to AWS Cognito (Avni login) | The service writes visits into Avni |
| J5 | Bahmni API user for the integration (read patients, encounters, concepts; edit person attributes) | The service reads Bahmni and saves the link |
| J6 | Bahmni URL as seen from that machine (e.g. `https://<bahmni-host>`) | Service setting |
| J7 | Person attribute type "Avni Subject UUID" (`ceddfccf-7913-4a63-b60e-d3114f867e4b`) — we give the script, they run it or let us | Where the link is stored |
| J8 | "View in Avni" section on the patient dashboard (also committed to `jss-config` for production) | Doctors open the person in Avni from Bahmni |
| J9 | Confirm pre-prod is a recent copy of production (Bahmni version, forms, patients) and list form changes since our 10 Dec 2026 export | UAT results must hold for production; new answers need an add-on |
| J10 | Backup of Bahmni before J7/J8 | Rollback |

## 2. Avni — Samanvay (UAT org first, then production org)

| # | Item | Why |
|---|---|---|
| A1 | Metadata bundle + add-on uploaded | Synced visits need these forms |
| A2 | Integration user in the org | The service writes visits as this user |
| A3 | "Individual ID Update" Bahmni ID check `^(GAN\|SEM\|SIV\|BAM\|EME)[0-9]+$` | Bad IDs are stopped on the phone |
| A4 | Bahmni IDs seeded for the test people (UAT) / Phase 1 people (prod) | Only seeded people are linked. For UAT, the IDs must exist in pre-prod Bahmni — agree 10–20 test people with JSS |
| A5 | Avni web logins for doctors/testers who use "View in Avni" | The link opens Avni web |

## 3. Install the service on the JSS machine — Samanvay over VPN

Connect first: [09-jss-vpn-access.md](09-jss-vpn-access.md).

| # | Item | Notes |
|---|---|---|
| S1 | Create the integration DB (`avni_int`) and DB user | Empty DB; migrations run on first start |
| S2 | Copy the jar built from `jss_ganiyari_dev`; set it up as a Linux service (systemd), log folder `/var/log/avni-int-service` | Restarts on reboot |
| S3 | Settings (environment file, readable only by the service): `AVNI_INT_DATASOURCE`, `AVNI_INT_DB_USER/PASSWORD`, `AVNI_INT_ENV=prod`, `OPENMRS_BASE_URL`, `OPENMRS_USER/PASSWORD` (J5), `BAHMNI_AVNI_API_URL`, `BAHMNI_AVNI_API_USER/PASSWORD` (A2), `BAHMNI_INT_APP_TASKS=JssIdUpdateLink,BahmniEncounter,BahmniErrorRecords`, `BAHMNI_SCHEDULE_CRON` (e.g. every 15 min), `BAHMNI_SCHEDULE_CRON_FULL_ERROR` (e.g. nightly) | `AVNI_INT_ENV=prod` on both pre-prod and production machines: the machine runs only JSS, so no `int_env` row is needed |
| S4 | Start; check the log for "Bahmni: Main job SCHEDULED" | |
| S5 | Run `deploy/avni-int-checks.sql` | Migrations, mappings, settings, bookmark |
| S6 | Nightly `pg_dump` of the integration DB on that machine | Rollback / recovery |

The visit feed starts at "now" on the first run; past visits come in when each person is linked.

## 4. Error report for JSSCP

The "Bahmni link errors" report (`reports/bahmni-link-errors.sql`) reads the integration DB. With the DB inside JSS, our Metabase cannot reach it. Choose one:

| Option | Effort |
|---|---|
| JSS IT runs the query (or a small script that emails the CSV) | Lowest for us |
| JSS's own reporting tool (if any) connects to the DB | JSS IT |
| Allow our Metabase to reach the DB (VPN/allow-list) | JSS IT + Himesh |

## 5. UAT checks (on pre-prod)

| # | Check | Pass when |
|---|---|---|
| U1 | Service starts | "Bahmni: Main job SCHEDULED" in the log |
| U2 | Link a test person | Next run: "Avni Subject UUID" set on the Bahmni patient; "View in Avni" opens the right person |
| U3 | Past visits | That person's earlier Bahmni visits appear in Avni with the right answers |
| U4 | New visit | A visit entered in Bahmni after linking appears in Avni within one run |
| U5 | Edited visit | Updates the same Avni visit (no duplicate) |
| U6 | Unlinked person | Their visits do **not** appear in Avni |
| U7 | Wrong ID / not in Bahmni / same ID on two people | Shows in the link-error report; nothing linked |
| U8 | Corrected ID | Re-links to the right patient; old patient unlinked |
| U9 | Prescriptions and lab results | Appear as "Bahmni - Medication" and "Bahmni - All_Tests_and_Panels" |
| U10 | Synced visits are read-only and can't be started by hand in Avni | |

Sign-off by JSS (doctors + JSSCP) on U2–U10.

## 6. Go-live

Repeat sections 1–3 on the **production** machine, with these differences:

| Item | UAT | Go-live |
|---|---|---|
| Bahmni | JSS pre-prod | JSS production |
| Avni | prerelease, JSSCP_UAT_Org | app.avniproject.org, JSSCP production org |
| Bundle | current bundle | Rebuilt or add-on if production forms changed since UAT (J9) |
| First run | Small | Links every existing ID Update and copies their past visits — plan a quiet time, expect hours |

**Notes**
1. **Lab results:** the separate `BahmniLabResult` task (direct Bahmni DB query) isn't set up for JSS and is left out. Past lab results arrive with the link catch-up; whether new ones arrive through the visit feed is checked in U9. If not, it is a Phase 2 item. (Running inside JSS, DB access would be possible if it is needed.)
2. Photos/PDFs (e.g. ECG images) are not synced in Phase 1.
3. Upgrades: build the jar from the branch, copy it over VPN, restart the service. Himesh's jumpbox Makefile commands (tracker: "Makefile Commands … used via Jumpbox") should be reused if they cover this.
