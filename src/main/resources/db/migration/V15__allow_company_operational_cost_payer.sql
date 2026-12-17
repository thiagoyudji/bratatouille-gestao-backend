-- Conta da Empresa: an operational cost can be paid by the company itself,
-- represented by a NULL paid_by_partner_id — the same convention the company
-- account hook already expects (OperationalCostService only posts the cash
-- out when getPaidBy() is null) and the mirror of the purchases rule in V6.
-- A company-paid cost has no partner splits; the money leaves the company
-- account (CompanyAccountService.recordCompanyOperationalCost).
ALTER TABLE operational_costs
    ALTER COLUMN paid_by_partner_id DROP NOT NULL;
