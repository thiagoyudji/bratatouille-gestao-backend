-- Dynamic production simulation (Thiago, 2026-12-11): each item can carry
-- its registered yield — the usable fraction of what is bought, after
-- cleaning/peeling (0.8 means 2 of every 10 bought units are lost).
-- Planning grosses the purchase need up by this yield. Null means 100%
-- (no loss), which preserves the behavior of every existing item.
ALTER TABLE items ADD COLUMN yield_percentage NUMERIC(19, 6);

ALTER TABLE items ADD CONSTRAINT ck_items_yield_percentage
    CHECK (yield_percentage IS NULL OR (yield_percentage > 0 AND yield_percentage <= 1));
