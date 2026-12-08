-- =============================================================================
-- RWB Custom Queries — Performance Fix (2026-06-15)
-- =============================================================================
-- PROBLEM: All queries were causing health check flapping (576 state changes
-- in 24h) due to Avni server HTTP 500 "Query took more time to return the
-- result" timeouts across multiple orgs.
--
-- ROOT CAUSES FIXED:
--
-- 1. NOT EXISTS join order (all queries)
--    Old: NOT EXISTS (SELECT 1 FROM flow_request_queue frq
--                     JOIN message_receiver mr ON mr.id = frq.message_receiver_id
--                     WHERE mr.receiver_id = pu.user_id ...)
--    Problem: starts from flow_request_queue (large shared table, no useful
--             index for this query shape) — full table scan per user.
--    Fix:     NOT EXISTS (SELECT 1 FROM message_receiver mr
--                         JOIN flow_request_queue frq ON frq.message_receiver_id = mr.id
--                         WHERE mr.receiver_id = pu.user_id ...)
--             Drives from message_receiver.receiver_id (indexed) instead.
--
-- 2. Missing organisation_id filters on encounter / individual (queries 2, 6, 7)
--    encounter and individual are large shared multi-org tables. Without
--    organisation_id = :org_id they scan all orgs.
--
-- 3. Nudge to register WO: old_sync CTE did SELECT DISTINCT FROM sync_telemetry
--    (full scan) even though only existence was needed. Replaced with EXISTS.
--    Also replaced NOT IN (wo_users subquery) with NOT EXISTS per user.
--
-- 4. Certificate delivery: wo_counts + wo_endline_counts CTEs scanned entire
--    encounter / individual tables for the org then did COUNT comparisons.
--    For high-volume orgs this exceeded the 3-second server timeout.
--    Replaced with per-user EXISTS / NOT EXISTS (short-circuits on first match).
-- =============================================================================

INSERT INTO public.custom_query (id, uuid, name, query, organisation_id, is_voided, version, created_by_id,
                                 last_modified_by_id, created_date_time, last_modified_date_time)
VALUES

-- 1. Work Order Registration (36875)
(DEFAULT, 'a1adbdb4-1301-11f1-ae1c-0248ea85d583', 'Work Order Registration',
'WITH primary_users AS (
    SELECT DISTINCT u.id AS user_id, u.name AS first_name
    FROM public.users u
             JOIN user_group ug ON u.id = ug.user_id AND ug.is_voided = false
             JOIN groups g ON g.id = ug.group_id AND g.is_voided = false
    WHERE g.name = ''Primary Users''
      AND u.disabled_in_cognito = false
      AND u.is_voided = false
      AND u.organisation_id = :org_id
)
SELECT pu.user_id, pu.first_name
FROM primary_users pu
WHERE EXISTS (
    SELECT 1 FROM sync_telemetry st
    WHERE st.user_id = pu.user_id
      AND st.sync_status = ''complete''
      AND st.organisation_id = :org_id
)
AND NOT EXISTS (
    SELECT 1 FROM message_receiver mr
    JOIN flow_request_queue frq ON frq.message_receiver_id = mr.id
    WHERE mr.receiver_id = pu.user_id
      AND mr.receiver_type = ''User''
      AND frq.flow_id = :flow_id
      AND frq.is_voided = false AND frq.delivery_status = ''Sent''
);',
:org_id, false, 0, 1, 1, now(), now()),


-- 2. Nudge to register WO (36876)
(DEFAULT, 'd06712b8-1301-11f1-ae1d-0248ea85d583', 'Nudge to register WO',
'WITH primary_users AS (
    SELECT DISTINCT u.id AS user_id, u.name AS first_name
    FROM public.users u
             JOIN user_group ug ON u.id = ug.user_id AND ug.is_voided = false
             JOIN groups g ON g.id = ug.group_id AND g.is_voided = false
    WHERE g.name = ''Primary Users''
      AND u.disabled_in_cognito = false
      AND u.is_voided = false
      AND u.organisation_id = :org_id
)
SELECT pu.user_id, pu.first_name
FROM primary_users pu
WHERE EXISTS (
    SELECT 1 FROM sync_telemetry st
    WHERE st.user_id = pu.user_id
      AND st.sync_status = ''complete''
      AND st.organisation_id = :org_id
      AND st.created_date_time < now() - INTERVAL ''2 DAYS''
)
AND NOT EXISTS (
    SELECT 1 FROM individual i
    JOIN subject_type st ON st.id = i.subject_type_id
    WHERE i.created_by_id = pu.user_id
      AND st.name = ''Work Order''
      AND i.organisation_id = :org_id
      AND i.is_voided = false
)
AND NOT EXISTS (
    SELECT 1 FROM message_receiver mr
    JOIN flow_request_queue frq ON frq.message_receiver_id = mr.id
    WHERE mr.receiver_id = pu.user_id
      AND mr.receiver_type = ''User''
      AND frq.flow_id = :flow_id
      AND frq.is_voided = false AND frq.delivery_status = ''Sent''
      AND frq.created_date_time > now() - INTERVAL ''3 DAYS''
);',
:org_id, false, 0, 1, 1, now(), now()),


