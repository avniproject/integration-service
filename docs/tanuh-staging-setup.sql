-- ============================================================
-- Tanuh high-risk model, STAGING (integration-service#134, integration-service#145)
-- Target: the PRODUCTION integration service's database (int-prod),
--         which works against Tanuh's staging organisation, tanuh_stg, on app.avniproject.org.
--         Staging runs there for the same reason UAT does: Tanuh's model service accepts only the AWS role
--         avni_integration_service, and only int-prod runs as that role.
--
-- Before running:
--   1. Replace <AVNI_USER> and <AVNI_PASSWORD> with the job user the implementation team created
--      in tanuh_stg. It belongs to the Integration group only.
--   2. Create the organisation's two health checks first, tanuh_stg and tanuh_stg-error (docs/tanuh-runbook.md, "Health checks").
--   3. Run this just before the restart that switches Tanuh on. The first run reads screenings
--      changed after this moment, in UTC whatever the session's time zone.
--
--   4. The data quality check is on, against the staging data quality service at https://samvit-dqs-staging.tanuh.ai
--      (docs/tanuh-runbook.md, "The data quality service"). Before the restart,
--      let the job user into that service ("Letting the job user in"); until then every screening that may go is
--      sent with no verdict and waits for its verdict with DataQualityCallFailed, as qc_blocks_model is 'false'
--      (below). The organisation's tenant there is samvit-staging. The organisation needs the QC questions
--      the job writes (docs/tanuh-runbook.md, section 2, step 1).
--      A screening whose data fails the check's rules still goes to Tanuh's model, because qc_blocks_model is 'false'
--      (Fathima for Tanuh, 15 Dec 2026, PE-375); set it to 'true' to keep it from the model. Photo problems keep a
--      screening from the model whatever the setting.
--   5. Tanuh's model service is not set up for staging yet, so this sets none of its settings (ocshr_api_url,
--      ocshr_credential_config, high_risk_avni_user, avni_organisation_id). A screening that passes QC with photos gets
--      its verdict, then waits with HighRiskModelCallFailed, and the retry check (tanuh_stg-error) stays red. Add the
--      four rows, as in docs/tanuh-uat-setup.sql, once Tanuh gives staging's values, and restart.
--   6. int_env is 'prod' to match int-prod's AVNI_INT_ENV; on a mismatch the service skips the organisation and logs
--      "Environment mismatch detected".
--
-- Every insert is guarded, so running it again changes nothing.
--
-- Afterwards, before the restart: import docs/tanuh-mapping-bundle as this organisation's bundle (docs/tanuh-runbook.md,
-- "Question and answer names"). Without the names every job of the organisation fails.
--
-- On an organisation whose bundle was imported before a release that adds a key, run Step 5 before deploying that
-- release (docs/tanuh-runbook.md, "A release that adds a key").
-- On an organisation that already runs, the diabetes screenings are added with
-- docs/tanuh-diabetes-screening-setup.sql instead, in the order docs/tanuh-runbook.md, "Diabetes screenings", gives.
-- ============================================================

-- Step 0: a database built by migrations can leave this id sequence behind rows inserted with fixed ids.
-- This only ever moves it forward.
SELECT setval('integration_system_id_seq',
              GREATEST((SELECT COALESCE(MAX(id), 1) FROM integration_system),
                       (SELECT last_value FROM integration_system_id_seq)));

-- Step 1: the organisation's integration system. The name is unique across every module and is
-- also the health checks' slug, so it stays lower case with no spaces.
INSERT INTO integration_system (name, system_type, uuid, is_voided)
SELECT 'tanuh_stg', 'tanuh', uuid_generate_v4(), false
WHERE NOT EXISTS (SELECT 1 FROM integration_system WHERE name = 'tanuh_stg');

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
    ('dqs_enabled', 'true', false),
    ('qc_blocks_model', 'false', false),
    ('dqs_api_url', 'https://samvit-dqs-staging.tanuh.ai', false),
    ('dqs_tenant', 'samvit-staging', false),
    ('qc_fail_rules', 'ST-001,QC-030', false),
    ('breast_cancer_screening_qc_fail_rules', 'ST-001', false),
    ('diabetes_screening_qc_fail_rules', 'ST-001', false)
) AS c(key, value, is_secret)
WHERE s.name = 'tanuh_stg'
  AND NOT EXISTS (SELECT 1 FROM integration_system_config x WHERE x.integration_system_id = s.id AND x.key = c.key);

-- Step 3: where the first run starts reading. The service reads this column as UTC wall-clock, so it is
-- seeded with timezone('UTC', now()); a plain now() in an Indian-time session would start 5.5 hours late.
-- To start from an earlier moment, replace the expression with TIMESTAMP '<yyyy-mm-dd hh:mi:ss>' in UTC.
INSERT INTO integrating_entity_status (entity_type, read_upto_date_time, integration_system_id, uuid)
SELECT 'TanuhOralScreening', timezone('UTC', now())::timestamp(3), s.id, uuid_generate_v4()
FROM integration_system s
WHERE s.name = 'tanuh_stg'
  AND NOT EXISTS (SELECT 1 FROM integrating_entity_status x WHERE x.integration_system_id = s.id AND x.entity_type = 'TanuhOralScreening');

