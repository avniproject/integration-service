# Demand registration from Avni — engineering reference

This is the detailed reference for whoever actually builds this feature — every rule with the
reasoning behind it, the full list of test scenarios, and the effort estimates. If you just need
to know what's changing and who's doing what, read `goonj-demand-avni-registration-summary.md`
instead — it has the same step-by-step journey in plain language, and is what to share with the
wider team. This document goes a lot deeper than most people will need.

It has two parts. The first explains the design and the decisions behind it. The second, the
[Implementation walkthrough](#implementation-walkthrough-file-by-file), shows file by file where
each change goes. Decisions live in the first part; the walkthrough only shows how to build them.

## What we're building, in one sentence

Today a Demand can only be created in Salesforce, and this service copies it into Avni. Some
partner teams are losing their Salesforce logins, so they need a way to start a Demand in Avni
instead — and once they do, that Demand still has to reach Salesforce, get processed there, and
have its updates travel back.

---

## A few terms, so the rest of this makes sense

**Avni** is the mobile and web app field teams use to collect data. **Salesforce** is Goonj's
system of record for Demand — it's where Demand Codes get generated and where the approval
workflow (Demand Assignment, Demand Validation, Demand Post-Validation) happens. This
integration service sits between the two, moving records back and forth on a timer that runs
every few minutes. It doesn't store anything of its own.

Right now, syncing only ever goes one way for any given kind of record: something reads from
Salesforce and writes into Avni, or reads from Avni and writes into Salesforce, never both for the
same thing. Demand today is a read-from-Salesforce-only case.

When a Demand is copied into Avni, it carries a hidden tag — Salesforce's own ID for that record.
That's how future syncs know "this Avni record and that Salesforce record are the same Demand"
rather than creating a duplicate every time the sync runs. The flip side is the Avni record's own
ID, which we'll send to Salesforce so it can recognise a record it's already seen. Both ideas
matter a lot to how we avoid duplicates, and come up again below.

---

## How things work today

```
   Salesforce                                    Avni
  ┌───────────┐   "any new or changed          ┌───────────┐
  │  Demand    │    Demands since last time?"   │  Demand    │
  │  created   │ ─────────────────────────────► │  record    │
  │  here      │   copy each one into Avni,     │  appears   │
  │            │   tagged with Salesforce's     │  here      │
  │            │   own ID for it                │            │
  └───────────┘                                 └───────────┘
```

Salesforce is asked, on a schedule, "anything new or changed since I last asked?" Every Demand
that comes back becomes a record in Avni, carrying Salesforce's ID. If Salesforce later sends the
same Demand again — say its status changed to Approved — the existing Avni record gets updated
rather than duplicated, because that tag matches.

Nothing goes the other way today. If someone tried to start a Demand in Avni right now, it would
simply sit there — the code that would send it onward to Salesforce doesn't exist; it's a
placeholder that throws an error if it's ever called.

The reassuring part: this "other direction" already exists in this codebase for three other kinds
of records — Distribution, Activity, and Dispatch Receipt. We're not inventing a new pattern here,
just extending an existing one to Demand.

---

## Who registers a Demand, and what they can do

For now this is a **Data POC feature on the Avni webapp**, not a field-team feature — field teams
get this in a later pilot. A Data POC can only **create** a Demand for their own account and
geography, but can **view** every account and geography.

## How the new flow will work

```
   Avni                                          Salesforce
  ┌────────────┐                                ┌────────────┐
  │  Demand    │  not linked yet, and           │  record    │
  │  created   │  submitted → send to SF ─────► │  created,  │
  │  in Avni   │  (carries the Avni source ID,  │  Demand    │
  │  by Data   │   which SF must store          │  Code      │
  │  POC       │   mandatorily on its record)   │  assigned  │
  └────────────┘                                └────────────┘
        ▲    │                                         │
        │    └──── edits keep syncing up ─────────────►│
        │            (same push, until assigned)       │
        │                                               │
        └── Demand Code, then later status ◄────────────┘
            (Assigned, DV, DPV) — all via the
            pull sync that already exists today,
            completely unchanged, matching by
            the Avni source ID if present, else
            Salesforce's own Demand ID
```

A Data POC fills in the Demand form on the Avni webapp. There's no separate approval step — the
Data POC is the only person involved, so a second "verified" tick by the same person would just be
them confirming their own work. **Submitting the completed form is what triggers the first send**
to Salesforce, carrying the Avni record's own source ID. Salesforce creates the record, generates
the Demand Code, and is required to store that Avni source ID against its own record — that's what
makes the eventual match-up work.

**This service never waits for or depends on that push's response to contain anything.** The
Demand Code, and everything else about this Demand, arrives back in Avni through the ordinary
Salesforce-to-Avni pull sync — the one that already exists today, unchanged in mechanism. It simply
picks this Demand up on its next scheduled run, exactly the way it already picks up every
Salesforce-originated Demand. The one new piece of logic sits in how that pull decides which Avni
record to update: by the Avni source ID, if the incoming record carries one, otherwise by
Salesforce's own Demand ID — the same fallback this codebase already uses for records that have
never touched Avni.

That first push isn't the end of the Avni-to-Salesforce direction, though. The Data POC can keep
editing the Demand afterward, and **those edits keep syncing up to Salesforce** — not just once —
for as long as the Demand hasn't been assigned to a Processing Center. Salesforce's upsert
behaviour is what makes this safe: every edit just updates the same linked record.

The moment a Demand is **assigned**, that stops. From then on the Demand belongs entirely to
Salesforce, and status changes — Assigned, Demand Validation, Demand Post-Validation — flow back
down into the same Avni record, using that same existing pull. This lock is enforced at three
separate points, not just one: Avni's own form stops allowing edits; this service stops invoking
the upsert call for that Demand at all; and Salesforce's endpoint should also reject an upsert for
an already-assigned Demand, purely as a backstop for the lag between the two. More on this below.

---

## Where the Demand Code comes from

Every Demand Code looks like `2026/ACC-270688/ASM/383` — four pieces stitched together: the year,
a code for the account, a code for the initiative, and a running number.

Avni simply cannot generate this code, and shouldn't try to. That last number is a counter that
only Salesforce can keep track of — Avni has no way of knowing the previous Demand for that
account was number 382. So the code always gets created in Salesforce and copied back afterwards.

In practice, this means the Demand Code doesn't exist yet at the moment someone registers a
Demand. **The registration form should not show this field at all** — it only appears once the
round trip described above finishes and syncs back. Showing an empty or placeholder code field on
the form itself would raise exactly the "why is this blank / is it broken" confusion that leaving
it off avoids entirely.

What we do have to get right on our side: the account and initiative fields both come from what
the user filled in inside Avni, and they feed directly into the code Salesforce builds. If our
conversion from Avni's fields into Salesforce's fields gets those wrong, Salesforce can't build a
correct code at all.

---

## The rules we've agreed to build around

These answer one underlying question: what stops the same Demand from being created twice, or
being edited in two different places at the same time?

| Rule | What it means |
|---|---|
| The Demand Code only ever comes from Salesforce | Avni can't generate it — see above. |
| Salesforce's new endpoint has to behave as an "upsert," keyed on the Avni record's ID | Updates the existing record if Salesforce has seen this Avni ID before; only creates new if it hasn't. Sending the same Demand twice is harmless. Salesforce may also just ignore a repeat and do nothing. |
| We keep syncing a Demand up to Salesforce until it's assigned | The first push creates it in Salesforce; every edit after that keeps updating the same linked record via upsert. This stops the moment the Demand is assigned to a Processing Center. |
| Once a Demand is assigned, it belongs to Salesforce | No further edits sync up from Avni, from any direction. Corrections from that point happen in Salesforce. |
| Editing in Avni is allowed right up until assignment | Not "until approval" — the precise trigger is assignment to a Processing Center. Edits made before that point do reach Salesforce; see the lock section below for what happens at assignment itself. |
| Duplicate-Demand checking happens in Salesforce | Not in Avni. |
| Registration starts switched off for everyone | Turned on only for the specific groups that need it — same switch controls when the feature goes live. Only Data POCs get it for now, on the webapp; field teams are a later pilot. |
| When the existing pull sync writes a Demand into Avni, it matches by the Avni source ID if the Salesforce record carries one, else by the Salesforce Demand ID | This is pull-side logic, not push-side — the push always carries the Avni source ID by definition. Avni-originated Demands have a source ID to match on; Salesforce-originated ones only ever have the Demand ID, exactly as today. |

Coordinating the actual deployment across Salesforce, this service, and Avni is also part of what
we've agreed, but that's a rollout question rather than a sync-behaviour one — it has its own
section near the end of this document.

### What happens when a Demand is assigned — the three-layer lock

Once a Demand is created in Avni, a Data POC can keep editing it, and those edits keep syncing up
to Salesforce, right up until an internal Goonj team (MMT) assigns the Demand to a Processing
Center. At that instant, editing has to stop everywhere at once — and it's stopped in three places
independently, not just one:

- **Avni's own form** stops allowing edits on that Demand the moment the assigned status syncs
  down.
- **This service** stops invoking the upsert call for that Demand entirely, even if an edit is
  somehow still sitting there waiting to be sent.
- **Salesforce's endpoint** should also reject an upsert call for a Demand that's already assigned.

That third layer exists specifically to cover the lag between the two systems: Salesforce's own
assignment update and Avni's edit-lock don't happen in the same instant, so there's a brief window
where Avni might not yet know a Demand has been assigned. If Salesforce's endpoint also refuses a
late upsert during that gap, no edit can slip through no matter which side is slower to notice.

This is a real change from what an earlier draft of this plan assumed — that edits inside this
window would be silently discarded, with a warning shown to the user. That's no longer the design:
edits made before assignment genuinely reach Salesforce via the ongoing upsert, and only edits
attempted *after* assignment are blocked — and blocked outright, not warned-and-allowed.

Before the very first push — meaning before the Data POC has submitted the Demand at all — editing
is unaffected by any of this; nothing has been sent to Salesforce yet.

### Why the upsert behaviour is doing so much of the work

Because Salesforce recognises a Demand by its Avni-side ID, sending the same Demand twice is
harmless. That one decision quietly covers several situations that would otherwise each need
their own careful handling:

- We successfully push a Demand, but saving its Salesforce ID back onto the Avni record fails.
  The next cycle just pushes it again, Salesforce recognises it, and nothing duplicates.
- A user resubmits after their connection drops. Same underlying Demand, same result — one record.
- We retry after a timeout where we genuinely don't know whether the first attempt succeeded.
  Retrying is always safe.

Without that upsert behaviour, every one of these would risk creating a duplicate Demand with a
duplicate code.

---

## Reconciling the requirement sheet's flow rules

The original requirement sheet lays out a few rules about when a Demand can and can't change.
Here's how each one actually plays out given the decisions above:

| The sheet says | What actually happens |
|---|---|
| Locked after approval — no edits, no line-item, quantity or material changes | The precise trigger is **assignment to a Processing Center**, not approval generically. Before that, edits are allowed and do sync up to Salesforce. Enforced at three layers — Avni's form, this service, and Salesforce's own endpoint — see above. |
| Status changes must show on the dashboard as a Demand moves through approval | Already handled by the existing Salesforce-to-Avni sync. No new code — just needs covering in testing. |
| Warn on duplicate Demands | Moved entirely to Salesforce. Avni performs no check of its own. |
| Resubmitting after a failure must not create a second Demand Code | Guaranteed by Salesforce's upsert behaviour, not by any retry logic on our end. |

### One thing worth being precise about: submitting isn't approving

Submitting the Demand form is a Data POC action, done entirely in Avni, and it's what triggers the
first send to Salesforce. **Demand Status**, by contrast, is set by Salesforce and synced down into
Avni — it's read-only there, changes throughout the Demand's life (including after assignment), and
it's what actually controls the edit lock.

Avni never assigns or approves anything itself — that happens entirely in Salesforce, and Avni
only receives the result. That's what makes the assignment-based lock possible at all: Avni knows a
Demand is locked because the status tells it so, not because of anything a Data POC ticks.

---

## What actually needs to be built

| Piece | What it does | Precedent to build from |
|---|---|---|
| A watcher | Polls Avni every cycle for Demand records that are complete (submitted) and not yet assigned | Same pattern as the existing Distribution watcher |
| A push gate | Pushes on the first complete save, and keeps pushing on every later edit — stops the moment the Demand is assigned | Simple check, nothing new architecturally |
| A field converter | Avni fields → Salesforce fields, including the account and initiative values the Demand Code needs | Distribution's converter does almost exactly this |
| A line-item converter | The form's repeating second section — material type, kit type, quantity, sub-types | Both Dispatch and Distribution already handle repeating line items |
| A Dispatch Address converter | Shapes the Avni address the way Salesforce expects | The reverse direction (reading an address out of Salesforce) already exists |
| The call to Salesforce | Sends the converted data to the new endpoint, on every push, always carrying the Avni source ID | Calling pattern exists; the endpoint itself doesn't — Goonj's Salesforce team has to build it |
| The assignment stop | Once a Demand syncs down as assigned, stop invoking the upsert for it | New logic — the counterpart to the push gate |
| Identifier precedence in the existing pull | The existing Salesforce-to-Avni pull worker (`Demand.java` / `DemandEventWorker`) always keys the Avni `externalId` on Salesforce's own Demand ID today. It needs updating to check for and prefer an Avni source ID first, falling back to the Demand ID only when none is present | This is a change to *existing* pull-side code, not new push-side logic — small, but it's the piece that actually links an Avni-originated Demand to the same record once the pull picks it up |
| A separate progress marker | This direction needs its own "where did I leave off," independent of the existing pull | Small, low-risk addition |
| Dispatch Address subject type | A new Avni subject type — First Name = Dispatch Address Name, District (an "Address" concept typed as **Location**, set to an existing District), the existing "Account  name" concept (name only — no Account ID), text fields for Block, Village, Tola/Mohalla, City, Street and Postal Code, and Salesforce's Dispatch Address ID as the externalId link — **this SF ID is what gets sent in the Demand creation request**, not just a linking detail | Follows the same linking pattern as Demand itself; on the Demand form it's a Subject-type question, filtered by the State of the Demand's location, and Account auto-fills from the chosen address. Using an existing District (not a new location) means this never hits the address-resolution failures that already affect Demand/Dispatch/Inventory |

The Salesforce endpoint is the biggest external dependency — nothing here can be proven working
until it exists, so that conversation with Goonj should start early. On our side, the identifier
precedence change in the existing pull worker matters most: miss it, and the pull keeps keying
every Demand on Salesforce's own ID as it always has, so an Avni-originated Demand's status updates
never match back to the record the Data POC actually created — creating a duplicate in Avni instead
of updating the original.

**The approach for Dispatch Address is settled: it's its own Avni subject**, linked to Salesforce
the same way Demand is. Every Account (office) has an address associated with it, and the Demand
creator picks one from this subject list when raising a Demand — so Avni needs that list before
the form can work at all.

**How it gets there is decided: this service pulls Dispatch Addresses from Salesforce's API**, the
same way Inventory items are pulled today. Avni holds a read-only copy; nobody creates or edits a
Dispatch Address in Avni. It's a small, infrequent load — dispatch addresses don't change often.
The bulk-upload option was dropped. Details, endpoint checklist and risks are in
[Implementation walkthrough](#implementation-walkthrough-file-by-file) §9.

**The location question is settled too: each Dispatch Address subject gets the District of choice**
— an existing entry in Avni's own location hierarchy, not a new one that has to be created. This
matters because every existing entity in this codebase (Demand, Dispatch, Inventory) requires a
resolvable State and District to create a subject at all — `GoonjEntity.getAddressMap()` throws a
`RuntimeException` before ever calling Avni's API if either is blank, and Avni's own server can
separately reject the subject if that combination isn't in its location hierarchy (this is the
`AddressNotFoundError` already flagged as the largest error category in the existing Goonj sync).
Using an existing District sidesteps both failure modes entirely — there's no location-creation
question to answer, because nothing new is ever being created. (Nothing in this codebase's `avni`
client module creates locations today either way — every existing entity only ever references one
that already exists — so this decision also means we're not relying on a capability that may not
exist.)

Block, Village, Street and the rest of the address are plain text fields on the Dispatch Address
form — the same as every other Salesforce-pulled subject (Demand, Dispatch, Inventory), which all
stop at District. Village level was considered on 24 Nov and dropped: it would need a new four-level
address map, and more Salesforce addresses would fail on location mismatch. The Demand also stays at
District; State level was considered and dropped because the live Demand pull sends State + District.
Each address part is its own text field, not one combined "Full address" field — confirmed with
Himesh on 24 Nov, as separate fields are easier to maintain when the address format changes.

---

## Which APIs this actually uses

Everything below is either an API that already exists and gets reused as-is, or a new one that has
to be built. Nothing in between.

| Direction | API | Status | Notes |
|---|---|---|---|
| Avni → this service | `GET /api/subjects` | **Existing** — Avni's own platform API | Already how the watcher pattern works for Distribution, Activity, and Dispatch Receipt. `AvniSubjectRepository.getSubjects()` in this codebase. |
| This service → Avni | `POST /api/subject` | **Existing** — Avni's own platform API | Used by the existing pull sync to write or update a Demand in Avni — `AvniSubjectRepository.create()`. This is the same call, on the same existing pull cycle, that brings the Demand Code back in; nothing new is added here except which identifier it matches on (see the rules above). |
| This service → Avni | `PUT /api/subject/{id}` | **Existing, but not expected to be used here** | `AvniSubjectRepository.update()`. In this codebase today it's used exactly once — by `DispatchEventWorker`, to remove a single line item after an upstream deletion — not a general-purpose update, and not needed for this feature. |

There is **no PATCH method anywhere in this codebase** — `AvniHttpClient` only implements GET,
POST, PUT, and DELETE. Worth stating plainly since it's easy to assume a partial-update verb
exists somewhere given how often "upsert" comes up in this plan; it doesn't, and nothing here needs
one.
| Salesforce → this service | `DemandService/getDemands` | **Existing** — already live today | The current pull-direction endpoint. Keeps working exactly as-is for status updates flowing down (Assigned, DV, DPV) — nothing changes here. `DemandRepository.GET_DEMANDS_PATH` in this codebase. |
| This service → Salesforce | *(no endpoint yet)* | **New — Goonj's Salesforce team has to build this** | The single biggest piece of new work in this whole feature. Needs to accept a Demand, behave as an upsert keyed on the Avni record's ID, and (ideally) reject an update for an already-assigned Demand. Other push-direction entities in this codebase call resource paths like `/web/distribution` and `/web/media` — a Demand endpoint would likely follow that same naming convention, but the exact path and payload shape is Goonj's call. |
| Salesforce → this service | `getDispatchAddresses` *(no endpoint yet)* | **New — Goonj's Salesforce team has to build this** | A `DemandService/getDemands`-style read endpoint listing Dispatch Addresses, so this service can pull them. A small, infrequent load rather than a continuous sync. What it must return is in the [Implementation walkthrough](#implementation-walkthrough-file-by-file), §9.4. |

On our side, none of this needs a new *Avni* API — the Avni platform already exposes everything
this feature needs. What's missing is entirely on Salesforce's side, plus the new code in this
service that calls the existing Avni APIs in the new direction.

---

## Who's doing what

Two groups are involved. Everything on our side — both the Avni form work and the code in this
service — sits with the same team, but they're genuinely different kinds of work, so it's worth
keeping them distinct below.

**Goonj's Salesforce team needs to:**

- Build the new endpoint that accepts a Demand and behaves as an upsert.
- Generate the Demand Code on that same endpoint, following the year / account / initiative /
  sequence logic.
- Run the duplicate-Demand check on their side.
- Confirm the picklists that are still incomplete — disaster type, target community, and which
  kit types have sub-types.
- Decide whether a repeat update that Salesforce chooses to ignore should still tell us anything.
- Make sure Salesforce's own endpoint rejects an upsert for an already-assigned Demand — the
  backstop layer of the assignment lock.
- Build the `getDispatchAddresses` read endpoint so this service can pull Dispatch Addresses.
- Deploy their endpoint first, before we deploy anything.

**On the Avni side, the form work involves:**

- Creating the Dispatch Address subject type itself — the prerequisite before the Demand form can
  reference it at all.
- Building the Demand form, with all its fields, including the Dispatch Address Single Select
  filtered by the chosen Account.
- Building the line-items section, including the kit sub-types.
- Field validations — dates in the right order, quantities that make sense, fields that only
  appear conditionally.
- The edit rule that keys off the Demand being **assigned**, not "approved," and with no separate
  approval step of its own.
- Access control: Data POCs can create only for their own account and geography, but can view all
  of them — and registration is Data-POC-only for now, on the webapp, with field teams a later
  pilot.
- Making sure registration starts switched off, and can be turned on only for the intended roles.

**And the integration code involves:**

- The watcher and the push gate — pushing on the first complete save, and on every edit after that,
  until assignment.
- The Dispatch Address subject type, and the pull that brings its data in from Salesforce.
- The two converters — one for the Demand's own fields, one for its line items — plus the Dispatch
  Address conversion.
- The call to Salesforce, on every push.
- Updating the existing pull worker to match by Avni source ID first, falling back to Salesforce's
  own Demand ID.
- Stopping the upsert entirely once a Demand syncs down as assigned.
- Deciding which identifier to use, and keeping a separate progress marker for this direction.
- Error handling, so a failed push gets retried rather than silently disappearing.
- Deploying second, after Salesforce, with registration only opened up last.

Nothing here is provably working until Salesforce's endpoint exists, even though most of the Avni
side can be built and tested against a stand-in before that happens. The form work and the
integration code can run alongside each other too — they only really need to meet at testing time,
so the form shouldn't be left until last just because it feels like the smaller piece.

---

## Open questions

**Who's building the Salesforce endpoint, and by when?** This is the biggest blocker — nothing
goes live without it, and it has the longest lead time of anything here, so it's worth raising
first.

**What are the final picklists?** Disaster type currently has no options listed at all. Target
community is only partially filled in. And of the fourteen kit types in the form, only three —
CFW, Marriage Kits, and Vaapsi — have documented sub-types; it's unclear whether the rest have any
at all. Both the form and the field mapping depend on these being settled first, or the work gets
done twice.

**Who can void a Demand, and when?** The requirement sheet allows voiding a duplicate Demand but
bars deleting one once it's assigned — it's not yet clear whether that's a Data POC action, an
MMT/Sanjha-team action, or both, and whether it differs before and after assignment.

**As originally raised in the notes:** *"Dispatch Address - Do we build an Integration workflow for
Dispatch Address sync as well, Or if this doesnt change regularly, we can just do a bulk upload like
we do for Locations?"* **Decided: pulled from Salesforce's API** — see the Dispatch Address section above.

### Already settled

**The push's response is never depended on for anything.** This service doesn't wait for or parse
Salesforce's immediate reply to the push for a Demand ID or Code — it only needs the push to
succeed (or fail and be retried). What actually links an Avni-originated Demand to its Salesforce
record is Salesforce mandatorily storing the Avni source ID it was sent, and the existing pull sync
later finding that Demand and matching it back by that same source ID.

This is a real simplification over an earlier draft of this plan, which assumed the round trip
depended on Salesforce's push response carrying a usable ID, and that a response without one would
be a silent failure mode worth designing around. It isn't one: the pull sync doesn't care what the
push responded with, only what Salesforce ends up storing.

**The edit lock keys off assignment to a Processing Center, not approval generically or the Demand
Code appearing** — enforced at three layers (Avni's form, this service, and Salesforce's own
endpoint). See the lock section above.

**Edits sync up to Salesforce continuously, not just once**, for as long as a Demand is unassigned.
This replaces an earlier assumption in this plan that the push was a one-time create — it isn't.

**Who gets access, and to what.** Data POCs only, for now, on the Avni webapp — field teams are a
later pilot, not this phase. A Data POC can create a Demand only for their own account and
geography, but can view every account and geography.

**Each Dispatch Address subject's location is the District of choice** — an existing entry in
Avni's location hierarchy, never a new one. This removes the location-creation question entirely:
there's no need to check whether Avni can create a new location, because nothing new is being
created, and the address-resolution failures already affecting Demand/Dispatch/Inventory don't
apply here.

**There is no separate approval or "verified" step.** A Data POC is the only person involved, so a
second tick by the same person to confirm their own work adds nothing. Submitting the completed
form is what triggers the first send to Salesforce.

---

## Test scenarios

These are the situations that should demonstrably work — or fail safely — before this feature is
considered done.

| # | Scenario | Setup | Action | Expected result |
|---|---|---|---|---|
| 1 | A new Avni Demand successfully reaches Salesforce | A Data POC fills in the Demand form on the Avni webapp | They submit it, and the sync cycle runs | A matching Demand appears in Salesforce with every field correctly mapped |
| 2 | The Demand Code comes back to Avni | The Demand from #1 now exists in Salesforce with a code, carrying the Avni source ID it was sent | The existing pull sync runs on its normal schedule | The same Avni Demand — not a new one — now shows the Demand Code, matched back by its Avni source ID |
| 3 | A status change doesn't create a duplicate | The Demand from #1–2 is already linked | Salesforce moves its status to Approved | The existing Avni record updates in place; the total number of Demands in Avni doesn't increase |
| 4 | A draft Demand isn't sent anywhere | A Data POC has started the Demand form but not yet completed and submitted it | A sync cycle runs | Nothing is sent to Salesforce; the Demand simply stays in draft in Avni |
| 5 | A linked Demand is never pushed again | A Demand already has a Salesforce link | Sync cycles run repeatedly | The push never fires again for that Demand — no repeat calls to Salesforce at all |
| 6 | The pull correctly avoids a duplicate | A Demand pushed from Avni now exists in Salesforce, carrying the Avni source ID | The existing pull sync picks it up | It matches by the Avni source ID and updates the original Avni record — it must not fall back to Salesforce's own Demand ID and create a second one |
| 7 | Resubmitting after a dropped connection is safe | A user submits, loses connection before confirmation, and submits again | Both attempts reach Salesforce | Exactly one Demand and one Demand Code exist in Salesforce |
| 8 | Editing before submission works as expected | A Demand is still being drafted in Avni | A Data POC edits a field and then submits it | The version sent to Salesforce is the edited one, not the original |
| 9 | Edits before assignment keep syncing up | A Demand is already linked and unassigned | A Data POC edits a field, then a sync cycle runs | The edited version reaches Salesforce and updates the same linked record — no duplicate |
| 10 | Editing is blocked the instant a Demand is assigned | The assigned status has reached the device | A Data POC tries to change quantity or material | The edit is blocked by the Avni form |
| 10a | The lock holds even if Avni hasn't caught up yet | A Demand has just been assigned in Salesforce, but that status hasn't synced down to Avni yet | The integration service or Salesforce receives an upsert for that Demand anyway | This service does not invoke the call for an already-assigned Demand; if it somehow did, Salesforce's endpoint rejects it |
| 11 | Duplicate detection happens on Salesforce's side | An existing Salesforce Demand already matches on account, initiative, material, and date | A near-identical Demand is pushed from Avni | Salesforce applies its own duplicate handling; Avni performs no check of its own |
| 12 | Someone without permission can't register a Demand | A user's role hasn't been enabled for Demand registration | The user opens Avni | There's no option to register a Demand at all |
| 13 | A Salesforce outage doesn't lose the Demand | Salesforce's endpoint returns an error or times out | A push is attempted | The Demand isn't lost — it's recorded as a retryable error, using the same handling already used elsewhere, and gets retried on a later cycle |
| 14 | The pull sync uses the right identifier for each Demand | One Demand started in Avni and carries an Avni source ID on its Salesforce record; another started in Salesforce and has never had one | The pull sync processes both | The Avni-originated one is matched and updated by its Avni source ID; the Salesforce-originated one falls back to being matched by Salesforce's own Demand ID, exactly as it does today |
| 15 | Demands created directly in Salesforce still work exactly as before | A Demand is created in Salesforce with no Avni involvement | A sync cycle runs | It appears in Avni exactly as it does today — nothing about the existing path regresses |
| 16 | Partners who keep their Salesforce access are unaffected | A partner still has Salesforce access | They create a Demand there as usual | Nothing changes for them |
| 17 | An unmapped value fails clearly | A picklist value chosen in Avni has no equivalent set up in Salesforce | A Demand is submitted using it | It fails with a clear "no mapping found" message rather than silently sending the wrong value |
| 18 | The two sync directions don't interfere with each other | Both directions have pending work in the same cycle | The job runs | Each direction processes its own records fully, without disturbing the other's progress marker |
| 19 | The Demand Code is formatted correctly | An Avni-originated Demand has completed its round trip | The code is inspected | It follows year / account code / initiative code / running number, and the number is unique per account |
| 20 | The dashboard reflects the Demand's progress | A Demand moves through its approval stages in Salesforce | A sync runs after each change | Avni's dashboard shows the correct current status each time, with the Demand Code visible |
| 21 | A Data POC can only create for their own scope | A Data POC's account and geography are set up in Avni | They open the Demand form | Only their own account is available to create against, but they can still view Demands for other accounts and geographies |
| 22 | Dispatch Address is scoped to the Demand's State | A Data POC picked a location on the Demand's first screen | They open the Dispatch Address field and pick one | Only addresses in that State are offered, and Account fills in automatically from the chosen address |

---

## The order this needs to happen in

Getting this sequence wrong means either Demands pile up in Avni with nowhere to go, or Salesforce
starts receiving calls it isn't ready to handle.

**First, agree.** Settle the open questions above with Goonj — the Salesforce endpoint has the
longest lead time of anything here, so start that conversation immediately. Get the final
picklists sorted too, since building the form or the field mapping ahead of that just means
redoing the work later. Get the Dispatch Address pull running first, since the form can't offer a
real address list without it.

**Then build, on both sides at once.** Goonj's Salesforce team builds the endpoint. We build the Avni
form — with registration deliberately left switched off — and we build the integration code
alongside it. All three can happen in parallel, and our integration code can be tested against a
stand-in without waiting for Goonj's endpoint to exist.

**Then test, in stages.** Start against a stand-in, before Goonj's real endpoint is ready, for
everything that doesn't need Salesforce itself — the draft case, permissions and account scoping,
editing before submission, and unmapped values. Once the real endpoint exists on a
staging Salesforce org, run the rest — the happy path, the Demand Code coming back, duplicate
protection, resubmission, edits continuing to sync before assignment, the lock at assignment
holding on all three layers, outage handling, identifier precedence, and the code format itself.
Separately, confirm nothing about the existing Salesforce-to-Avni path has broken. Finally, walk
the full loop end to end on staging before anything touches production.

**Then deploy, strictly in order.** Salesforce goes first. Our service goes second — and at this
point, nothing actually happens yet, because registration is still switched off for everyone.
Then wait a day or two, deliberately, to confirm both deployments are stable before any real data
starts moving. Only then does registration get switched on for the intended groups — that's the
actual moment this feature goes live.

**Then watch.** Confirm the first real Demands make it all the way through — created in Avni,
pushed to Salesforce, the code coming back, and status updates flowing down afterward.

---

## A rough sense of effort

These figures cover only the Avni side of this — the form and configuration work, plus the
integration code. Goonj's own Salesforce work isn't estimated here at all, and it sits squarely on
the critical path; nothing goes live without it. Treat these numbers as a planning aid, not a
commitment — they're sized against comparable work already sitting in this codebase.

| Work | Person-days |
|---|---|
| Analysis and solutioning | ~1 |
| Avni form & config — Demand | ~1 |
| Avni form & config — Dispatch Address | ~1 |
| Integration service — Demand | ~2 |
| Integration service — Dispatch Address | ~2 |
| UAT | ~2 |
| Deployment | ~1 |
| **Total** | **~10** |

Split by entity rather than by kind of work, since Dispatch Address turned out to be substantial
enough on its own to track separately — a new subject type, its own field mapping, and its own
sync decision, alongside the Demand work itself.

**Analysis and solutioning (~1)** covers what's left to close out after this plan — settling the
open questions with Goonj, confirming the Dispatch Address endpoint spec, and any remaining design
decisions before implementation starts. The bulk of solutioning is already behind this plan, not
ahead of it.

**Avni form & config** is split Demand (~1) and Dispatch Address (~1). Demand's form is the larger
build in absolute terms — all its fields, the line-items section, the edit rule, access scoping —
but Dispatch Address's own form/config work (its subject type definition, the District-of-choice
location, the Subject question on the Demand form filtered by State) is real enough to warrant its
own day rather than being absorbed into Demand's number.

