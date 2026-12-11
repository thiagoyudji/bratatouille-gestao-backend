-- PR-B: stock lots with real purchase prices (oldest first), lot consumptions,
-- monthly overhead allocation on productions, and the partner-purchase
-- reimbursement model (pending -> reimbursed | converted into a split).
-- Neutral migration: no applied migration is touched and no data is deleted.

CREATE TABLE stock_lots (
    id BIGSERIAL PRIMARY KEY,
    item_id BIGINT NOT NULL,
    purchase_item_id BIGINT,
    production_id BIGINT,
    origin VARCHAR(30) NOT NULL,
    lot_date DATE NOT NULL,
    initial_quantity NUMERIC(19, 3) NOT NULL,
    remaining_quantity NUMERIC(19, 3) NOT NULL,
    unit_price NUMERIC(19, 6) NOT NULL,
    created_at TIMESTAMP(6),
    CONSTRAINT fk_stock_lots_item FOREIGN KEY (item_id) REFERENCES items (id),
    CONSTRAINT fk_stock_lots_purchase_item FOREIGN KEY (purchase_item_id) REFERENCES purchase_items (id),
    CONSTRAINT fk_stock_lots_production FOREIGN KEY (production_id) REFERENCES productions (id),
    CONSTRAINT ck_stock_lots_origin CHECK (origin IN ('PURCHASE', 'ZERO_COST', 'PRODUCTION', 'OPENING')),
    CONSTRAINT ck_stock_lots_quantities CHECK (initial_quantity > 0 AND remaining_quantity >= 0 AND remaining_quantity <= initial_quantity),
    CONSTRAINT ck_stock_lots_unit_price CHECK (unit_price >= 0)
);

CREATE TABLE stock_lot_consumptions (
    id BIGSERIAL PRIMARY KEY,
    stock_lot_id BIGINT NOT NULL,
    source_type VARCHAR(30) NOT NULL,
    source_id BIGINT,
    production_item_id BIGINT,
    quantity NUMERIC(19, 3) NOT NULL,
    unit_price NUMERIC(19, 6) NOT NULL,
    total_value NUMERIC(19, 2) NOT NULL,
    created_at TIMESTAMP(6),
    CONSTRAINT fk_stock_lot_consumptions_lot FOREIGN KEY (stock_lot_id) REFERENCES stock_lots (id),
    CONSTRAINT fk_stock_lot_consumptions_production_item FOREIGN KEY (production_item_id) REFERENCES production_items (id),
    CONSTRAINT ck_stock_lot_consumptions_source CHECK (source_type IN ('PRODUCTION', 'SALE', 'OPERATIONAL_LOSS', 'MANUAL_ADJUSTMENT')),
    CONSTRAINT ck_stock_lot_consumptions_quantity CHECK (quantity > 0),
    CONSTRAINT ck_stock_lot_consumptions_values CHECK (unit_price >= 0 AND total_value >= 0)
);

-- Monthly overhead (general costs) allocated to each production at closing.
ALTER TABLE productions
    ADD COLUMN allocated_overhead_cost NUMERIC(19, 2);

-- A production item whose consumed quantity was not fully covered by lots is
-- flagged instead of silently costing the uncovered part as zero.
ALTER TABLE production_items
    ADD COLUMN cost_incomplete BOOLEAN NOT NULL DEFAULT FALSE;

-- Reimbursement model for purchases paid by a partner.
ALTER TABLE purchases
    ADD COLUMN reimbursement_status VARCHAR(30);

ALTER TABLE purchases
    ADD COLUMN converted_at TIMESTAMP(6);

ALTER TABLE purchases
    ADD COLUMN converted_by_partner_id BIGINT;

ALTER TABLE purchases
    ADD CONSTRAINT fk_purchases_converted_by_partner
        FOREIGN KEY (converted_by_partner_id) REFERENCES partners (id);

ALTER TABLE purchases
    ADD CONSTRAINT ck_purchases_reimbursement_status CHECK (
        reimbursement_status IS NULL
        OR reimbursement_status IN ('PENDING', 'REIMBURSED', 'CONVERTED_TO_SPLIT')
    );

