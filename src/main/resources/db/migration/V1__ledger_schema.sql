-- =============================================================================
-- V1 — `ledger` schema for transaction-service.
--
-- This service owns the record of money-movement (database-per-service). It never
-- stores balances (account-service owns those); it stores the SAGA outcome of each
-- transfer plus a balanced double-entry ledger.
-- =============================================================================

CREATE SCHEMA IF NOT EXISTS ledger;

-- -----------------------------------------------------------------------------
-- transactions: one row per Transfer saga.
--  * reference is the human/idempotency key. It is also the idempotency key we
--    forward to account-service Debit/Credit so a retry never double-applies.
--  * status walks: (created) -> REJECTED | FAILED | COMPLETED.
-- -----------------------------------------------------------------------------
CREATE TABLE ledger.transactions (
    id              UUID            PRIMARY KEY,
    reference       VARCHAR(64)     NOT NULL UNIQUE,        -- idempotency key
    from_account_id VARCHAR(64)     NOT NULL,
    to_account_id   VARCHAR(64)     NOT NULL,
    amount          NUMERIC(19, 4)  NOT NULL CHECK (amount > 0),
    currency        VARCHAR(3)      NOT NULL,
    status          VARCHAR(16)     NOT NULL,               -- REJECTED | FAILED | COMPLETED
    fraud_score     DOUBLE PRECISION,
    reason          VARCHAR(255),
    initiated_by    VARCHAR(64),                            -- user id from X-User-Id
    created_at      TIMESTAMPTZ     NOT NULL DEFAULT now()
);

-- Reads by reference (GetTransaction) and "my account history" both want indexes.
CREATE INDEX idx_transactions_from_account ON ledger.transactions (from_account_id);
CREATE INDEX idx_transactions_to_account   ON ledger.transactions (to_account_id);

-- -----------------------------------------------------------------------------
-- ledger_entries: double-entry legs. Each COMPLETED transfer writes exactly two
-- rows that net to zero: a DEBIT on the source and a CREDIT on the destination.
-- Storing both legs makes the ledger self-balancing and auditable.
-- -----------------------------------------------------------------------------
CREATE TABLE ledger.ledger_entries (
    id              UUID            PRIMARY KEY,
    transaction_id  UUID            NOT NULL REFERENCES ledger.transactions (id),
    account_id      VARCHAR(64)     NOT NULL,
    direction       VARCHAR(6)      NOT NULL CHECK (direction IN ('DEBIT', 'CREDIT')),
    amount          NUMERIC(19, 4)  NOT NULL CHECK (amount > 0),
    currency        VARCHAR(3)      NOT NULL,
    created_at      TIMESTAMPTZ     NOT NULL DEFAULT now()
);

CREATE INDEX idx_ledger_entries_account     ON ledger.ledger_entries (account_id);
CREATE INDEX idx_ledger_entries_transaction ON ledger.ledger_entries (transaction_id);