**Integration service** is likewise split Demand (~2) and Dispatch Address (~2). Demand's piece
covers the watcher, the field and line-item converters, the call to Salesforce, the identifier-
precedence change in the existing pull worker, and the assignment-triggered stop. Dispatch
Address's piece covers the pull from Salesforce, a near-copy of the Inventory pull. The location
question that used to make this unpredictable is resolved (District of choice, an existing Avni
location — no location-creation risk to price in).

**UAT (~2) and Deployment (~1)** are tighter than earlier passes assumed, on the view that a well
specified plan reduces rework risk substantially — most of the "wait, what should happen here?"
churn has already happened in this conversation, not left for implementation or testing to surface.
Worth keeping in mind that UAT still depends on three teams outside our control synchronising
(Goonj's Salesforce team, Sanjha, MMT) — if that coordination doesn't go smoothly, UAT is the line
most likely to need more room, not the build lines.

Development itself depends on when Salesforce's endpoint becomes available, and when the form and
other details are settled enough to actually start building.

---

## Implementation walkthrough (file by file)

Pseudo-code showing **where** each change goes and **what** it does, in the order a Demand flows
through the system. § numbers in this part refer to its own sections below.

Labels: **[EXISTS]** unchanged, shown for orientation · **[CHANGE]** edit to an existing file ·
**[NEW]** new file or row · **TBD-n** = depends on an open question, listed at the end.

Names like `AvniDemand` are proposals, not decided.

---

### 0. Background: how the existing push entities identify records

Activity, Distribution and Dispatch Receipt already push Avni → Salesforce. In all three:

- The "source ID" is **not a separate field** — it is simply the Avni record's own UUID, which every
  Avni record has from the moment it is saved. The converter copies it into the payload:
  `distributionDTO.setSource_id(subject.getUuid())`, `activityDTO.setSourceId(subject.getUuid())`,
  `drsDTO.setSourceId(encounter.getUuid())`.
- Salesforce's endpoints are already upserts keyed on it (`DistributionService/upsertDistribution`,
  `ActivityService/upsertActivity`, …).
