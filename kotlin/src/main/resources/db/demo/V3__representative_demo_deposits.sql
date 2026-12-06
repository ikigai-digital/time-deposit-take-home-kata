-- Extend existing demo databases without changing the deposits created by V2.
-- Use a cutoff of 2026-02-28 to exercise the exact day-count boundaries.
INSERT INTO time_deposits (
    id, plan_type, opened_date, balance, last_interest_applied_date, last_interest_evaluated_period, version
) VALUES
    (4,  'basic',   DATE '2026-01-29',  9000.00, NULL,              NULL,              0), -- 30 days
    (5,  'basic',   DATE '2026-01-28',  9000.00, NULL,              NULL,              0), -- 31 days
    (6,  'premium', DATE '2026-01-14', 12000.00, NULL,              NULL,              0), -- 45 days
    (7,  'premium', DATE '2026-01-13', 12000.00, NULL,              NULL,              0), -- 46 days
    (8,  'student', DATE '2026-01-29',  6000.00, NULL,              NULL,              0), -- 30 days
    (9,  'student', DATE '2026-01-28',  6000.00, NULL,              NULL,              0), -- 31 days
    (10, 'student', DATE '2025-02-28',  7000.00, DATE '2026-01-31', DATE '2026-01-31', 12), -- 365 days
    (11, 'student', DATE '2025-02-27',  7000.00, DATE '2026-01-31', DATE '2026-01-31', 12), -- 366 days
    (12, 'unknown', DATE '2025-11-01', 10000.00, NULL,              DATE '2026-01-31',  3),
    (13, 'basic',   DATE '2025-10-01', 12000.00, DATE '2026-01-31', DATE '2026-01-31',  4), -- catch-up after January
    (14, 'premium', DATE '2025-11-01', 12000.00, DATE '2026-02-28', DATE '2026-02-28',  4), -- February already paid
    (15, 'student', DATE '2025-01-31',  6500.00, DATE '2026-01-31', DATE '2026-02-28', 14), -- February evaluated at zero
    (16, 'basic',   DATE '2025-11-01',     0.00, NULL,              DATE '2026-01-31',  3),
    (17, 'basic',   DATE '2025-11-01',     0.01, NULL,              DATE '2026-01-31',  3), -- rounds to zero
    (18, 'basic',   DATE '2025-11-01',  8500.00, DATE '2026-01-31', DATE '2026-01-31',  5),
    (19, 'premium', DATE '2025-11-01',  9500.00, DATE '2026-01-31', DATE '2026-01-31',  5),
    (20, 'student', DATE '2026-03-01',  4000.00, NULL,              NULL,              0);

-- Booked balances already include these withdrawals.
INSERT INTO withdrawals (id, time_deposit_id, amount, date) VALUES
    (4, 18, 1000.00, DATE '2026-02-28'),
    (5, 18,  500.00, DATE '2026-03-01'),
    (6, 19, 1500.00, DATE '2026-03-18'),
    (7, 19, 1000.00, DATE '2026-04-04');
