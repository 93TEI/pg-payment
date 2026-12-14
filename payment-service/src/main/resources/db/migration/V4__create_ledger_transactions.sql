CREATE TABLE ledger_transactions (
    id BIGSERIAL PRIMARY KEY,
    payment_id VARCHAR(64) NOT NULL,
    type VARCHAR(20) NOT NULL,
    entries TEXT NOT NULL,
    recorded_at TIMESTAMP NOT NULL
);

CREATE INDEX idx_ledger_transactions_payment_id_type ON ledger_transactions (payment_id, type);
