-- Run after the load test. Expected: duplicate_matched = 0.
-- psql -h localhost -U <user> -d reconguard_db -v tenant=tenant-load -f load-tests/sql/duplicate_matched_check.sql
-- transaction_id is the PK, so a repeated transaction cannot be stored; the checks below
-- cover duplicated/over-matched legs and broken pairings.
SELECT
    (
        -- (tenant, order) with more than 2 MATCHED legs, or 2 legs of the same type
        SELECT count(*) FROM (
            SELECT tenant_id, order_id
            FROM transactions
            WHERE status = 'MATCHED' AND tenant_id = :'tenant'
            GROUP BY tenant_id, order_id
            HAVING count(*) > 2 OR count(DISTINCT type) < count(*)
        ) g
    ) + (
        -- a leg claimed as counterpart by more than one MATCHED row
        SELECT count(*) FROM (
            SELECT matched_with_transaction_id
            FROM transactions
            WHERE status = 'MATCHED' AND tenant_id = :'tenant'
              AND matched_with_transaction_id IS NOT NULL
            GROUP BY matched_with_transaction_id
            HAVING count(*) > 1
        ) m
    ) + (
        -- MATCHED leg whose counterpart is missing or not reciprocally MATCHED
        SELECT count(*) FROM transactions t
        LEFT JOIN transactions p
               ON p.tenant_id = t.tenant_id AND p.transaction_id = t.matched_with_transaction_id
        WHERE t.status = 'MATCHED' AND t.tenant_id = :'tenant'
          AND (p.transaction_id IS NULL OR p.status <> 'MATCHED'
               OR p.matched_with_transaction_id <> t.transaction_id)
    ) AS duplicate_matched;
