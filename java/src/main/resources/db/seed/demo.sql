INSERT INTO "timeDeposits" (id, "planType", "openedDate", "lastInterestAppliedDate", balance)
VALUES
    (1, 'basic', DATE '2024-01-15', NULL, 17.89),
    (2, 'student', CURRENT_DATE - 60, CURRENT_DATE - 30, 1200.00),
    (3, 'premium', CURRENT_DATE - 90, NULL, 2400.00)
ON CONFLICT (id) DO NOTHING;

INSERT INTO withdrawals (id, "timeDepositId", amount, "date")
VALUES
    (1, 2, 30.00, CURRENT_DATE - 40),
    (2, 2, 20.00, CURRENT_DATE - 35),
    (3, 3, 100.00, CURRENT_DATE - 50)
ON CONFLICT (id) DO NOTHING;