- **Nothing ever comes back.** No code writes to those Avni records afterwards, they never get an
  External ID, and they are only ever created in Avni.

Demand is the **first entity that goes both ways** — created in Avni *or* SF, pushed up, and then
updated by the pull. That is why three problems appear here that never existed for the others:

| Problem | Why Distribution never had it |
|---|---|
| Pull must find the Avni-created record (by UUID, not External ID) | Nothing is ever pulled back |
| Push and pull keep re-triggering each other (echo) | Nothing is ever pulled back |
| The push watcher also sees SF-originated Demands | All Distributions originate in Avni |

---

### 1. Database config — the on/off switches

#### 1a. `integration_system_config` [EXISTS, edited at go-live]

```sql
-- main.scheduled.job.cron : how often the main job runs (already set)
-- int_tasks               : which workers run. Add AvniDemand ONLY on go-live day.
UPDATE integration_system_config
SET    value = value || ',AvniDemand'
WHERE  key = 'int_tasks'
  AND  integration_system_id = (SELECT id FROM integration_system WHERE name = 'Goonj');
-- then RESTART the service — config is read once at startup
```

#### 1b. New Flyway migration `V2_4_xx__GoonjAvniDemandPush.sql` [NEW]

```sql
-- The push gets its OWN progress marker, separate from the pull's existing 'Demand' row
INSERT INTO integrating_entity_status (entity_type, read_upto_date_time, integration_system_id, uuid)
VALUES ('Avni Demand', now(),                       -- start from go-live, not from 1900
        (SELECT id FROM integration_system WHERE name = 'Goonj'), uuid_generate_v4());

-- Error type for push failures — must NOT be Terminal ('1'), or failures are never retried
INSERT INTO error_type (name, integration_system_id, follow_up_step, ...)
VALUES ('AvniDemandAttributesMismatch',
        (SELECT id FROM integration_system WHERE name = 'Goonj'), '2' /* Internal */, ...);
```

