ALTER TABLE ledger_transactions ADD COLUMN merchant_id VARCHAR(100) NOT NULL;
ALTER TABLE ledger_transactions ADD COLUMN settled_at TIMESTAMP NULL;

CREATE INDEX idx_ledger_transactions_unsettled_merchant ON ledger_transactions (merchant_id) WHERE settled_at IS NULL;

CREATE TABLE settlements (
    id VARCHAR(64) PRIMARY KEY,
    merchant_id VARCHAR(100) NOT NULL,
    amount_minor_units BIGINT NOT NULL,
    currency VARCHAR(3) NOT NULL,
    status VARCHAR(20) NOT NULL,
    payout_reference VARCHAR(100) NULL,
    failure_reason VARCHAR(500) NULL,
    period_end TIMESTAMP NOT NULL,
    created_at TIMESTAMP NOT NULL
);

CREATE INDEX idx_settlements_merchant_id ON settlements (merchant_id);
