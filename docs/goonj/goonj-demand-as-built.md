# Demand registration from Avni: as built

What was actually built for Goonj-Data-Tech/work#47, how it differs from the plan in
[goonj-demand-avni-registration-tech.md](goonj-demand-avni-registration-tech.md), and every setup change it
needs outside the code. State as of 21 Dec 2026, code on avniproject/integration-service#142.

## Changes to the Goonj–Avni Integration Handbook

| Handbook section | Says today | Should say |
|---|---|---|
| Brief introduction to Goonj Entities → Demand | Sync direction: from Goonj Salesforce to Avni | Both ways. Demands raised in Salesforce come to Avni as before. Demands raised in Avni by Data POCs go to Salesforce, and their Salesforce code and statuses come back |
| Brief introduction to Goonj Entities → Demand | Is not modified on Avni | Demands raised in Avni can be edited in the web app while Demand Status is Pending. Demands raised in Salesforce are not edited in Avni |
| Considerations while creating / updating the Goonj Entities using DEA | Only Activity, Distribution and DispatchReceipt should be created or modified on Avni via the DataEntryApp | Add Demand: Data POCs (Field Supervisor group) register Demands in the DEA only. The mobile app stops them on the first form page |
| Entities synced between the 2 systems | Salesforce → Avni and Avni → Salesforce lists | Add Dispatch Address (Salesforce → Avni, subject) and Demand (Avni → Salesforce) |
| Brief introduction to Goonj Entities | – | New entry: Dispatch Address. Subject, pulled from Salesforce, located at State/District, named `State - District - Account - DA-nnnn`, chosen on the Demand form |

## Where the build differs from the plan

| Plan | Built | Why |
|---|---|---|
| Three-layer lock on assignment: form, service, Salesforce | Two layers: the form's Edit Form Rule (editable only while Demand Status is Pending) and Salesforce's refusal. The service does not check the status itself | Salesforce refuses every edit after assignment, and the refusal is recorded as a Terminal error. A service-side check would add a third list of status values to keep in step |
| TBD-25: can Salesforce-raised Demands be edited in Avni? | No. The Edit Form Rule blocks any Demand without a Dispatch Address: "This demand was raised in Salesforce. Please make changes in Salesforce" | The push never sends them, so an edit would be lost. Only Avni-raised Demands have a Dispatch Address; the web app does not give rules the subject's "created by" |
| Echo guard, TBD-11 option C (hash of the last payload) recommended | Skip when the integration user created the Demand, or made the last change and the Demand has no open send error | The main job runs the push before the Demand pull (option A), so a user's edit is normally sent before the write-back lands. The open-error check covers the case where it was not |
| Integration user recognised by display name | By username, read from Avni's `/me` | The audit block holds usernames |
| Pull writes the code back (TBD-15 fields open) | PATCHes External ID, name (Salesforce Demand code), DemandId, AccountId, Demand Status, Dispatch Status, only when a value differs | PATCH merges observations, so nothing the user entered is touched |
| Form rule stops the same kit type + sub type twice (TBD-26) | The integration rejects such a Demand with an error | Kept the form simple. Line SourceId is `uuid#kitType#subType` |
| Dispatch Address filtered by State in the picker (TBD-19) | A validation on the Dispatch Address question: "Choose a Dispatch Address in the same State as this Demand" | The web app picker can't filter a Subject question by location |
| Webapp only, by privileges | Same, plus a rule on the first form element that blocks the mobile app (`titleLineage` is present only in the web app). On a phone, a Demand opens for viewing; the Edit Form Rule still applies, and anything it allows stops at the mobile block (checked 22 Dec) | Field Supervisors use the mobile app for other work, so privileges alone can't keep Demands off it |
| "Reference of Team" field | Removed from the Avni form. "Reference Team-Others" (text) is the only reference field | In Salesforce it is a lookup to Goonj employee records, which Avni does not have |
| Setup by migration | Setup by integration bundle, bookmarks by hand at release | Goonj-only settings are not migrations (review on #142) |

## Setup outside the code

| Where | What | On staging | How it reaches production |
|---|---|---|---|
| Salesforce | `CreateDemandService` (upsert on SourceId = Avni UUID, deletes lines missing from the request) | patialv1 sandbox | Goonj deploys |
| Salesforce | `getDispatchAddresses` | patialv1 sandbox | Goonj deploys |
| Salesforce | `getDemands` returns `SourceId` and `IsCreatedFromAvni` | patialv1 sandbox | Goonj deploys |
| Salesforce | Refusal once a Processing Center is assigned, message: `Demand cannot be edited as its Demand Assignment already has a Processing Center assigned` | patialv1 sandbox | Goonj deploys |
| Salesforce | Pending: Kit Sub Type required only for kit types that have sub types (scenario 7, S2S) | Not done | Goonj |
| Salesforce | Pending: non-kit lines without Kit Sub Type and quantity (scenario 8) | Not done | Goonj |
| Salesforce | Pending: `getDemands` to include Internal demand = Yes (scenario 14) | Not done | Goonj |
| Salesforce | Pending: allow "Raw material" in Type of material needed for Demands. It is in the field's picklist but rejected ("bad value for restricted picklist field"), likely not enabled for the Demand record type. Also check "Product replenishment (like sujni)" and "Material replenishment" | Not done | Goonj |
| Salesforce | Delete test Demand `2026/ACC-270895/BHR/1499` | Not done | Goonj (staging only) |
| Avni org | Dispatch Address subject type, registration form, privileges | Goonj Revamp UAT | Avni org bundle |
| Avni org | Demand Registration form changes: Dispatch Address question with same-State and mobile checks, Account name auto-filled, picklists aligned with Salesforce, Edit Form Rule (Avni-raised and Pending only), approval off | Goonj Revamp UAT | Avni org bundle |
| Avni org | Field Supervisor (Data POC) privileges: register and edit Demand, view Dispatch Address | Goonj Revamp UAT | Avni org bundle |
| Avni org | State and District locations for every Dispatch Address | 12 addresses fail on UAT (`AddressNotFoundError`, Terminal) | Check on production before release |
| Integration | Mapping group "Dispatch Address" and its 10 field mappings | Done | Integration bundle |
| Integration | Error type `DemandAssignedInSalesforce`: CONTAINS the refusal message above, Terminal | Done | Integration bundle |
| Integration | Bookmark `DispatchAddress` from 2000-01-01, bookmark `Avni Demand` from release time | Done | SQL by hand at release (the bundle does not carry bookmarks) |
| Integration | Task list includes `AvniDemand` and `GoonjDispatchAddress` | Done | Set by hand on production, then restart |

Bookmark SQL for production:

```sql
INSERT INTO integrating_entity_status (entity_type, read_upto_date_time, integration_system_id, uuid)
VALUES ('DispatchAddress', '2000-01-01', (SELECT id FROM integration_system WHERE name = 'Goonj'), uuid_generate_v4()),
       ('Avni Demand',     now(),        (SELECT id FROM integration_system WHERE name = 'Goonj'), uuid_generate_v4());
```

Release order: Salesforce changes → Avni org bundle → code deploy → integration bundle import (then check the
non-secret settings it copied, such as the task list and environment name) → bookmark SQL → task list and restart.

## Still open

- Scenarios 7, 8 and 14, and the Raw material option, wait on the Salesforce changes above.
- TBD-24: an Avni-created Demand that Salesforce voids stays live in Avni.
- Production: count Demands created by anyone other than the current integration user. If a Data POC edits one,
  it goes to Salesforce as a new Demand.
