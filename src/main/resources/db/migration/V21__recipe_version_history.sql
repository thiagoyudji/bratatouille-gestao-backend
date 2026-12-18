-- Recipe version history (Thiago's verdict P2, idea round 2026-12-17):
-- every recipe create/update records an immutable snapshot of the full
-- card (name, output item, yield and items) so it is always possible to
-- tell which ficha was in force when a production ran. Refinement of the
-- recipes is a continuous loop, and today an update overwrites the card
-- with no trace of the previous version.
-- Numbering note (FINAL claims map, checked against live master at
-- push time): master is at V1-V14; V15 = PR #78 (production date);
-- V16 = PR #80 (company operational cost); V17 = sellable-image PR;
-- V18+V19 = customer-order PR; V20 = tasting-pots PR (earmark). So
-- this migration is V21, the next free number. If the merge order
-- changes the map, renumber at merge time.
-- Neutral migration: no applied migration is touched and no data is
-- deleted. Existing recipes are backfilled as version 1 from their
-- current card (see the end of this file).

CREATE TABLE recipe_versions (
    id BIGSERIAL PRIMARY KEY,
    recipe_id BIGINT NOT NULL,
    version_number INTEGER NOT NULL,
    name VARCHAR(255) NOT NULL,
    output_item_id BIGINT NOT NULL,
    output_item_name VARCHAR(255),
    yield_quantity NUMERIC(19, 3),
    changed_by VARCHAR(255),
    created_at TIMESTAMP(6),
    CONSTRAINT uk_recipe_versions_recipe_version
        UNIQUE (recipe_id, version_number),
    CONSTRAINT fk_recipe_versions_recipe
        FOREIGN KEY (recipe_id) REFERENCES recipes (id) ON DELETE CASCADE,
    CONSTRAINT fk_recipe_versions_output_item
        FOREIGN KEY (output_item_id) REFERENCES items (id)
);

CREATE TABLE recipe_version_items (
    id BIGSERIAL PRIMARY KEY,
    recipe_version_id BIGINT NOT NULL,
    item_id BIGINT NOT NULL,
    item_name VARCHAR(255),
    item_type VARCHAR(255) NOT NULL,
    unit VARCHAR(255) NOT NULL,
    quantity NUMERIC(19, 3) NOT NULL,
    CONSTRAINT uk_recipe_version_items_version_item
        UNIQUE (recipe_version_id, item_id),
    CONSTRAINT fk_recipe_version_items_version
        FOREIGN KEY (recipe_version_id) REFERENCES recipe_versions (id) ON DELETE CASCADE,
    CONSTRAINT fk_recipe_version_items_item
        FOREIGN KEY (item_id) REFERENCES items (id),
    CONSTRAINT ck_recipe_version_items_quantity CHECK (quantity > 0)
);

-- Backfill: every recipe that already exists becomes version 1 with the
-- card exactly as it stands today, so the history endpoint always returns
-- at least one version and the current (pre-refinement) cards are
-- preserved before any future edit can overwrite them. changed_by stays
-- NULL: who saved those cards is not known.
INSERT INTO recipe_versions (
    recipe_id, version_number, name, output_item_id, output_item_name,
    yield_quantity, changed_by, created_at
)
SELECT
    r.id,
    1,
    r.name,
    r.output_item_id,
    oi.name,
    r.yield_quantity,
    NULL,
    COALESCE(r.created_at, CURRENT_TIMESTAMP)
FROM recipes r
JOIN items oi ON oi.id = r.output_item_id;

INSERT INTO recipe_version_items (
    recipe_version_id, item_id, item_name, item_type, unit, quantity
)
SELECT
    v.id,
    ri.item_id,
    i.name,
    i.type,
    i.base_unit,
    ri.quantity
FROM recipe_versions v
JOIN recipe_items ri ON ri.recipe_id = v.recipe_id
JOIN items i ON i.id = ri.item_id
WHERE v.version_number = 1;
