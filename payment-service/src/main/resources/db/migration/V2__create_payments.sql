CREATE TABLE payments (
    id VARCHAR(64) PRIMARY KEY,
    merchant_id VARCHAR(100) NOT NULL,
    amount_minor_units BIGINT NOT NULL,
    currency VARCHAR(3) NOT NULL,
    status VARCHAR(20) NOT NULL
);
