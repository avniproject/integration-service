-- ============================================================
-- Tanuh high-risk model, PRODUCTION (integration-service#132)
-- Target: the PRODUCTION integration service's database (int-prod),
--         which works against Tanuh's production organisation on app.avniproject.org.
--
-- Run only once the epic's list under "Before production" holds (avni-product#1910).
--
-- Before running:
--   1. Replace <AVNI_USER> and <AVNI_PASSWORD> with the job user the implementation team created
--      in Tanuh production. It belongs to the Integration group only.
--   2. Create the organisation's two health checks first (docs/tanuh-runbook.md, "Health checks").
--      They are production's own, not UAT's.
--   3. Run this just before the restart that switches Tanuh on. The first run reads screenings
--      changed after this moment, in UTC whatever the session's time zone.
--   4. If review booking has already stopped on production, start from the moment it stopped instead
--      (Step 3). A promotion of the Oral Screening form cut from UAT after UAT's booking stop (Round 2)
--      stops production's booking when it lands. A screening referred after that books no review, and a
--      start at the restart would never read it, so it would never reach the physician.
--
--   5. Replace <DQS_API_URL> with the data quality service's address for this environment (docs/tanuh-runbook.md,
--      "The data quality service"). Every screening is sent there before anything else happens to it.
--
-- Every insert is guarded, so running it again changes nothing.
--
-- Afterwards, before the restart: import docs/tanuh-mapping-bundle as this organisation's bundle (docs/tanuh-runbook.md,
-- "Question and answer names"). Without the names every job of the organisation fails.
--
-- On an organisation whose bundle was imported before a release that adds a key, run this file again before
-- deploying that release: Step 5 adds the keys added since, and changes nothing on a fresh organisation, which
-- gets them from the bundle.
-- ============================================================

-- Step 0: a database built by migrations can leave this id sequence behind rows inserted with fixed ids.
-- This only ever moves it forward.
SELECT setval('integration_system_id_seq',
              GREATEST((SELECT COALESCE(MAX(id), 1) FROM integration_system),
                       (SELECT last_value FROM integration_system_id_seq)));

-- Step 1: the organisation's integration system. The name is unique across every module and is
-- also the health checks' slug, so it stays lower case with no spaces.
INSERT INTO integration_system (name, system_type, uuid, is_voided)
SELECT 'tanuh_prod', 'tanuh', uuid_generate_v4(), false
WHERE NOT EXISTS (SELECT 1 FROM integration_system WHERE name = 'tanuh_prod');

-- Step 2: settings, read when the service starts. A change needs a restart.
INSERT INTO integration_system_config (integration_system_id, key, value, uuid, is_secret)
SELECT s.id, c.key, c.value, uuid_generate_v4(), c.is_secret
FROM integration_system s
CROSS JOIN (VALUES
    ('avni_api_url', 'https://app.avniproject.org', false),
    ('avni_user', '<AVNI_USER>', false),
    ('avni_password', '<AVNI_PASSWORD>', true),
    ('avni_auth_enabled', 'true', false),
    ('int_env', 'prod', false),
    ('main.scheduled.job.cron', '0 */15 * * * ?', false),
    ('error.scheduled.job.cron', '0 5/15 * * * ?', false),
    ('model_stub_mode', 'accept', false),
    ('dqs_api_url', '<DQS_API_URL>', false),
    ('dqs_tenant', 'samvit', false),
    ('qc_fail_rules', 'ST-001,SM-003,QC-030', false)
) AS c(key, value, is_secret)
WHERE s.name = 'tanuh_prod'
  AND NOT EXISTS (SELECT 1 FROM integration_system_config x WHERE x.integration_system_id = s.id AND x.key = c.key);

-- Step 3: where the first run starts reading. The service reads this column as UTC wall-clock, so it is
-- seeded with timezone('UTC', now()); a plain now() in an Indian-time session would start 5.5 hours late.
-- To start from an earlier moment, such as when review booking stopped (see the header), replace the expression
-- with TIMESTAMP '<yyyy-mm-dd hh:mi:ss>' in UTC.
INSERT INTO integrating_entity_status (entity_type, read_upto_date_time, integration_system_id, uuid)
SELECT 'TanuhOralScreening', timezone('UTC', now())::timestamp(3), s.id, uuid_generate_v4()
FROM integration_system s
WHERE s.name = 'tanuh_prod'
  AND NOT EXISTS (SELECT 1 FROM integrating_entity_status x WHERE x.integration_system_id = s.id AND x.entity_type = 'TanuhOralScreening');

-- Step 4: the reasons a screening waits for a retry. follow_up_step '0' is Process (read as an ordinal).
INSERT INTO error_type (name, integration_system_id, uuid, follow_up_step, comparison_operator)
SELECT t.name, s.id, uuid_generate_v4(), '0', NULL
FROM integration_system s
CROSS JOIN (VALUES ('DataQualityCallFailed'), ('HighRiskModelCallFailed'), ('ScreeningProcessingFailed')) AS t(name)
WHERE s.name = 'tanuh_prod'
  AND NOT EXISTS (SELECT 1 FROM error_type e WHERE e.integration_system_id = s.id AND e.name = t.name);

-- Step 5: question names added to docs/tanuh-mapping-bundle after the organisation's bundle was imported. Each row
-- has the bundle's uuid, so a later bundle import updates it in place. It needs the bundle's mapping group
-- (Oral Screening) and type (Concept), so on an organisation with no bundle yet it adds nothing.
INSERT INTO mapping_metadata (int_system_value, avni_value, about, data_type_hint, integration_system_id,
                              mapping_group_id, mapping_type_id, uuid, is_voided)
SELECT m.key, m.name, NULL, NULL, s.id, g.id, t.id, m.uuid, false
FROM integration_system s
JOIN mapping_group g ON g.integration_system_id = s.id AND g.uuid = 'd41712c8-beec-4019-b03b-70fcfe0907b6'
JOIN mapping_type t ON t.integration_system_id = s.id AND t.uuid = '1acc87b6-48b2-432d-9762-506e9513f779'
CROSS JOIN (VALUES
    ('worker_still_refers', 'No referral required as app found no suspicious lesions. Do you still want to refer?',
     'a60340ff-2024-4941-8c84-018d79a1b90e')
) AS m(key, name, uuid)
WHERE s.name = 'tanuh_prod'
  AND NOT EXISTS (SELECT 1 FROM mapping_metadata x WHERE x.integration_system_id = s.id AND x.uuid = m.uuid);

-- ============================================================
-- Verification: what this organisation now has
-- ============================================================
SELECT id, name, system_type, is_voided FROM integration_system WHERE name = 'tanuh_prod';

SELECT key, CASE WHEN is_secret THEN '(secret)' ELSE value END AS value
FROM integration_system_config
WHERE integration_system_id = (SELECT id FROM integration_system WHERE name = 'tanuh_prod')
ORDER BY key;

SELECT entity_type, read_upto_date_time AS reads_after_utc
FROM integrating_entity_status
WHERE integration_system_id = (SELECT id FROM integration_system WHERE name = 'tanuh_prod');

SELECT name, follow_up_step, comparison_operator
FROM error_type
WHERE integration_system_id = (SELECT id FROM integration_system WHERE name = 'tanuh_prod')
ORDER BY name;

SELECT count(*) AS question_names,
       count(*) FILTER (WHERE int_system_value = 'worker_still_refers') AS worker_still_refers
FROM mapping_metadata
WHERE integration_system_id = (SELECT id FROM integration_system WHERE name = 'tanuh_prod') AND NOT is_voided;
