-- Dispatch Address names in Avni are now state - district - account - code (was account - village - block - district - code).
-- Pull every address again so the ones already in Avni get the new name.
UPDATE integrating_entity_status
SET read_upto_date_time = '2000-01-01'
WHERE entity_type = 'DispatchAddress'
  AND integration_system_id = (SELECT id FROM integration_system WHERE name = 'Goonj');