-- 3. Nudge to Login (36859)
(DEFAULT, '0a61e7cc-1302-11f1-ae1e-0248ea85d583', 'Nudge to Login',
'WITH primary_users AS (
    SELECT DISTINCT u.id AS user_id, u.name AS first_name
    FROM public.users u
             JOIN user_group ug ON u.id = ug.user_id AND ug.is_voided = false
             JOIN groups g ON g.id = ug.group_id AND g.is_voided = false
    WHERE g.name = ''Primary Users''
      AND u.disabled_in_cognito = false
      AND u.is_voided = false
      AND u.organisation_id = :org_id
)
SELECT pu.user_id, pu.first_name
FROM primary_users pu
WHERE NOT EXISTS (
    SELECT 1 FROM sync_telemetry st
    WHERE st.user_id = pu.user_id
      AND st.sync_status = ''complete''
      AND st.organisation_id = :org_id
)
AND EXISTS (
    SELECT 1 FROM users u
    WHERE u.id = pu.user_id
      AND u.last_activated_date_time < now() - INTERVAL ''2 DAYS''
)
AND NOT EXISTS (
    SELECT 1 FROM message_receiver mr
    JOIN flow_request_queue frq ON frq.message_receiver_id = mr.id
    WHERE mr.receiver_id = pu.user_id
      AND mr.receiver_type = ''User''
      AND frq.flow_id = :flow_id
      AND frq.is_voided = false AND frq.delivery_status = ''Sent''
      AND frq.created_date_time > now() - INTERVAL ''3 DAYS''
);',
:org_id, false, 0, 1, 1, now(), now()),


-- 4. Successful WO registration (36877)
(DEFAULT, '2656ff9e-1302-11f1-ae1f-0248ea85d583', 'Successful WO registration',
'WITH primary_users AS (
    SELECT DISTINCT u.id AS user_id, u.name AS first_name
    FROM public.users u
             JOIN user_group ug ON u.id = ug.user_id AND ug.is_voided = false
             JOIN groups g ON g.id = ug.group_id AND g.is_voided = false
    WHERE g.name = ''Primary Users''
      AND u.disabled_in_cognito = false
      AND u.is_voided = false
      AND u.organisation_id = :org_id
),
wo_users AS (
    SELECT DISTINCT created_by_id AS user_id
    FROM individual
    WHERE subject_type_id = (
        SELECT id FROM subject_type
        WHERE name = ''Work Order'' AND organisation_id = :org_id AND is_voided = false
    )
)
SELECT pu.user_id, pu.first_name
FROM primary_users pu
JOIN wo_users wo ON pu.user_id = wo.user_id
WHERE NOT EXISTS (
    SELECT 1 FROM message_receiver mr
    JOIN flow_request_queue frq ON frq.message_receiver_id = mr.id
    WHERE mr.receiver_id = pu.user_id
      AND mr.receiver_type = ''User''
      AND frq.flow_id = :flow_id
      AND frq.is_voided = false AND frq.delivery_status = ''Sent''
);',
:org_id, false, 0, 1, 1, now(), now()),


-- 5. Daily Recording (36878)
(DEFAULT, '5b6a83fe-1302-11f1-ae20-0248ea85d583', 'Daily Recording',
'WITH primary_users AS (
    SELECT DISTINCT u.id AS user_id, u.name AS first_name
    FROM public.users u
             JOIN user_group ug ON u.id = ug.user_id AND ug.is_voided = false
             JOIN groups g ON g.id = ug.group_id AND g.is_voided = false
    WHERE g.name = ''Primary Users''
      AND u.disabled_in_cognito = false
      AND u.is_voided = false 
      AND u.organisation_id = :org_id
  ),
entities AS (
    SELECT u.id AS user_id,
           COUNT(DISTINCT CASE WHEN st.name = ''Farmer'' THEN i.id END) AS farmers,
           COUNT(DISTINCT CASE WHEN st.name = ''Excavating Machine'' THEN i.id END) AS machines,
           COUNT(DISTINCT CASE WHEN st.name = ''Gram Panchayat'' THEN i.id END) AS gps
    FROM individual i
             JOIN subject_type st ON st.id = i.subject_type_id
             JOIN users u ON u.id = i.created_by_id
    WHERE i.organisation_id = :org_id
      AND i.is_voided = false
    GROUP BY u.id
)
SELECT pu.user_id, pu.first_name
FROM primary_users pu
JOIN entities e ON pu.user_id = e.user_id
WHERE (e.farmers > 0 OR e.gps > 0)
  AND e.machines > 0
  
