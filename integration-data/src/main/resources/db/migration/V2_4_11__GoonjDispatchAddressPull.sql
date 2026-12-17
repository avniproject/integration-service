-- Goonj: pull Dispatch Addresses from Salesforce into Avni (Goonj-Data-Tech/work#49)

-- Sync bookmark. entity_type is GoonjEntityType.DispatchAddress.name(); the first run pulls every address
INSERT INTO integrating_entity_status (entity_type, read_upto_date_time, integration_system_id, uuid)
VALUES ('DispatchAddress', '2000-01-01', (SELECT id FROM integration_system WHERE name = 'Goonj'), uuid_generate_v4())
ON CONFLICT (entity_type, integration_system_id) DO NOTHING;

INSERT INTO mapping_group (name, integration_system_id, uuid, is_voided)
SELECT 'Dispatch Address', s.id, uuid_generate_v4(), false
FROM integration_system s
WHERE s.name = 'Goonj'
  AND NOT EXISTS (SELECT 1 FROM mapping_group g WHERE g.name = 'Dispatch Address' AND g.integration_system_id = s.id);

-- Already present where Goonj runs; created only on a fresh database
INSERT INTO mapping_type (name, integration_system_id, uuid, is_voided)
SELECT 'Observations', s.id, uuid_generate_v4(), false
FROM integration_system s
WHERE s.name = 'Goonj'
  AND NOT EXISTS (SELECT 1 FROM mapping_type t WHERE t.name = 'Observations' AND t.integration_system_id = s.id);

-- Salesforce field -> concept on the Dispatch Address Registration form. All are Text, so no data_type_hint
INSERT INTO mapping_metadata (int_system_value, avni_value, data_type_hint, integration_system_id, mapping_group_id, mapping_type_id, uuid, is_voided)
SELECT v.int_system_value, v.avni_value, NULL, b.system_id, b.group_id, b.type_id, uuid_generate_v4(), false
FROM (VALUES
    ('AccountName', 'Account  name'),
    ('AccountCode', 'Account code'),
    ('Block', 'Block'),
    ('OtherBlock', 'Other Block'),
    ('Village', 'Village'),
    ('OtherVillage', 'Other Village'),
    ('TolaMohalla', 'Tola / Mohalla'),
    ('City', 'City'),
    ('Street', 'Street'),
    ('PostalCode', 'Postal Code')
) AS v(int_system_value, avni_value)
CROSS JOIN (
    SELECT s.id AS system_id,
           (SELECT g.id FROM mapping_group g WHERE g.name = 'Dispatch Address' AND g.integration_system_id = s.id) AS group_id,
           (SELECT t.id FROM mapping_type t WHERE t.name = 'Observations' AND t.integration_system_id = s.id) AS type_id
    FROM integration_system s WHERE s.name = 'Goonj'
) AS b
WHERE NOT EXISTS (
    SELECT 1 FROM mapping_metadata m
    WHERE m.int_system_value = v.int_system_value AND m.mapping_group_id = b.group_id
      AND m.mapping_type_id = b.type_id AND m.is_voided = false
);
