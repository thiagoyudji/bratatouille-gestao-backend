-- PR-QA3 backfill: every finished product that already has both sale prices
-- gets its showcase (sellable_stocks) row, infinite + active, with the item
-- prices copied -- the same state SellableStockService.ensureSellableStock
-- creates for new products. Products without prices stay out (they enter the
-- showcase once they gain prices). NOT EXISTS keeps the migration from
-- duplicating rows that already exist (uk_sellable_stock_item also guards it).
INSERT INTO sellable_stocks (item_id, infinite, active, price_pf, price_pj)
SELECT i.id, TRUE, TRUE, i.price_pf, i.price_pj
FROM items i
WHERE i.type = 'FINISHED_PRODUCT'
  AND i.price_pf IS NOT NULL
  AND i.price_pj IS NOT NULL
  AND NOT EXISTS (
      SELECT 1 FROM sellable_stocks s WHERE s.item_id = i.id
  );
