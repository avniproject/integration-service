-- Lets the Bahmni job run on a non-prod integration server.
-- The value must equal the server's AVNI_INT_ENV. Without this row the Bahmni job only runs when AVNI_INT_ENV = prod.
-- Run once on the prerelease avni-int DB. Safe to re-run.

INSERT INTO integration_system_config (integration_system_id, key, value, uuid)
SELECT id, 'int_env', 'prerelease', uuid_generate_v4()
FROM integration_system
WHERE system_type = 'bahmni'
  AND NOT EXISTS (SELECT 1 FROM integration_system_config c
                  WHERE c.integration_system_id = integration_system.id AND c.key = 'int_env');

-- Check: one row, value = AVNI_INT_ENV of the prerelease server
SELECT s.name, c.key, c.value
FROM integration_system_config c JOIN integration_system s ON s.id = c.integration_system_id
WHERE s.system_type = 'bahmni' AND c.key = 'int_env';