---

### 2. Registering the new worker

#### 2a. `goonj/.../GoonjEntityType.java` [CHANGE]

```java
public enum GoonjEntityType {
    Demand("Demand"),            // existing — the PULL (SF → Avni)
    AvniDemand("Avni Demand"),   // NEW — the PUSH (Avni → SF); matches the row in 1b
    ...
}
```

Separate value because both the watermark row **and** error-record routing are keyed on this name.
Reusing `Demand` would share the pull's watermark, and failed pushes would be retried by the pull's
`DemandEventWorker`, which would ask SF for a Demand using an Avni UUID.

#### 2b. `goonj/.../job/IntegrationTask.java` [CHANGE]

```java
None, AvniDispatchReceipt, AvniActivity, AvniDistribution,
AvniDemand,                     // NEW — the name used in int_tasks
...
isAvniSourceTask: Arrays.asList(AvniDispatchReceipt, AvniActivity, AvniDistribution, AvniDemand)
```

#### 2c. `goonj/.../job/AvniGoonjMainJob.java` [CHANGE]

```java
@Autowired private AvniDemandWorker avniDemandWorker;          // NEW

public void execute(GoonjConfig goonjConfig) {
    processDemandAndDispatch(tasks);   // PULL — brings down codes + assigned status
    processAvniDemand(tasks);          // NEW PUSH — order relative to the pull: see §3c / TBD-11
    processActivity(tasks);
    ...
}

private void processAvniDemand(List<IntegrationTask> tasks) {  // NEW, same shape as the others
    try {
        if (hasTask(tasks, IntegrationTask.AvniDemand)) avniDemandWorker.performAllProcesses();
    } catch (Throwable e) { logger.error("Failed processAvniDemand", e); bugsnag.notify(e); }
}
```

