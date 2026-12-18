-- V20 — final migration-number map (checked against live master V1–V14 and
-- the open PRs): V15 = PR #78 (production date), V16 = PR #80 (company
-- operational cost), V17 = sellable-stock product image, V18 + V19 =
-- customer-order endpoint PR. This feature takes V20.
-- Tasting pots (potes de degustação, Thiago 2026-12-17): when a production
-- yields a little extra, the remainder becomes an extra pot used to let a
-- prospective customer taste the product. Those pots carry NO sale value:
-- they never enter sellable stock, the public catalog or any money flow —
-- this table only tracks where each pot went and whether it converted
-- into a customer.
-- One row per destination: a production starts with a single row holding
-- the launched total; distributing part of it to another destination
-- creates a new row and shrinks the source row, so the sum of the rows of
-- a production always equals the launched total.
-- Known v1 simplification (kitchen practice): a tasting pot does NOT
-- consume packaging (jar/label) stock.
CREATE TABLE tasting_pots (
    id BIGSERIAL PRIMARY KEY,
    production_id BIGINT NOT NULL REFERENCES productions (id),
    quantity INTEGER NOT NULL,
    destination VARCHAR(255),
    status VARCHAR(20) NOT NULL DEFAULT 'AGUARDANDO',
    note TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_tasting_pots_quantity CHECK (quantity > 0),
    CONSTRAINT ck_tasting_pots_status CHECK (status IN ('AGUARDANDO', 'CONVERTEU', 'NAO_CONVERTEU'))
);

CREATE INDEX idx_tasting_pots_production ON tasting_pots (production_id);
