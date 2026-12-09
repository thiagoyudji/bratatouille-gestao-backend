-- Sales orders are created against the sellable (fake) stock and only touch the
-- real stock when approved. Existing orders predate the approval flow, so they
-- start as PENDING_APPROVAL with zero fulfilled/missing quantities.
ALTER TABLE sales_orders ADD COLUMN fulfillment_status VARCHAR(30) NOT NULL DEFAULT 'PENDING_APPROVAL';
ALTER TABLE sales_orders ADD COLUMN approved_at TIMESTAMP(6);

ALTER TABLE sales_orders ADD CONSTRAINT ck_sales_orders_fulfillment_status
    CHECK (fulfillment_status IN ('PENDING_APPROVAL', 'FULFILLED', 'PENDING_PRODUCTION'));

ALTER TABLE sales_order_items ADD COLUMN fulfilled_quantity NUMERIC(19, 3) NOT NULL DEFAULT 0;
ALTER TABLE sales_order_items ADD COLUMN missing_quantity NUMERIC(19, 3) NOT NULL DEFAULT 0;

ALTER TABLE sales_order_items ADD CONSTRAINT ck_sales_order_items_fulfillment_quantities
    CHECK (fulfilled_quantity >= 0 AND missing_quantity >= 0);