---

### 3. The watcher

#### 3a. How "has U1 changed?" is answered — [EXISTS] in `SubjectWorker.processSubjects()`

There is no change-detection logic of our own. Avni answers it:

```
watermark = integrating_entity_status['Avni Demand'].read_upto_date_time   e.g. 10:00:00

GET /api/subjects?subjectType=Demand&lastModifiedDateTime=10:00:00&size=10
    → Avni returns ONLY Demands whose last-modified time is after 10:00:00
      (any save in the webapp, or any write by the pull, bumps that time)

for each subject returned:
    filter / push / record error
    watermark = subject.lastModifiedDateTime        ← saved after every record
```

So "U1 changed" simply means "U1 came back in this response". Each subject in the response carries
its observations and an `audit` block, which is all the gate in 3b needs:

```json
{
  "ID": "U1",
  "External ID": null,
  "Registration date": "2026-11-02",
  "observations": { "Demand Status": null, "Type of Initiative": ["CFW"], "...": "..." },
  "audit": { "Created by": "Priya (Data POC)", "Last modified by": "Priya (Data POC)",
             "Last modified at": "2026-11-02T10:04:11Z" }
}
```

#### 3b. How "not locked / should this be pushed?" is answered — `worker/avni/AvniDemandWorker.java` [NEW]

```java
@Component
public class AvniDemandWorker extends SubjectWorker {

    AvniDemandWorker(...) {
        super(..., GoonjErrorType.AvniDemandAttributesMismatch,
              GoonjEntityType.AvniDemand,   // watermark + error key "Avni Demand"
              "Demand",                      // Avni subject type to poll   (needs 3d)
              ...);
    }

    @Override
    protected boolean shouldSkip(Subject s) {
        // 1. Only Demands that STARTED in Avni. SF-originated Demands also live in Avni (the pull
        //    created them), so the watcher sees them whenever the pull updates them.
        //    They were created by the integration (API) user; Avni-originated ones by a real
        //    Data POC user — the two are always different users, so "Created by" tells them apart.
        if (isIntegrationUser(s.getCreatedBy())) return true;

        // 2. LOCK LAYER 2 — never push once assigned. "Demand Status" is written by the pull.
        String status = (String) s.getObservation("Demand Status");
        if (LOCKED_STATUSES.contains(status)) return true;                // TBD-6 (exact strings)

        // 3. ECHO GUARD — the pull just wrote this record; don't bounce it back.   (see 3c)
        if (isIntegrationUser(s.getLastModifiedBy())) return true;        // TBD-11
        return false;
    }

    @Override
    protected void createSubject(Subject s) {
        syncSubjectToGoonj(s, demandRepository, "DemandId");   // EXISTS helper → createEvent()
    }
}
```

The existing filter still runs first: `!subject.isCompleted()` (no registration date) or voided →
skip.

Caveat on `isIntegrationUser`: the audit block holds the user's **display name**, not the
username in `GoonjConfig.getAvniImplUser()`, so the comparison value must be configured or looked up.

#### 3c. Known weakness of the echo guard in 3b — needs a decision (TBD-11)

"Last modified by" only shows the **most recent** writer. If a Data POC edits U1 and the pull then
also writes U1 before the push has run, the record shows the integration user, the push skips, and
**the Data POC's edit never reaches SF** (until they edit again).

| Option | How it works | Trade-off |
|---|---|---|
| A. Run push **before** pull in each cycle | Data POC edits get pushed before the pull can overwrite "last modified by" | Shrinks the race to seconds but doesn't remove it; push may not yet see a fresh "assigned" status — SF's rejection (layer 3) covers that |
| B. No echo guard; SF treats a no-change upsert as a no-op and **doesn't bump LastModifiedDate** | Loop ends after one harmless bounce | Depends on SF; one extra call per pull update |
| C. Store a hash of the last-pushed payload per Demand in our DB; push only if it differs | Exact — pushes real changes only, regardless of who touched the record last | New table + a little code (~0.5 day) |

Recommendation: **C**, or **B** if SF confirms that behaviour.

#### 3d. `worker/avni/SubjectWorker.java` [CHANGE — small, shared by all push workers]

```java
// TODAY: subjectType = entityType.getDbName() — used for BOTH the Avni fetch and the watermark.
// CHANGE: overloaded constructor taking the Avni subject type separately.
this.watermarkKey    = entityType.getDbName();   // "Avni Demand"
this.avniSubjectType = avniSubjectType;          // "Demand"
// old constructor unchanged: avniSubjectType = entityType.getDbName()

private boolean shouldFilterSubject(Subject s) {
    return !s.isCompleted() || s.getVoided() || shouldSkip(s);   // NEW hook
}
protected boolean shouldSkip(Subject s) { return false; }         // NEW, default no-op
```

---

### 4. Converting and calling Salesforce

#### 4a. `domain/DemandConstants.java` [NEW]

```java
String RESOURCE_UPSERT_DEMAND = "DemandService/upsertDemand";   // TBD-1
String ACCOUNT_NAME           = "Account name";   // Distribution uses "Account  name" (2 spaces) — check
String TYPE_OF_INITIATIVE     = "Type of Initiative";
String DISPATCH_ADDRESS       = "Dispatch Address";   // subject question → holds a subject UUID
String LINE_ITEMS             = "Demand Line Items";  // repeatable question group
String DEMAND_STATUS          = "Demand Status";
...                                                    // concept names from the shared form info
```

#### 4b. `dto/DemandRequestDTO.java`, `DemandDTO.java`, `DemandLineDTO.java` [NEW]

```java
// {"Demands": [ {...} ]} — wrapper shape copied from DistributionRequestDTO; real shape TBD-2
class DemandDTO {
    String  source_id;            // Avni UUID — the upsert key SF stores
    String  nameOfAccount;
    String  typeOfInitiative;     // multi-select in the sheet; SF needs ONE code segment — TBD-13
    String  typeOfMaterial, otherMaterial;
    String  dateOfEngagement, tillWhenRequired;     // IST yyyy-MM-dd via DateTimeUtil
    String  isUrgent, isLocalDemand, disasterType, targetCommunity, remarks, pocName;
    Integer numberOfPeople;
    String  dispatchAddressId;    // SF ID of the Dispatch Address, not its Avni UUID
    List<DemandLineDTO> demandLines;                // TBD-4
}
class DemandLineDTO {
    String  sourceId;             // stable per-line key — see "Line items on edit" below
    String  recordType, kitType, kitSubType, nonKitMaterial;
    Integer quantity;
}
```

**Line items on edit — follows the existing convention.** Every push sends the Demand's *full*
current list of lines, and every line carries its own stable `sourceId` so SF can upsert line by
line. This is exactly how the existing push entities already do it:

| Entity | Line `sourceId` today |
|---|---|
| Distribution | `subject UUID + connector + inventory External ID` (`DistributionRepository.getSourceId`) |
| Dispatch Receipt | the SF Dispatch Status Line Item ID the line came from |
| **Demand (proposed)** | `Demand UUID + connector + kit type + kit sub-type` (non-kit lines: `+ record type + material`) |

```java
String lineSourceId(Subject demand, Map<String, Object> line) {
    return demand.getUuid() + LINE_CONNECTOR + line.get(KIT_TYPE) + LINE_CONNECTOR + line.get(KIT_SUB_TYPE);
}
```

For that key to be stable, the same kit type + sub-type must not appear twice in one Demand — enforce
it with a form validation ("add to the quantity of the existing line instead"). Quantity changes then
update the same SF line; changing a line's kit type turns it into a new line.

Only one thing isn't covered by the existing convention: what SF does with a line that was in the
previous push but is **missing** from this one (the Data POC deleted it). See TBD-4.

#### 4c. `repository/DemandRepository.java` → `createEvent(Subject)` [CHANGE]

