-- Start these accounts after the January 2026 evaluation so the February
-- cutoff produces one batch-processing workload across 10,000 deposits.
INSERT INTO time_deposits (
    id, plan_type, opened_date, balance, last_interest_applied_date, last_interest_evaluated_period, version
)
SELECT id,
       CASE id % 4
           WHEN 0 THEN 'basic'
           WHEN 1 THEN 'student'
           WHEN 2 THEN 'premium'
           ELSE 'unknown'
       END,
       DATE '2025-11-01',
       10000.00 + (id % 1000) * 10,
       CASE WHEN id % 4 <> 3 THEN DATE '2026-01-31' END,
       DATE '2026-01-31',
       3
FROM generate_series(10001, 20000) AS deposit(id)
ON CONFLICT (id) DO NOTHING;
