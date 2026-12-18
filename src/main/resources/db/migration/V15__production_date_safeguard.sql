-- V15: production_date becomes a client-suppliable fact of the production.
--
-- The column has existed since V1 (DATE NOT NULL) and the entity/response
-- already carry it; until now the create flow always stamped it with the
-- launch day (LocalDate.now()), so a production launched after the fact
-- landed on the wrong day/month. The create request now accepts an
-- explicit productionDate.
--
-- This migration is a safeguard for that contract change: on any database
-- that somehow lacks the column it is added and backfilled from the
-- creation timestamp; where the column already exists (every known
-- environment) the statements below are no-ops.
ALTER TABLE productions ADD COLUMN IF NOT EXISTS production_date DATE;

UPDATE productions
SET production_date = CAST(created_at AS DATE)
WHERE production_date IS NULL;

ALTER TABLE productions ALTER COLUMN production_date SET NOT NULL;