```java
@Override
public HashMap<String, Object>[] createEvent(Subject subject) {
    // TODAY: throw new UnsupportedOperationException();
    return super.createSingleEntity(RESOURCE_UPSERT_DEMAND,          // EXISTS: POST + error wrapping
                                    new HttpEntity<>(toRequest(subject)));
}

private DemandDTO toDemandDTO(Subject s) {
    d.setSource_id(s.getUuid());
    ...
    // Dispatch Address observation = Avni UUID of a Dispatch Address subject.
    // Send that subject's External ID (= SF Dispatch Address ID) instead.
    Subject addr = avniSubjectRepository.getSubject((String) s.getObservation(DISPATCH_ADDRESS));
    if (addr == null || addr.getExternalId() == null)
        throw new RuntimeException("Dispatch Address not linked to Salesforce");
    d.setDispatchAddressId(addr.getExternalId());
    d.setDemandLines(toLines(s.getObservation(LINE_ITEMS)));
    // unmapped picklist value → throw a clear "no mapping found"
}
```

When this throws or SF errors, `SubjectWorker.handleError()` [EXISTS] writes an `error_record`
against `AvniDemand`; the watermark still moves on, so recovery relies on the error job.

#### 4d. `worker/AvniGoonjErrorRecordsWorker.getErrorRecordWorker()` [CHANGE]

```java
if (type.equals(GoonjEntityType.AvniDemand.name())) return avniDemandWorker;   // NEW
if (type.equals(GoonjEntityType.Demand.name()))     return demandEventWorker;  // EXISTS (pull)
```

Also confirm how the error job picks up Avni→SF retries (`AvniGoonjFullErrorJob` shows
`SyncDirection.GoonjToAvni`) — check how Distribution retries run today and follow the same path.

---

### 5. The pull side — linking the code back without a duplicate

#### 5a. `worker/goonj/DemandEventWorker.processDemand()` [CHANGE]

```java
Subject subject = demand.subjectWithoutObservations();   // External ID = SF DemandId (EXISTS)
demandService.populateObservations(subject, demand);     // EXISTS

String avniSourceId = (String) sfDemand.get("AvniSourceId");   // field name TBD-3

if (avniSourceId == null) {
    avniSubjectRepository.create(subject);    // EXISTS — SF-originated, unchanged
    return;
}
// Avni-originated. POST /api/subject looks up by External ID only → would miss → DUPLICATE.
// PATCH by UUID, sending only the fields the pull owns, so line items etc. aren't wiped.
avniSubjectRepository.patch(avniSourceId, onlyPullOwnedFields(subject));
//   External ID (= SF DemandId), Demand Code, Demand Status,
//   Demand Name (free text in the form; SF's value overrides it)            — final list TBD-15
```

#### 5b. `avni/.../AvniHttpClient.java` + `AvniSubjectRepository.java` [CHANGE]

```java
// AvniHttpClient — next to put()
public <T, U> ResponseEntity<U> patch(String url, T body, Class<U> type) { ... HttpMethod.PATCH ... }
// check the RestTemplate request factory supports PATCH (the default JDK one does not)

// AvniSubjectRepository
public Subject patch(String uuid, Map<String, Object> fields) {
    return avniHttpClient.patch("/api/subject/" + uuid, fields, Subject.class).getBody();
}
```

Confirm production avni-server has `PATCH /api/subject/{id}` and that POST still matches by External
ID only (verified on a local checkout dated Apr 2026) — TBD-16.

---

### 6. Avni app configuration (Avni admin UI / bundle, not this repo)

```
Subject type "Dispatch Address"  [NEW]    location = District; External ID = SF Dispatch Address ID
Subject type "Demand"            [EXISTS] reused — the pull already writes into it; location = District
Demand registration form         [NEW/CHANGE]
  ├─ header fields (Initiative, Material, dates, ...)                    picklists from the shared form info
  ├─ Dispatch Address → Subject question, filtered by the State of the Demand's location   TBD-19
  ├─ "Account  name" → read-only, auto-filled from the chosen Dispatch Address
  ├─ Demand Line Items → repeatable group, qty > 0, sub-type mandatory if the kit has one
  └─ Demand Code, Demand Status → read-only, filled only by the pull

Edit form rule (lock layer 1)                                               TBD-18
  ({params}) => {
      const status = params.entity.getObservationReadableValue('Demand Status');
      return { editable: { value: !LOCKED_STATUSES.includes(status) } };
  }

Data POC user group → Register/Edit on Demand; others view-only. Starts OFF.   TBD-8
```

#### 6a. UAT bundle review (24 Nov 2026)

Goonj's team built both forms on the "Goonj Revamp UAT" org. What we found is in the
**Suggested Changes** tab of the Demand plan sheet, written for Goonj. In short:

| Area | Found | Asked for |
|---|---|---|
| Dispatch Address Registration form | Empty — no pages, no fields | Reuse "Account  name" and Tola / Mohalla; add separate text fields Block, Village, City, Street, Postal Code (separate, not one "Full address" field — confirmed with Himesh, 24 Nov) |
| Dispatch Address registration location | Not set (falls back to the lowest level) | District — same as Demand, Dispatch and Inventory, the other SF-pulled subjects |
| Demand registration location | District | No change |
| Demand "Dispatch Address" field | Subject question → Dispatch Address subject type ✓; not mandatory; no filter | Mandatory; filter by the State of the Demand's location |
| Demand "Name of Account" | Free text, mandatory, on page 1 | Replace with the existing "Account  name" concept, place after Dispatch Address, auto-fill + read-only. **No Account ID anywhere** — every existing Goonj form stores the account name only, and the push sends the name |
| "Type of material needed" | `Kit`, `Goonj Product (like Sujini)` | `Kits`, `Goonj Product (like sujni)` to match SF |
| Demand form mapping | `enableApproval = true` | Off — no approval step in the agreed design |
| Demand privileges | Register only for System users / Goonj Administrators | Register/Edit/View for the Data POC group |
| Edit form rule (lock layer 1) | Not present | Ours to add (TBD-18) |