-- The same for Breast Cancer Screenings, which go to the data quality service only (docs/tanuh-runbook.md, "Breast
-- cancer screenings").
INSERT INTO integrating_entity_status (entity_type, read_upto_date_time, integration_system_id, uuid)
SELECT 'TanuhBreastCancerScreening', timezone('UTC', now())::timestamp(3), s.id, uuid_generate_v4()
FROM integration_system s
WHERE s.name = 'tanuh_stg'
  AND NOT EXISTS (SELECT 1 FROM integrating_entity_status x WHERE x.integration_system_id = s.id AND x.entity_type = 'TanuhBreastCancerScreening');

-- The same for the two diabetes screening forms, each with its own read position, which also go to the data quality
-- service only (docs/tanuh-runbook.md, "Diabetes screenings").
INSERT INTO integrating_entity_status (entity_type, read_upto_date_time, integration_system_id, uuid)
SELECT 'TanuhDiabetesScreening', timezone('UTC', now())::timestamp(3), s.id, uuid_generate_v4()
FROM integration_system s
WHERE s.name = 'tanuh_stg'
  AND NOT EXISTS (SELECT 1 FROM integrating_entity_status x WHERE x.integration_system_id = s.id AND x.entity_type = 'TanuhDiabetesScreening');

INSERT INTO integrating_entity_status (entity_type, read_upto_date_time, integration_system_id, uuid)
SELECT 'TanuhType1DiabetesScreening', timezone('UTC', now())::timestamp(3), s.id, uuid_generate_v4()
FROM integration_system s
WHERE s.name = 'tanuh_stg'
  AND NOT EXISTS (SELECT 1 FROM integrating_entity_status x WHERE x.integration_system_id = s.id AND x.entity_type = 'TanuhType1DiabetesScreening');

-- Step 4: the reasons a screening waits. follow_up_step is read as an ordinal: '0' is Process, which the retry job
-- tries again.
INSERT INTO error_type (name, integration_system_id, uuid, follow_up_step, comparison_operator)
SELECT t.name, s.id, uuid_generate_v4(), t.step, NULL
FROM integration_system s
CROSS JOIN (VALUES ('DataQualityCallFailed', '0'), ('HighRiskModelCallFailed', '0'), ('ScreeningProcessingFailed', '0')) AS t(name, step)
WHERE s.name = 'tanuh_stg'
  AND NOT EXISTS (SELECT 1 FROM error_type e WHERE e.integration_system_id = s.id AND e.name = t.name);

-- Step 5: question names added to docs/tanuh-mapping-bundle after the organisation's bundle was imported. Each row
-- has the bundle's uuid, so a later bundle import updates it in place. A key the organisation already has, under any
-- uuid, is left alone: a second row for one key stops every job. It needs the bundle's mapping group (Oral Screening)
-- and type (Concept, voided on purpose), so on an organisation with no bundle yet it adds nothing.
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
WHERE s.name = 'tanuh_stg'
  AND NOT EXISTS (SELECT 1 FROM mapping_metadata x
                  WHERE x.integration_system_id = s.id
                    AND (x.uuid = m.uuid OR (x.int_system_value = m.key AND x.mapping_group_id = g.id AND NOT x.is_voided)));

-- A row with the bundle's uuid that was voided blocks the insert above, since the uuid is unique within the
-- organisation, and the job ignores voided rows. This puts it back, unless the key is active under another uuid.
UPDATE mapping_metadata x
SET is_voided = false, int_system_value = m.key, avni_value = m.name, mapping_group_id = g.id, mapping_type_id = t.id
FROM integration_system s
JOIN mapping_group g ON g.integration_system_id = s.id AND g.uuid = 'd41712c8-beec-4019-b03b-70fcfe0907b6'
JOIN mapping_type t ON t.integration_system_id = s.id AND t.uuid = '1acc87b6-48b2-432d-9762-506e9513f779'
CROSS JOIN (VALUES
    ('worker_still_refers', 'No referral required as app found no suspicious lesions. Do you still want to refer?',
     'a60340ff-2024-4941-8c84-018d79a1b90e')
) AS m(key, name, uuid)
WHERE s.name = 'tanuh_stg'
  AND x.integration_system_id = s.id AND x.uuid = m.uuid AND x.is_voided
  AND NOT EXISTS (SELECT 1 FROM mapping_metadata y
                  WHERE y.integration_system_id = s.id AND y.int_system_value = m.key
                    AND y.mapping_group_id = g.id AND NOT y.is_voided);

-- ============================================================
-- Verification: what this organisation now has
-- ============================================================
SELECT id, name, system_type, is_voided FROM integration_system WHERE name = 'tanuh_stg';

SELECT key, CASE WHEN is_secret THEN '(secret)' ELSE value END AS value
FROM integration_system_config
WHERE integration_system_id = (SELECT id FROM integration_system WHERE name = 'tanuh_stg')
ORDER BY key;

SELECT entity_type, read_upto_date_time AS reads_after_utc
FROM integrating_entity_status
WHERE integration_system_id = (SELECT id FROM integration_system WHERE name = 'tanuh_stg');

SELECT name, follow_up_step, comparison_operator
FROM error_type
WHERE integration_system_id = (SELECT id FROM integration_system WHERE name = 'tanuh_stg')
ORDER BY name;

-- The job's names: one active row per key, and worker_still_refers among them.
SELECT count(*) AS names, count(DISTINCT m.int_system_value) AS keys,
       count(*) FILTER (WHERE m.int_system_value = 'worker_still_refers') AS worker_still_refers
FROM mapping_metadata m
JOIN mapping_group g ON g.id = m.mapping_group_id AND g.name = 'Oral Screening'
WHERE m.integration_system_id = (SELECT id FROM integration_system WHERE name = 'tanuh_stg') AND NOT m.is_voided;