AND NOT EXISTS (
    SELECT 1 FROM message_receiver mr
    JOIN flow_request_queue frq ON frq.message_receiver_id = mr.id
    WHERE mr.receiver_id = pu.user_id
      AND mr.receiver_type = ''User''
      AND frq.flow_id = :flow_id
      AND frq.is_voided = false AND frq.delivery_status = ''Sent''
);',
:org_id, false, 0, 1, 1, now(), now()),


-- 6. Nudge for Endline (36879)
(DEFAULT, '654ff854-1302-11f1-ae21-0248ea85d583', 'Nudge for Endline',
'WITH primary_users AS (
    SELECT DISTINCT u.id AS user_id, u.name AS first_name
    FROM public.users u
             JOIN user_group ug ON u.id = ug.user_id AND ug.is_voided = false
             JOIN groups g ON g.id = ug.group_id AND g.is_voided = false
    WHERE g.name = ''Primary Users''
      AND u.disabled_in_cognito = false
      AND u.is_voided = false
      AND u.organisation_id = :org_id
),
work_orders AS (
    SELECT i.id AS work_order_id, i.created_by_id AS user_id
    FROM individual i
             JOIN subject_type st ON st.id = i.subject_type_id
    WHERE st.name = ''Work Order''
      AND i.organisation_id = :org_id
      AND i.is_voided = false
),
-- One pass over recordings and endlines per work order; row-by-row matching blew past the 3 s server limit
work_order_stats AS MATERIALIZED (
    SELECT wo.user_id,
           MAX(e.encounter_date_time) FILTER (WHERE et.name <> ''Work order endline'') AS last_recorded,
           COUNT(*) FILTER (WHERE et.name = ''Work order endline'') AS endlines
    FROM encounter e
             JOIN encounter_type et ON et.id = e.encounter_type_id
             JOIN work_orders wo ON wo.work_order_id = e.individual_id
    WHERE et.name IN (''Work order daily Recording - Machine'', ''Work order daily Recording - Farmer'', ''Work order endline'')
      AND et.organisation_id = :org_id
      AND et.is_voided = false
      AND e.is_voided = false
      AND e.organisation_id = :org_id
    GROUP BY wo.user_id, e.individual_id
),
nudge_worthy_users AS (
    SELECT DISTINCT user_id
    FROM work_order_stats
    WHERE endlines = 0
      AND last_recorded < now() - INTERVAL ''5 DAYS''
),
-- Collected once: under the org role a per-user NOT EXISTS rescanned flow_request_queue for every user
recently_nudged AS MATERIALIZED (
    SELECT DISTINCT mr.receiver_id AS user_id
    FROM flow_request_queue frq
    JOIN message_receiver mr ON mr.id = frq.message_receiver_id
    WHERE mr.receiver_type = ''User''
      AND frq.flow_id = :flow_id
      AND frq.is_voided = false AND frq.delivery_status = ''Sent''
      AND frq.created_date_time > now() - INTERVAL ''3 DAYS''
)
SELECT pu.user_id, pu.first_name
FROM primary_users pu
JOIN nudge_worthy_users nwu ON pu.user_id = nwu.user_id
LEFT JOIN recently_nudged rn ON rn.user_id = pu.user_id
WHERE rn.user_id IS NULL;',
:org_id, false, 0, 1, 1, now(), now()),


