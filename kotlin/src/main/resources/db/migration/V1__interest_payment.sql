CREATE TABLE time_deposits (
    id integer PRIMARY KEY,
    plan_type text NOT NULL,
    opened_date date NOT NULL,
    last_interest_applied_date date,
    balance numeric(15, 2) NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    last_interest_evaluated_period date
);

CREATE TABLE withdrawals (
    id integer PRIMARY KEY,
    time_deposit_id integer NOT NULL REFERENCES time_deposits (id),
    amount numeric(15, 2) NOT NULL CHECK (amount > 0),
    date date NOT NULL
);

CREATE TABLE interest_payment_jobs (
    id uuid PRIMARY KEY,
    requested_reference_date date NOT NULL,
    cutoff_date date,
    status text NOT NULL CHECK (status IN ('PENDING', 'PROCESSING', 'COMPLETED', 'COMPLETED_WITH_FAILURES', 'FAILED')),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    completed_at timestamptz,
    scope_max_deposit_id integer
);

CREATE TABLE interest_payment_claims (
    time_deposit_id integer PRIMARY KEY REFERENCES time_deposits (id),
    job_id uuid NOT NULL REFERENCES interest_payment_jobs (id),
    interest_period date NOT NULL,
    status text NOT NULL CHECK (status IN ('CLAIMED', 'RETRY_PENDING', 'FAILED')),
    claim_token uuid NOT NULL UNIQUE,
    claimed_by text NOT NULL,
    lease_until timestamptz NOT NULL,
    attempts integer NOT NULL CHECK (attempts >= 0),
    previous_attempts bigint NOT NULL DEFAULT 0,
    next_attempt_at timestamptz,
    last_error text
);

CREATE INDEX idx_deposits_evaluation
    ON time_deposits ((COALESCE(last_interest_evaluated_period, DATE '-infinity')), id);
CREATE INDEX idx_withdrawals_deposit_date ON withdrawals (time_deposit_id, date);
CREATE INDEX idx_claims_retry ON interest_payment_claims (status, next_attempt_at, time_deposit_id);
CREATE INDEX idx_claims_expiry ON interest_payment_claims (lease_until) WHERE status = 'CLAIMED';
CREATE INDEX idx_claims_job ON interest_payment_claims (job_id, status);
CREATE UNIQUE INDEX uq_jobs_cutoff ON interest_payment_jobs (cutoff_date) NULLS NOT DISTINCT;
CREATE INDEX idx_jobs_pending ON interest_payment_jobs (created_at, id) WHERE status = 'PENDING';
CREATE UNIQUE INDEX uq_jobs_single_active ON interest_payment_jobs ((1)) WHERE status = 'PROCESSING';
