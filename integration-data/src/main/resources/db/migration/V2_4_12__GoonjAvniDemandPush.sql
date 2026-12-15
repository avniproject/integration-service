-- Goonj: send Demands registered in Avni to Salesforce (Goonj-Data-Tech/work#51)

-- Sync bookmark for the push, separate from the Demand pull's 'Demand' row. entity_type is
-- GoonjEntityType.AvniDemand.getDbName(). Starts now, so Demands saved before this deploy are not sent
INSERT INTO integrating_entity_status (entity_type, read_upto_date_time, integration_system_id, uuid)
VALUES ('Avni Demand', now(), (SELECT id FROM integration_system WHERE name = 'Goonj'), uuid_generate_v4())
ON CONFLICT (entity_type, integration_system_id) DO NOTHING;

-- Salesforce rejects an edit once the Demand is assigned to a Processing Center. Retrying cannot succeed,
-- so it is Terminal. comparison_operator '1' = CONTAINS, follow_up_step '1' = Terminal (stored as ordinals)
INSERT INTO error_type (name, integration_system_id, comparison_operator, comparison_value, uuid, is_voided, follow_up_step)
SELECT 'DemandAssignedInSalesforce', s.id, '1', 'Demand cannot be edited as its Demand Assignment already has a Processing Center assigned',
       uuid_generate_v4(), false, '1'
FROM integration_system s
WHERE s.name = 'Goonj'
  AND NOT EXISTS (SELECT 1 FROM error_type et WHERE et.integration_system_id = s.id AND et.name = 'DemandAssignedInSalesforce');