-- 7. Nudge for Work Order Endline (36880)
(DEFAULT, '6ce74b44-1302-11f1-ae22-0248ea85d583', 'Nudge for Work Order Endline',
'WITH primary_users AS (
    SELECT DISTINCT u.id AS user_id, u.name AS first_name
    FROM public.users u
             JOIN user_group ug ON u.id = ug.user_id AND ug.is_voided = false
             JOIN groups g ON g.id = ug.group_id AND g.is_voided = false
    WHERE g.name = ''Primary Users''
      AND u.disabled_in_cognito = false
      AND u.is_voided = false
      AND u.organisation_id = :org_id
),
entity_counts AS (
    SELECT u.id AS user_id,
           COUNT(DISTINCT CASE WHEN st.name = ''Farmer'' THEN i.id END) AS farmers,
           COUNT(DISTINCT CASE WHEN st.name = ''Excavating Machine'' THEN i.id END) AS machines,
           COUNT(DISTINCT CASE WHEN st.name = ''Gram Panchayat'' THEN i.id END) AS gps
    FROM individual i
             JOIN subject_type st ON st.id = i.subject_type_id
             JOIN users u ON u.id = i.created_by_id
    WHERE i.organisation_id = :org_id
      AND i.is_voided = false
    GROUP BY u.id
),
endline_counts AS (
    SELECT u.id AS user_id,
           COUNT(DISTINCT CASE WHEN et.name = ''Farmer Endline'' THEN e.individual_id END) AS farmer_endlines,
           COUNT(DISTINCT CASE WHEN et.name = ''Excavating Machine Endline'' THEN e.individual_id END) AS machine_endlines,
           COUNT(DISTINCT CASE WHEN et.name = ''Gram Panchayat Endline'' THEN e.individual_id END) AS gp_endlines
    FROM encounter e
             JOIN encounter_type et ON et.id = e.encounter_type_id
             JOIN users u ON u.id = e.created_by_id
    WHERE e.organisation_id = :org_id
      AND e.is_voided = false
    GROUP BY u.id
),
wo_endline AS (
    SELECT DISTINCT created_by_id AS user_id
    FROM encounter
    WHERE encounter_type_id = (
        SELECT id FROM encounter_type
        WHERE name = ''Work order endline'' AND organisation_id = :org_id AND is_voided = false
    )
    AND organisation_id = :org_id
)
SELECT pu.user_id, pu.first_name
FROM primary_users pu
JOIN entity_counts ec ON pu.user_id = ec.user_id
LEFT JOIN endline_counts el ON pu.user_id = el.user_id
WHERE ec.farmers > 0 AND ec.machines > 0
  AND ec.farmers = COALESCE(el.farmer_endlines, 0)
  AND ec.machines = COALESCE(el.machine_endlines, 0)
  AND (ec.gps = 0 OR ec.gps = COALESCE(el.gp_endlines, 0))
  AND pu.user_id NOT IN (SELECT user_id FROM wo_endline)
  AND NOT EXISTS (
    SELECT 1 FROM message_receiver mr
    JOIN flow_request_queue frq ON frq.message_receiver_id = mr.id
    WHERE mr.receiver_id = pu.user_id
      AND mr.receiver_type = ''User''
      AND frq.flow_id = :flow_id
      AND frq.is_voided = false AND frq.delivery_status = ''Sent''
      AND frq.created_date_time > now() - INTERVAL ''3 DAYS''
);',
:org_id, false, 0, 1, 1, now(), now()),


-- 9. Certificate delivery (32498)
(DEFAULT, 'f7a1c2d3-1302-11f1-ae23-0248ea85d583', 'Certificate delivery',
'WITH primary_users AS (
    SELECT DISTINCT u.id AS user_id, u.name AS first_name
    FROM public.users u
             JOIN user_group ug ON u.id = ug.user_id AND ug.is_voided = false
             JOIN groups g ON g.id = ug.group_id AND g.is_voided = false
    WHERE g.name = ''Primary Users''
      AND u.disabled_in_cognito = false
      AND u.is_voided = false
      AND u.organisation_id = :org_id
),
work_orders AS MATERIALIZED (
    SELECT i.id AS work_order_id, i.created_by_id AS user_id
    FROM individual i
             JOIN subject_type st ON st.id = i.subject_type_id
    WHERE st.name = ''Work Order''
      AND i.organisation_id = :org_id
      AND i.is_voided = false
),
endlined AS MATERIALIZED (
    SELECT DISTINCT e.individual_id AS work_order_id
    FROM encounter e
             JOIN encounter_type et ON et.id = e.encounter_type_id
    WHERE et.name = ''Work order endline''
      AND et.organisation_id = :org_id
      AND et.is_voided = false
      AND e.organisation_id = :org_id
      AND e.is_voided = false
),
-- Users whose every work order has an endline; built once instead of per-user NOT EXISTS (20 s for gdgs25-26)
all_endlined_users AS (
    SELECT wo.user_id
    FROM work_orders wo
             LEFT JOIN endlined en ON en.work_order_id = wo.work_order_id
    GROUP BY wo.user_id
    HAVING bool_and(en.work_order_id IS NOT NULL)
),
already_sent AS MATERIALIZED (
    SELECT DISTINCT mr.receiver_id AS user_id
    FROM flow_request_queue frq
             JOIN message_receiver mr ON mr.id = frq.message_receiver_id
    WHERE mr.receiver_type = ''User''
      AND frq.flow_id = :flow_id
      AND frq.is_voided = false AND frq.delivery_status = ''Sent''
)
SELECT pu.user_id, pu.first_name
FROM primary_users pu
JOIN all_endlined_users aeu ON aeu.user_id = pu.user_id
LEFT JOIN already_sent s ON s.user_id = pu.user_id
WHERE s.user_id IS NULL;',
:org_id, false, 0, 1, 1, now(), now());
