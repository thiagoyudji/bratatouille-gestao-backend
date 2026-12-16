-- Purchase notes are free-form text (invoice references, divergence notes,
-- payment details). VARCHAR(255) from the baseline made any longer note fail
-- the insert with a 500 (SQLState 22001). Widen the column to TEXT.
ALTER TABLE purchases ALTER COLUMN note SET DATA TYPE TEXT;