Why District for both (and not Village / State) is explained under
[What actually needs to be built](#what-actually-needs-to-be-built). The Dispatch Address picker
filters by **State**, not District, because an address can sit in a different district from the Demand.

---

### 7. One Demand, cycle by cycle

```
T0  Data POC saves      Avni: Demand U1 (External ID null, Status null, created by Data POC)
T1  cron → MainJob
      pull: nothing from SF
      push: U1 returned by GET /api/subjects (modified after watermark)
            created by Data POC ✓, status not locked ✓, last modified by Data POC ✓
            → POST DemandService/upsertDemand {source_id: U1, ...}
            SF creates D-99 with code 2026/ACC-…/383, stores source_id U1
T2  cron
      pull: D-99 arrives with AvniSourceId=U1 → PATCH /api/subject/U1 {External ID: D-99, Code, Status}
      push: U1 returned again (the PATCH bumped it) → echo guard skips it (see 3c)
T3  Data POC edits quantity
T4  push: U1 returned, last modified by Data POC → upsert again → SF updates D-99 (no duplicate)
T5  MMT assigns in SF → pull PATCHes Status = DA → form locked (layer 1), push skips (layer 2),
    SF rejects any late upsert (layer 3)
```

---

### 8. Open items

#### Resolved

| # | Was | Resolution |
|---|---|---|
| TBD-12 | How to tell Avni-originated from SF-originated Demands | "Created by": the integration (API) user and real Data POC users are always different users |
| TBD-1, TBD-2 | Endpoint path, auth, payload format | Salesforce will provide these as their endpoint spec — no question to ask, just wait for the spec and check it against the list below |
| TBD-5, 14, 17, 20 | Picklists, line items vs material type, concept names, Demand location | Covered by the form information Goonj has shared |
| TBD-21 | Demand Name at save time | Free text on the form; SF's value overrides it on the pull |

#### Check that Salesforce's endpoint spec covers these

Not open questions — items to tick off when the spec arrives, and to ask about only if missing.

| # | Item | Why we need it |
|---|---|---|
| TBD-3 | `getDemands` returns the stored Avni source ID, and under what field name | Pull linking (5a) — without it, duplicates |
| TBD-4 | A line present in the previous push but **missing** from this one (Data POC deleted it) — does SF delete it? Line-by-line upsert by `sourceId` already follows the Distribution convention | Deleted lines lingering in SF |
| TBD-6 | Live data shows `DemandStatus` = `Approved` / `Closed` only (§10 F6). How does **assignment** appear: a new `DemandStatus` value (exact string?) or a separate field? | Lock layers 1 and 2 |
| TBD-7 | A distinct response for "rejected — already assigned" | Classify as stop, not retry |
| TBD-9 | Does a no-change upsert leave LastModifiedDate untouched? | Only if echo option B is chosen |
| TBD-13 | ~~Initiative segment of the Demand Code~~ **Resolved from live data (§10 F2/F3):** the segment is the Demand's **State** code, and the running number is per state | — |

#### Goonj programme team

| # | Question | Blocks |
|---|---|---|
| TBD-8 | Where the Account and "Reference of Team (Synced POC)" lists come from in Avni, and how a user is tied to their account | "Create only for own account" |
| TBD-10 | ~~Dispatch Address: SF API or bulk upload?~~ **Decided: SF API pull (option 1)** — see §9 for the endpoint checklist (E1–E9) | — |
| TBD-22 | Duplicate **warning before submission** is in the sheet; with the check moved to SF the Data POC never sees it — accepted? | Scope sign-off |
| TBD-23 | Written sign-off on dropping "Verified by Data POC" (the sheet says sync happens after verification) | Scope sign-off |
| TBD-24 | Who can void a Demand, and when? What happens if SF deletes an Avni-created Demand before its code syncs back? | Void/delete handling |
| TBD-25 | Can SF-originated Demands be edited in Avni? If yes, those edits are never pushed (the watcher skips them) | Form edit rule scope |

#### Avni product team

| # | Question | Blocks |
|---|---|---|
| TBD-16 | In production avni-server: does `POST /api/subject` still match only by External ID, does POST/PUT still replace all observations, and is `PATCH /api/subject/{id}` available? | Pull design (5a/5b) |
| TBD-18 | Does webapp **data entry** run the edit form rule? (The local Apr 2026 checkout only shows it in the form designer.) | Lock layer 1 on webapp |
| TBD-19 | Can a Subject-type question be filtered by the **State** of the Demand's location in the webapp? (Filter decided 24 Nov: by State; Account auto-fills from the address) | Dispatch Address field |

#### Internal (our decisions)

| # | Question | Blocks |
|---|---|---|
| TBD-11 | Echo guard approach — A, B or C in §3c (recommend C) | Push gate; may add ~0.5 day |
| TBD-15 | Exact list of fields the pull owns and PATCHes (Code, Status, Name, External ID, anything else?) | Pull (5a) |
| TBD-26 | Line `sourceId` composition for Demand lines, and the form rule preventing the same kit type + sub-type twice | Line-item upsert (4b) |

---


### 9. Dispatch Address — option 1 (SF → Avni sync), decided

#### 9.1 What it is, and why it comes first

Each Goonj Account (office) has addresses that material is dispatched to. They are mastered in
Salesforce. A Demand created in Avni must name one, and the Demand push must send **Salesforce's ID**
for it — so every Dispatch Address must already be in Avni, carrying its SF ID as External ID,
before a Data POC can create a Demand against it.

**Decision:** Dispatch Addresses are pulled from Salesforce by this service on the normal cron, the
same way Inventory items are pulled today. Avni holds a read-only copy; nobody creates or edits a
Dispatch Address in Avni.

#### 9.2 Who owns what

| Piece | Owner |
|---|---|
| Address data — create, edit, retire | Goonj, in Salesforce |
| New read endpoint `getDispatchAddresses` | Goonj's SF team (spec comes from them; our needs are in 9.4) |
| `Dispatch Address` subject type, State filter on the Demand form | Us — Avni config (forms being built by Goonj's team on UAT, §6a) |
| Pull worker, mappings, migration, error handling | Us — this service |
| Sending the chosen address's SF ID in the Demand push | Us — §4c |

#### 9.3 The template: the existing Inventory pull

Option 1 is a near-copy of a pull that already runs in production. Verified behaviour:

```
AvniGoonjMainJob.execute()
  └─ if int_tasks has GoonjInventory → inventoryWorker.performAllProcesses()     [BaseGoonjWorker]
       1. processDeletions()  → one SF call → "deletedImplementationInventory": [ids]
                               → DELETE /api/subject/{SF id}  (Avni voids it; 404 ignored, other errors abort)
       2. process()           → ONE SF call per cycle (no paging loop — SF decides the batch size)
            GET ImplementationInventoryService/getImplementationInventories?dateTimestamp=<watermark>
            for each record:
              Inventory.subjectWithoutObservations()   ← External ID, name, State+District, voided
              populateObservations(mapping group "Inventory Item")
                 · SF field with no mapping_metadata row → logged and SKIPPED (silently missing in Avni)
                 · coded value with no answer mapping    → MappingException → error record
              POST /api/subject   ← upsert by External ID (correct here: always SF-originated)
              success → clear error record;  failure → error record
              either way → watermark = record's "LastModifiedDate"
```

Key mechanics we inherit:

| Mechanic | Behaviour | Consequence for Dispatch Address |
|---|---|---|
| Watermark key | `entityType.name()` — the **enum name** (Inventory → row `Inventory`, not "Inventory Item") | New row must be named exactly `DispatchAddress` |
| Watermark value | Taken from each record's timestamp field | SF must return a last-modified timestamp and sort ascending by it |
| One call per cycle | Batch size is whatever SF returns | Initial load of N addresses takes N ÷ batch cycles — fine, but know the number |
| Error retry | Error job calls `processError(id)` → SF **single-record lookup** by ID | SF endpoint must support `?dispatchAddressId=X` |
| Address | `getAddressMap()` throws if State or District blank; Avni rejects names not in its hierarchy | See risk R1 |
| Adhoc re-sync | `AvniGoonjAdhocJob` can re-run a pull with state/account/date filters | Add a `GoonjDispatchAddress` case — our tool for re-syncs and the initial load |

#### 9.4 What we need in Salesforce's endpoint spec

SF provides the spec; this is the checklist to hold it against. Everything here exists because the
inherited mechanics above depend on it.

| # | Need | Why |
|---|---|---|
| E1 | `GET DispatchAddressService/getDispatchAddresses?dateTimestamp=…` — same auth and date format as the other Goonj endpoints | Reuses `getAPIFilters()` unchanged |
| E2 | Optional `state` and `account` filters, as the other endpoints accept | Adhoc re-syncs |
| E3 | Single-record lookup, e.g. `?dispatchAddressId=X` | Error retry (`processError`) |
| E4 | Per record: `DispatchAddressId`, display name, **Account name**, **State**, **District**, Block, Village, Tola/Mohalla, City, Street, Postal Code, active/voided flag, `LastModifiedDate` | Subject fields + mapping |
| E5 | State and District values from the **same picklist** SF already uses for Demand/Dispatch | Avoids `AddressNotFoundError` (R1) |
| E6 | Records sorted by `LastModifiedDate` ascending; the batch size stated | Watermark correctness; load planning |
| E7 | A deleted/retired list (`deletedDispatchAddresses: [ids]`) and/or an `IsVoided` flag | Retire addresses in Avni |
| E8 | One address → one Account, or shared across Accounts? | Shapes the Account field and the Demand form filter |
| E9 | Approximate total count today, and how often they change | Initial-load planning; confirms polling frequency is fine |

#### 9.5 What we build (pseudo-code, by file)

```sql
-- Migration V2_4_xx__GoonjDispatchAddress.sql [NEW]
INSERT INTO integrating_entity_status (entity_type, read_upto_date_time, integration_system_id, uuid)
VALUES ('DispatchAddress',                     -- = enum NAME (see 9.3)
        '1900-01-01',                          -- from the beginning: initial load pulls everything
        (SELECT id FROM integration_system WHERE name = 'Goonj'), uuid_generate_v4());

-- No error_type row: GoonjEventWorker.handleError lets ErrorClassifier pick the type from the
-- error message, so the GoonjErrorType value passed in is never stored (built: V2_4_11__GoonjDispatchAddressPull.sql)

-- mapping_metadata, mapping group 'Dispatch Address', one row per SF field that becomes an
-- observation (Account, address line, pincode, ...). Missing rows = silently dropped fields.
```

```java
// GoonjEntityType  [CHANGE]  DispatchAddress("Dispatch Address")
// IntegrationTask  [CHANGE]  GoonjDispatchAddress; add to isSalesforceSourceTask
// GoonjMappingDbConstants [CHANGE]  MappingGroup_DispatchAddress = "Dispatch Address"
// GoonjErrorType   [CHANGE]  DispatchAddressAttributesMismatch

// domain/DispatchAddress.java  [NEW] — copy of Inventory.java
Subject subjectWithoutObservations() {
    subject.setSubjectType("Dispatch Address");
    subject.setExternalId(get("DispatchAddressId"));     // the link the Demand push sends
    subject.setFirstName(get("Name"));
    subject.setRegistrationDate(get("CreatedDate"));
    subject.setAddressMap(getAddressMap("State", "District", response));
    subject.setVoided(get("IsVoided"));
}
// Core_Fields = id, name, State, District, IsVoided, dates → everything else goes through mapping

// dto/DispatchAddressResponseDTO.java   [NEW] — copy of InventoryResponseDTO (two lists)
// repository/DispatchAddressRepository  [NEW] — copy of InventoryRepository (fetchEvents,
//                                                fetchDeletionEvents, getDispatchAddress(id))
// service/DispatchAddressService        [NEW] — populateObservations(..., MappingGroup_DispatchAddress)
// worker/goonj/DispatchAddressWorker      [NEW] — copy of InventoryWorker
// worker/goonj/DispatchAddressEventWorker [NEW] — copy of InventoryEventWorker
//     (minus the "quantity 0 → void" rule; override updateReadUptoDateTime to SF's timestamp field)

// AvniGoonjMainJob [CHANGE] — order matters:
processDispatchAddress(tasks);   // 1. addresses first
processDemandAndDispatch(tasks); // 2. Demand pull
processAvniDemand(tasks);        // 3. Demand push — can rely on addresses being current
...
// AvniGoonjErrorRecordsWorker [CHANGE]  DispatchAddress → dispatchAddressEventWorker
// AvniGoonjAdhocJob           [CHANGE]  case GoonjDispatchAddress -> ...
```

```
Avni config [NEW]
  Subject type "Dispatch Address"   registrable at District level
  Its registration form             "Account  name", Tola / Mohalla, Block, Village, City, Street,
                                    Postal Code (concepts = mapping targets)
  Privileges                        View only for everyone (incl. Data POCs); only the API user writes
  Demand form "Dispatch Address"    Subject-type question → Dispatch Address,
                                    filtered by the State of the Demand's location (TBD-19)
```

#### 9.6 Risks under option 1

| # | Risk | What happens | Mitigation |
|---|---|---|---|
| R1 | SF's State/District text doesn't match Avni's location hierarchy | Avni rejects the subject (`AddressNotFoundError`, Terminal in prod); that address never appears in Avni, so no Demand can be raised against it | **Accepted known limitation** — same issue already exists for Demand/Dispatch/Inventory and can't be fixed from our side. Make it visible: list `DispatchAddress` errors after the initial load and share with Goonj. |
| R2 | A field in SF's response has no `mapping_metadata` row | It is silently dropped — no error | Mapping rows reviewed against the final spec; a test that asserts every expected concept is populated |
| R3 | An address is retired in SF while a Demand that uses it is still being edited | Avni voids the address; the Demand still holds its UUID; the next push sends a retired SF ID | Ask SF how the Demand upsert treats a retired address (reject → error record vs. accept). Our converter can't see voided subjects via the normal lookup, so decide whether to fail clearly |
| R4 | Initial load is large and SF's batch is small | Takes many cycles; Demand registration can't open until it completes | Get the count (E9); run the initial load with an adhoc task well before opening registration; verify count in Avni = count in SF |
| R5 | Deletion call fails with a non-404 error | Inventory's pattern rethrows → the whole Dispatch Address section is skipped that cycle (retried next cycle) | Acceptable; it self-heals |
| R6 | Account name on the address is wrong or misspelt in SF | The Demand inherits it (auto-filled from the address) and pushes it | Account is never typed on the Demand — it always comes from the chosen address, so it can only be as wrong as SF's own data |
| R7 | Later, field teams use the mobile app | Dispatch Address subjects must be in their catchment to sync to devices | Out of scope now (webapp-only); note for the field-team pilot |

#### 9.7 Rollout order (Dispatch Address is step one)

1. SF deploys `getDispatchAddresses` to staging, then production.
2. We deploy the subject type, form, mappings and the pull with `GoonjDispatchAddress` added to `int_tasks`.
3. Initial load runs (cron or adhoc). Reconcile: count in Avni = count in SF; error list for
   `DispatchAddress` is empty (fix every R1 mismatch).
4. Only then is the Demand form published and the Demand push switched on (§1a).

#### 9.8 Testing

| # | Scenario | Expected |
|---|---|---|
| D1 | New address created in SF | Appears in Avni next cycle, External ID = SF ID, correct District and Account |
| D2 | Address edited in SF | Same Avni subject updated — no duplicate |
| D3 | Address retired/deleted in SF | Avni subject voided; no longer offered on the Demand form |
| D4 | State/District not in Avni's hierarchy | Error record created; visible in the error list; fixed + re-saved in SF → syncs |
| D5 | Initial load | Avni count = SF count; no errors outstanding |
| D6 | Demand form, location in State A picked on the first screen | Only State A's addresses offered; Account auto-fills from the chosen address |
| D7 | Demand pushed | Payload carries the chosen address's SF ID, not its Avni UUID |
| D8 | SF returns an error/timeout for the address pull | Section skipped, watermark not advanced, next cycle catches up |
| D9 | Error retry | Error job re-fetches the single address by ID and syncs it |

#### 9.9 Effort (already in the ~10-day estimate)

| Work | Days |
|---|---|
| Avni config — subject type, form, privileges, Demand-form filter | ~1 |
| Integration — domain, DTO, repository, service, two workers, migration + mappings, main/error/adhoc job wiring, tests | ~2 |
| Initial load + reconciliation on staging | inside UAT |

Holds if E1–E9 come back straightforward and R1 mismatches are few. A large number of location
mismatches is the one thing that would push it.

#### 9.10 Minimum fields — what we actually need

The core of a Dispatch Address in Avni is small:

| Field | Needed for | Required? |
|---|---|---|
| SF Dispatch Address ID → External ID | Sent in the Demand push; links updates/deletions | Yes |
| Name | What the Data POC picks from | Yes |
| Account name | Auto-filled onto the Demand and sent in the push (name only — no Account ID in Avni) | Yes |
| Active / voided flag | Hiding retired addresses | Yes |
| A readable address (Block, Village, Tola / Mohalla, City, Street, Postal Code — text fields) | Telling apart two addresses with similar names | Recommended |
| State + District | Avni subject location; the State **filters the picker** | Yes |

**Decided:** Dispatch Address subjects keep a District (no "allow empty location"). Reading of the
requirement sheet row *"Dispatch Address — Searchable Lookup or Location Concept — Synced address
master / AVNI Location hierarchy"*: the Demand's selected location drives which Dispatch Addresses
are offered. The location mismatch (R1) is therefore accepted as-is.

**Decided (24 Nov 2026):** the Demand stays at District. The picker filters by the **State** of the
Demand's location, and Account is not a filter — it auto-fills from the chosen address. Demand State
comes from the location picked on the first screen. Village level for Dispatch Address and State
level for Demand were considered and dropped — see §6a.

Still to confirm: whether the webapp can filter a Subject-type question by the State of the
Demand's location (TBD-19, Avni product team).

---

### 10. What the live `getDemands` response tells us (sample fetched 2026-10-16)

Each Demand comes back with exactly 12 fields:

```json
{ "DemandId": "a1CS30000054gKLMAY", "DemandName": "2025/ACC-30792/APD/249",
  "AccountId": "0012w00000d57nUAAQ", "AccountName": "Vyavsayaka & Sanghika Abhivruddhi Sanstha (ASDS)",
  "State": "Andhra Pradesh", "District": "Alluri Sitharama Raju",
  "DemandStatus": "Approved", "DispatchStatus": "Dispatched",
  "TypeOfDisaster": "Floods", "TargetCommunity": "Agricultural Related",
  "NumberOfPeople": 500.00, "LastUpdatedDateTime": "2025-07-21T10:02:07.000Z" }
```

#### Findings

| # | Observation | What it means for us |
|---|---|---|
| F1 | **`DemandName` is the Demand Code.** There is no separate code field | The Data POC's free-text name gets replaced by the code on the first pull, which is expected. If Goonj wants the original free text kept, SF has to store it in another field |
| F2 | **The third segment is a state code, not an initiative.** `BHR`, `ASM`, `WEB`, `KER`… match `State`. One account (`ACC-30792`) has `TLG/414` for Telangana and `APD/249` for Andhra Pradesh | **Resolves TBD-13.** The code is built from Account plus the **Demand's State**, so the push must send the correct State. This supports picking the location first on the form |
| F3 | **The running number is per state, not per account.** BHR 2025 runs 891, 892, 943, 948, 955, 958… across many different accounts | The requirement sheet's "account-wise sequence" is wrong. This is SF's logic, not ours, but correct it in the docs so nobody builds or tests against the wrong rule |
| F4 | **There's no Avni source ID field** | **Confirms TBD-3.** SF must add one (e.g. `AvniSourceId`) to `getDemands`, or Avni-created Demands will be duplicated |
| F5 | **Only 12 fields come back.** There are no line items, initiative, material type, dates, urgency, remarks or Dispatch Address | **Confirms gap B.** A full overwrite (POST/PUT) on the pull would erase almost everything the Data POC entered, so the pull **must PATCH** only the fields it owns (§5a) |
| F6 | **`DemandStatus` values seen: `Approved`, `Closed`.** No DA/DV/DPV values appear | **TBD-6 is now sharper.** Ask SF whether assignment shows up as a new `DemandStatus` value, or as a separate field or object. The lock depends on reading it from this response |
| F7 | **`AccountId` (the SF ID) is present** next to the name | Key the Account on its **ID**, not its name, on the Demand form, in the Dispatch Address filter and in the push (reduces R6). Check whether the current mapping already brings `AccountId` into Avni |
| F8 | Multi-selects are `;`-joined (`"Tribal Community;Daily Wagers;Children"`); `"None"` is used as a value | The push sends them back the same way, as Distribution already does |
| F9 | Data quality: `State: Uttarakhand` with `District: Adilabad` (Adilabad is in Telangana); a test account with `State: null` | Real examples of the existing location-mismatch errors. Expected and accepted |
| F10 | **`NumberOfPeople` comes back as a decimal** (`317.00`, and some `0.00`) | The form validation says "whole number", but SF has zeros. Agree with Goonj whether 0 is allowed |
| F11 | **Records are not ordered by `LastUpdatedDateTime`.** They look ordered by `DemandId`. The watermark is set from each record in turn | Harmless if SF returns *all* changes in one response. **If SF caps the batch size**, records modified earlier than the last one returned could be skipped. Worth confirming for the existing pull, and ask for proper ordering in the Dispatch Address endpoint (E6) |

#### Values seen (useful for picklist checks)

- `TargetCommunity`: Adolescents, Agricultural Related, Children, Daily Wagers, Devdasi community,
  Differently Abled, Leprosy affected, Mentally Challenged, Senior Citizens, Tribal Community,
  Unorganized sector, None
- `TypeOfDisaster`: Not Applicable, Floods
- `DispatchStatus`: Dispatched, Closed, null
