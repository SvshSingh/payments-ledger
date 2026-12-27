-- Money is a whole number of minor units (pence, paise), so nothing is ever rounded.
-- Text columns are NVARCHAR because the JDBC driver sends text as NVARCHAR: a VARCHAR column would be converted
-- row by row, which turns an index seek into a scan and locks accounts that have nothing to do with the payment.
CREATE TABLE account (
    id       BIGINT IDENTITY PRIMARY KEY,
    number   NVARCHAR(34) COLLATE Latin1_General_BIN2 NOT NULL CONSTRAINT uq_account_number UNIQUE,
    owner    NVARCHAR(64) COLLATE Latin1_General_BIN2 NOT NULL,
    kind     NVARCHAR(10) NOT NULL CHECK (kind IN ('CUSTOMER', 'SETTLEMENT')),
    currency NCHAR(3)     NOT NULL,
    balance  BIGINT       NOT NULL DEFAULT 0,
    -- A settlement account mirrors money held at another bank, so it can be negative. A customer's cannot.
    CONSTRAINT ck_no_overdraft CHECK (kind = 'SETTLEMENT' OR balance >= 0)
);

CREATE TABLE payment (
    id              UNIQUEIDENTIFIER NOT NULL PRIMARY KEY NONCLUSTERED,
    submitted_by    NVARCHAR(64) COLLATE Latin1_General_BIN2 NOT NULL,
    idempotency_key NVARCHAR(64) COLLATE Latin1_General_BIN2 NOT NULL,
    from_account    BIGINT NOT NULL REFERENCES account (id),
    to_account      BIGINT NOT NULL REFERENCES account (id),
    amount          BIGINT NOT NULL CHECK (amount > 0),
    currency        NCHAR(3) NOT NULL,
    reference       NVARCHAR(140) NOT NULL,
    created_at      DATETIME2 NOT NULL DEFAULT SYSUTCDATETIME(),
    CONSTRAINT uq_payment_key UNIQUE (submitted_by, idempotency_key),
    CHECK (from_account <> to_account)
);
CREATE CLUSTERED INDEX ix_payment_created ON payment (created_at);

-- Two rows per payment that add up to zero. Rows are only ever added.
CREATE TABLE ledger_entry (
    id         BIGINT IDENTITY PRIMARY KEY,
    payment_id UNIQUEIDENTIFIER NOT NULL REFERENCES payment (id),
    account_id BIGINT NOT NULL REFERENCES account (id),
    amount     BIGINT NOT NULL,
    CONSTRAINT uq_entry UNIQUE (payment_id, account_id)
);
CREATE INDEX ix_entry_account ON ledger_entry (account_id, id) INCLUDE (amount, payment_id);
