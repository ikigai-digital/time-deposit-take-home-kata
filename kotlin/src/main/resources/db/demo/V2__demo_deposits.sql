-- Booked balances already reflect the recorded withdrawals.
INSERT INTO time_deposits (id, plan_type, opened_date, balance) VALUES
    (1, 'basic',   DATE '2025-01-01', 8500.00),
    (2, 'student', DATE '2025-12-01', 6000.00),
    (3, 'premium', DATE '2025-12-10', 12000.00);

INSERT INTO withdrawals (id, time_deposit_id, amount, date) VALUES
    (1, 1, 1000.00, DATE '2026-02-15'),
    (2, 1, 2000.00, DATE '2026-03-10'),
    (3, 1,  500.00, DATE '2026-04-12');
