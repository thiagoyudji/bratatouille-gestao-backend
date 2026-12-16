-- Conta da Empresa backfill: movements for the company-paid events already
-- recorded before the account existed, so the statement is consistent from
-- day one. Generic rules (no hard-coded rows):
--   * a purchase paid by the company (payer_type = BRATATOUILLE) left the
--     company cash on the purchase date;
--   * every registered reimbursement is company cash paid back to a partner
--     on the reimbursement date;
--   * an operational cost paid by the company (paid_by_partner_id IS NULL)
--     left the company cash on the cost date — in the current model every
--     operational cost has a partner payer, so this yields no rows today;
--   * a sale whose payment is APPROVED entered the company cash on the
--     payment date (paid_at, falling back to the sale date).
-- The running balance is computed in business order (date, source, id) in
-- the same statement, so balance_after is consistent with the ledger.

INSERT INTO company_account_movements (
    account_id, movement_date, direction, origin, amount,
    reference_type, reference_id, description, balance_after, created_at
)
SELECT
    1,
    movement_date,
    direction,
    origin,
    amount,
    reference_type,
    reference_id,
    description,
    SUM(signed_amount) OVER (
        ORDER BY movement_date, seq, reference_id
        ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
    ),
    CURRENT_TIMESTAMP
FROM (
    SELECT
        p.purchase_date AS movement_date,
        'EXIT' AS direction,
        'COMPANY_PURCHASE' AS origin,
        p.total_amount AS amount,
        -p.total_amount AS signed_amount,
        'PURCHASE' AS reference_type,
        p.id AS reference_id,
        'Purchase - ' || p.supplier AS description,
        1 AS seq
    FROM purchases p
    WHERE p.payer_type = 'BRATATOUILLE'

    UNION ALL

    SELECT
        r.reimbursement_date,
        'EXIT',
        'PARTNER_REIMBURSEMENT',
        r.amount,
        -r.amount,
        'PURCHASE',
        r.purchase_id,
        'Reimbursement - ' || p.supplier,
        2
    FROM purchase_reimbursements r
    JOIN purchases p ON p.id = r.purchase_id

    UNION ALL

    SELECT
        oc.cost_date,
        'EXIT',
        'COMPANY_OPERATIONAL_COST',
        oc.amount,
        -oc.amount,
        'OPERATIONAL_COST',
        oc.id,
        COALESCE(oc.description, 'Operational cost'),
        3
    FROM operational_costs oc
    WHERE oc.paid_by_partner_id IS NULL

    UNION ALL

    SELECT
        COALESCE(CAST(so.paid_at AS DATE), so.sale_date),
        'ENTRY',
        'SALE_RECEIVED',
        ROUND(so.total_amount, 2),
        ROUND(so.total_amount, 2),
        'SALES_ORDER',
        so.id,
        'Sale - ' || COALESCE(so.customer_name, ''),
        4
    FROM sales_orders so
    WHERE so.payment_status = 'APPROVED'
) backfill;
