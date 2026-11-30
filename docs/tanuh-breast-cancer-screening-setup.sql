-- ============================================================
-- Tanuh breast cancer screening to the data quality service (integration-service#134)
-- Target: the integration service's database that runs the organisation (int-prod for tanuh_uat and tanuh_stg).
--
-- Adds, to an organisation that is already set up, what the job needs to check its Breast Cancer Screenings:
-- where the first run starts reading them, and the rules that fail one. New organisations get both from their
-- setup script (docs/tanuh-uat-setup.sql, docs/tanuh-staging-setup.sql).
--
-- Before running:
--   1. Replace <ORGANISATION> with the integration system's name: tanuh_uat or tanuh_stg.
--   2. The first run reads breast cancer screenings changed after this moment, in UTC. To send older ones too, replace
--      timezone('UTC', now()) in Step 2 with TIMESTAMP '<yyyy-mm-dd hh:mi:ss>' in UTC.
--   3. The data quality service's tenant must carry the breast_cancer_screening record type, or every breast cancer screening
--      waits with DataQualityCallFailed ("DQS has no route for breast_cancer_screening"): samvit-staging and samvit-uat do,
--      samvit (production) does not yet.
--
-- Every insert is guarded, so running it again changes nothing.
--
-- Afterwards: import docs/tanuh-mapping-bundle again as this organisation's bundle (docs/tanuh-runbook.md, "Question
-- and answer names"), which brings the breast cancer screening rows, and restart. Until both are done nothing of the breast cancer screenings
-- is read: an organisation without the breast cancer screening rows has them left alone.
-- ============================================================

-- Step 1: the data quality service's rules whose failure makes a breast cancer screening QC Fail. ST-001 is no visit time,
-- or one in the future. The oral screening's qc_fail_rules are kept apart, as they name rules this record does not run.
INSERT INTO integration_system_config (integration_system_id, key, value, uuid, is_secret)
SELECT s.id, 'breast_cancer_screening_qc_fail_rules', 'ST-001', uuid_generate_v4(), false
FROM integration_system s
WHERE s.name = '<ORGANISATION>'
  AND NOT EXISTS (SELECT 1 FROM integration_system_config x WHERE x.integration_system_id = s.id AND x.key = 'breast_cancer_screening_qc_fail_rules');

-- Step 2: where the first run starts reading breast cancer screenings, as UTC wall-clock like the oral cursor.
INSERT INTO integrating_entity_status (entity_type, read_upto_date_time, integration_system_id, uuid)
SELECT 'TanuhBreastCancerScreening', timezone('UTC', now())::timestamp(3), s.id, uuid_generate_v4()
FROM integration_system s
WHERE s.name = '<ORGANISATION>'
  AND NOT EXISTS (SELECT 1 FROM integrating_entity_status x WHERE x.integration_system_id = s.id AND x.entity_type = 'TanuhBreastCancerScreening');

-- ============================================================
-- Verification
-- ============================================================
SELECT key, value
FROM integration_system_config
WHERE integration_system_id = (SELECT id FROM integration_system WHERE name = '<ORGANISATION>')
  AND key IN ('breast_cancer_screening_qc_fail_rules', 'dqs_enabled', 'dqs_api_url', 'dqs_tenant');

SELECT entity_type, read_upto_date_time AS reads_after_utc
FROM integrating_entity_status
WHERE integration_system_id = (SELECT id FROM integration_system WHERE name = '<ORGANISATION>')
ORDER BY entity_type;
