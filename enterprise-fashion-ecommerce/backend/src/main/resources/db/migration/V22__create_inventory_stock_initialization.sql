CREATE SCHEMA inventory;

-- The on-hand fact is the attributable initialization record.
CREATE TABLE inventory.stock_initialization (
    variant_reference TEXT COLLATE "C" NOT NULL CHECK (variant_reference ~ '^[A-Za-z0-9_-]{1,128}$'),
    location_reference TEXT COLLATE "C" NOT NULL CHECK (location_reference ~ '^[A-Za-z0-9_-]{1,128}$'),
    product_reference TEXT COLLATE "C" NOT NULL CHECK (product_reference ~ '^[A-Za-z0-9_-]{1,128}$'),
    quantity BIGINT NOT NULL CHECK (quantity >= 0),
    operation_id UUID NOT NULL UNIQUE,
    correlation TEXT NOT NULL CHECK (correlation ~ '^[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$'),
    product_lifecycle TEXT NOT NULL CHECK (product_lifecycle IN ('DRAFT', 'PUBLISHED')),
    product_revision TEXT NOT NULL CHECK (btrim(product_revision) <> ''),
    location_evidence TEXT NOT NULL CHECK (location_evidence ~ '^[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$'),
    actor UUID NOT NULL,
    assignment_reference TEXT NOT NULL CHECK (assignment_reference ~ '^[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$'),
    assurance_reference TEXT NOT NULL CHECK (assurance_reference ~ '^[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$'),
    decision_reference TEXT NOT NULL CHECK (decision_reference ~ '^[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$'),
    independent_approval_required BOOLEAN NOT NULL,
    approver UUID CHECK (approver <> actor),
    approval_reference TEXT CHECK (approval_reference ~ '^[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$'),
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (variant_reference, location_reference),
    CHECK (independent_approval_required = (approver IS NOT NULL)),
    CHECK (independent_approval_required = (approval_reference IS NOT NULL))
);

CREATE FUNCTION inventory.preserve_stock_initialization() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Inventory initialization history is immutable' USING ERRCODE = '23514';
END;
$$;
CREATE TRIGGER stock_initialization_immutable BEFORE UPDATE OR DELETE ON inventory.stock_initialization
    FOR EACH ROW EXECUTE FUNCTION inventory.preserve_stock_initialization();
CREATE TRIGGER stock_initialization_no_truncate BEFORE TRUNCATE ON inventory.stock_initialization
    FOR EACH STATEMENT EXECUTE FUNCTION inventory.preserve_stock_initialization();
