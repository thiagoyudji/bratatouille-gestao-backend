-- Conta da Empresa (Thiago's decision, 2026-12-16): the company has its own
-- cash account and is the default payer. Partner splits and reimbursements
-- are the secondary mechanisms. The account is a persisted, append-only
-- movements ledger on a cash basis (regime de caixa); the balance is always
-- derived from the movements, never stored as an editable field.
-- Neutral migration: no applied migration is touched and no data is deleted.

CREATE TABLE company_accounts (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(120) NOT NULL,
    created_at TIMESTAMP(6)
);

CREATE TABLE company_account_movements (
    id BIGSERIAL PRIMARY KEY,
    account_id BIGINT NOT NULL,
    movement_date DATE NOT NULL,
    direction VARCHAR(10) NOT NULL,
    origin VARCHAR(30) NOT NULL,
    amount NUMERIC(19, 2) NOT NULL,
    reference_type VARCHAR(30),
    reference_id BIGINT,
    description VARCHAR(500) NOT NULL,
    balance_after NUMERIC(19, 2) NOT NULL,
    created_at TIMESTAMP(6),
    CONSTRAINT fk_company_account_movements_account
        FOREIGN KEY (account_id) REFERENCES company_accounts (id),
    CONSTRAINT ck_company_account_movements_direction
        CHECK (direction IN ('ENTRY', 'EXIT')),
    CONSTRAINT ck_company_account_movements_origin
        CHECK (origin IN ('OPENING_BALANCE', 'COMPANY_PURCHASE', 'PARTNER_REIMBURSEMENT',
                          'COMPANY_OPERATIONAL_COST', 'SALE_RECEIVED', 'MANUAL_ADJUSTMENT')),
    CONSTRAINT ck_company_account_movements_amount CHECK (amount > 0)
);

CREATE INDEX idx_company_account_movements_date
    ON company_account_movements (movement_date, id);

-- The single company account. The table is new and empty, so the generated
-- id is 1 in both PostgreSQL and H2; CompanyAccount.SINGLE_ACCOUNT_ID points
-- at this row.
INSERT INTO company_accounts (name, created_at)
VALUES ('Bratatouille', CURRENT_TIMESTAMP);
