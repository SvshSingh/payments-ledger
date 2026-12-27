CREATE TABLE bank_line (
    business_date DATE NOT NULL,
    line_no       INT  NOT NULL,
    payment_id    UNIQUEIDENTIFIER NULL, -- NULL when the line could not be read
    amount        BIGINT NULL,
    currency      NCHAR(3) NULL,
    raw           NVARCHAR(200) NOT NULL,
    PRIMARY KEY (business_date, line_no)
);

CREATE TABLE mismatch (
    id            BIGINT IDENTITY PRIMARY KEY,
    business_date DATE NOT NULL,
    kind          NVARCHAR(20)  NOT NULL,
    detail        NVARCHAR(300) NOT NULL,
    status        NVARCHAR(10)  NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'RESOLVED')),
    note          NVARCHAR(500) NULL,
    resolved_by   NVARCHAR(64)  NULL,
    resolved_at   DATETIME2     NULL
);
CREATE INDEX ix_mismatch_date ON mismatch (business_date, status);