CREATE TABLE purchase_reimbursements (
    id BIGSERIAL PRIMARY KEY,
    purchase_id BIGINT NOT NULL,
    reimbursement_date DATE NOT NULL,
    amount NUMERIC(19, 2) NOT NULL,
    created_at TIMESTAMP(6),
    CONSTRAINT fk_purchase_reimbursements_purchase
        FOREIGN KEY (purchase_id) REFERENCES purchases (id) ON DELETE CASCADE,
    CONSTRAINT ck_purchase_reimbursements_amount CHECK (amount > 0)
);

-- Neutral backfill 1: opening lot per item that currently has stock.
-- The unit price is the OLD average cost (all purchase/production history),
-- exactly what CostService calculated before PR-B, so no number changes on
-- day one; behaviour changes from here on. The lot is dated with the oldest
-- purchase of the item so it is consumed first, as the oldest stock it is.
INSERT INTO stock_lots (item_id, purchase_item_id, production_id, origin, lot_date, initial_quantity, remaining_quantity, unit_price, created_at)
SELECT
    s.item_id,
    NULL,
    NULL,
    'OPENING',
    COALESCE(
        (SELECT MIN(p.purchase_date) FROM purchases p
           JOIN purchase_items pi ON pi.purchase_id = p.id
          WHERE pi.item_id = s.item_id),
        CURRENT_DATE
    ),
    s.quantity,
    s.quantity,
    CASE
        WHEN i.type = 'FINISHED_PRODUCT' THEN
            CASE
                WHEN (COALESCE((SELECT SUM(pr.produced_quantity) FROM productions pr
                                  JOIN recipes r ON r.id = pr.recipe_id
                                 WHERE r.output_item_id = s.item_id), 0)
                      + COALESCE((SELECT SUM(z.quantity) FROM zero_cost_entry z WHERE z.item_id = s.item_id), 0)) = 0
                THEN 0
                ELSE COALESCE((SELECT SUM(pr.total_cost) FROM productions pr
                                 JOIN recipes r ON r.id = pr.recipe_id
                                WHERE r.output_item_id = s.item_id), 0)
                     / (COALESCE((SELECT SUM(pr.produced_quantity) FROM productions pr
                                    JOIN recipes r ON r.id = pr.recipe_id
                                   WHERE r.output_item_id = s.item_id), 0)
                        + COALESCE((SELECT SUM(z.quantity) FROM zero_cost_entry z WHERE z.item_id = s.item_id), 0))
            END
        ELSE
            CASE
                WHEN (COALESCE((SELECT SUM(pi.quantity) FROM purchase_items pi WHERE pi.item_id = s.item_id), 0)
                      + COALESCE((SELECT SUM(z.quantity) FROM zero_cost_entry z WHERE z.item_id = s.item_id), 0)) = 0
                THEN 0
                ELSE COALESCE((SELECT SUM(pi.total_value) FROM purchase_items pi WHERE pi.item_id = s.item_id), 0)
                     / (COALESCE((SELECT SUM(pi.quantity) FROM purchase_items pi WHERE pi.item_id = s.item_id), 0)
                        + COALESCE((SELECT SUM(z.quantity) FROM zero_cost_entry z WHERE z.item_id = s.item_id), 0))
            END
    END,
    CURRENT_TIMESTAMP
FROM stocks s
JOIN items i ON i.id = s.item_id
WHERE s.quantity > 0;

-- Neutral backfill 2: historical partner purchases.
-- With splits recorded, the split already happened (settlement as today);
-- without splits, the company still owes the partner: pending reimbursement.
UPDATE purchases
SET reimbursement_status = 'CONVERTED_TO_SPLIT'
WHERE payer_type = 'PARTNER'
  AND EXISTS (SELECT 1 FROM purchase_splits ps WHERE ps.purchase_id = purchases.id);

UPDATE purchases
SET reimbursement_status = 'PENDING'
WHERE payer_type = 'PARTNER'
  AND reimbursement_status IS NULL;
