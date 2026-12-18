-- Product image lives on the sellable (fake) stock: it is the visual,
-- sales-facing layer consumed by the public catalog. The real stock (items)
-- stays imageless on purpose. One main photo plus an optional second
-- angle/hover photo, both stored as URL references (no file storage here),
-- and an alt text for accessibility/SEO on the store.
ALTER TABLE sellable_stocks ADD COLUMN image_url VARCHAR(2048);
ALTER TABLE sellable_stocks ADD COLUMN image_url_secondary VARCHAR(2048);
ALTER TABLE sellable_stocks ADD COLUMN image_alt VARCHAR(255);
