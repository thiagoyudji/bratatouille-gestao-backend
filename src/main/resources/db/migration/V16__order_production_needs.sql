-- Production-need approval for sales orders (Thiago's seam ruling, 2026-12-17):
-- when a site order exceeds the real stock, the missing part becomes a
-- production need. This table records ONLY the partner unlock of that
-- production (who/when) and the purchase-draft generation mark. The split
-- itself lives on the sales order items (fulfilled/missing quantities).
CREATE TABLE order_production_needs (
    id BIGSERIAL PRIMARY KEY,
    sales_order_id BIGINT NOT NULL UNIQUE REFERENCES sales_orders (id),
    status VARCHAR(30) NOT NULL,
    approved_by VARCHAR(255),
    approved_at TIMESTAMP,
    purchase_generated_by VARCHAR(255),
    purchase_generated_at TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP,
    CONSTRAINT ck_order_production_needs_status
        CHECK (status IN ('APPROVED', 'PURCHASE_GENERATED'))
);
