-- ============================================================
-- Tanuh diabetes screening to the data quality service (integration-service#145)
-- Target: the integration service's database that runs the organisation (int-prod for tanuh_uat and tanuh_stg).
--
-- Adds, to an organisation that is already set up, what the job needs to check its diabetes screenings, from both
-- the Avni Diabetes Screening and the Type 1 Diabetes Screening forms: where the first run starts reading each form,
-- and the rules that fail a screening. New organisations get all three from their setup script
-- (docs/tanuh-uat-setup.sql, docs/tanuh-staging-setup.sql).
--
-- Before running:
--   1. Replace <ORGANISATION> with the integration system's name: tanuh_uat or tanuh_stg. For tanuh_prod, see
--      docs/tanuh-runbook.md, "Diabetes screenings".
--   2. The first run reads diabetes screenings changed after this moment, in UTC. To send older ones too, replace
--      timezone('UTC', now()) in Step 2 with TIMESTAMP '<yyyy-mm-dd hh:mi:ss>' in UTC, in both inserts.
--   3. The data quality service's tenant must carry the diabetes_screening record type, or every diabetes screening
--      waits with DataQualityCallFailed ("DQS has no route for diabetes_screening"): samvit-staging and samvit-uat do
--      once the data quality service's change for PE-424 is deployed, samvit (production) does not.
--
-- Every insert is guarded, so running it again changes nothing.
--
-- Afterwards, in this order (docs/tanuh-runbook.md, "Diabetes screenings"): the data quality service's change deployed,
-- then the integration service build that knows diabetes screenings deployed, which restarts it, then
-- docs/tanuh-mapping-bundle imported again as this organisation's bundle, which brings the diabetes screening rows.
-- Until the rows are there nothing of the diabetes screenings is read.
-- ============================================================

-- Step 1: the data quality service's rules whose failure makes a diabetes screening QC Fail. ST-001 is no visit time,
-- or one in the future. Kept apart from the oral and breast lists, as those name rules this record does not run.
INSERT INTO integration_system_config (integration_system_id, key, value, uuid, is_secret)
SELECT s.id, 'diabetes_screening_qc_fail_rules', 'ST-001', uuid_generate_v4(), false
FROM integration_system s
WHERE s.name = '<ORGANISATION>'
  AND NOT EXISTS (SELECT 1 FROM integration_system_config x WHERE x.integration_system_id = s.id AND x.key = 'diabetes_screening_qc_fail_rules');

-- Step 2: where the first run starts reading each diabetes form, as UTC wall-clock like the oral cursor. Each form
-- has its own read position, and a run fails while either is missing.
INSERT INTO integrating_entity_status (entity_type, read_upto_date_time, integration_system_id, uuid)
SELECT 'TanuhDiabetesScreening', timezone('UTC', now())::timestamp(3), s.id, uuid_generate_v4()
FROM integration_system s
WHERE s.name = '<ORGANISATION>'
  AND NOT EXISTS (SELECT 1 FROM integrating_entity_status x WHERE x.integration_system_id = s.id AND x.entity_type = 'TanuhDiabetesScreening');

INSERT INTO integrating_entity_status (entity_type, read_upto_date_time, integration_system_id, uuid)
SELECT 'TanuhType1DiabetesScreening', timezone('UTC', now())::timestamp(3), s.id, uuid_generate_v4()
FROM integration_system s
WHERE s.name = '<ORGANISATION>'
  AND NOT EXISTS (SELECT 1 FROM integrating_entity_status x WHERE x.integration_system_id = s.id AND x.entity_type = 'TanuhType1DiabetesScreening');

-- ============================================================
-- Verification
-- ============================================================
SELECT key, value
FROM integration_system_config
WHERE integration_system_id = (SELECT id FROM integration_system WHERE name = '<ORGANISATION>')
  AND key IN ('diabetes_screening_qc_fail_rules', 'dqs_enabled', 'dqs_api_url', 'dqs_tenant');

SELECT entity_type, read_upto_date_time AS reads_after_utc
FROM integrating_entity_status
WHERE integration_system_id = (SELECT id FROM integration_system WHERE name = '<ORGANISATION>')
ORDER BY entity_type;
