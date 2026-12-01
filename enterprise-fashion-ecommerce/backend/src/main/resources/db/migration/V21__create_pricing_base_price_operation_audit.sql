-- Controlled committed-operation provenance. Legacy V8 revisions remain unproven.
-- The database stamps revision inserts. Historical rows retain NULL and the V8
-- immutability trigger prevents changing a committed row's transaction identity.
ALTER TABLE pricing.base_price_revision ADD COLUMN insertion_transaction xid8;
CREATE FUNCTION pricing.stamp_base_price_revision_transaction() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    NEW.insertion_transaction := pg_current_xact_id();
    RETURN NEW;
END;
$$;
CREATE TRIGGER base_price_revision_transaction BEFORE INSERT ON pricing.base_price_revision
    FOR EACH ROW EXECUTE FUNCTION pricing.stamp_base_price_revision_transaction();

CREATE TABLE pricing.base_price_operation_audit (
    operation_id UUID PRIMARY KEY,
    product_reference TEXT COLLATE "C" NOT NULL,
    variant_reference TEXT COLLATE "C" NOT NULL,
    action TEXT NOT NULL CHECK (action IN ('INITIALIZE', 'REPLACE', 'WITHDRAW')),
    revision TEXT COLLATE "C" NOT NULL CHECK (revision = operation_id::text),
    actor UUID NOT NULL,
    approver UUID CHECK (approver <> actor),
    independent_approval_required BOOLEAN NOT NULL,
    product_lifecycle TEXT NOT NULL CHECK (product_lifecycle IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')),
    product_revision TEXT NOT NULL CHECK (btrim(product_revision) <> ''),
    correlation TEXT NOT NULL CHECK (correlation ~ '^[A-Za-z0-9._-]{1,128}$'),
    decision_reference TEXT NOT NULL CHECK (decision_reference ~ '^[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$'),
    assignment_reference TEXT NOT NULL CHECK (assignment_reference ~ '^[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$'),
    assurance_reference TEXT NOT NULL CHECK (assurance_reference ~ '^[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$'),
    approval_reference TEXT CHECK (approval_reference ~ '^[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$'),
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CHECK (independent_approval_required = (approver IS NOT NULL)),
    CHECK (independent_approval_required = (approval_reference IS NOT NULL)),
    CHECK (product_lifecycle <> 'ARCHIVED' OR action = 'WITHDRAW'),
    FOREIGN KEY (variant_reference, product_reference)
        REFERENCES pricing.base_price_subject(variant_reference, product_reference),
    FOREIGN KEY (variant_reference, revision)
        REFERENCES pricing.base_price_revision(variant_reference, revision)
);

CREATE FUNCTION pricing.validate_base_price_operation_audit() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    NEW.recorded_at := clock_timestamp();
    IF NOT EXISTS (
        SELECT 1 FROM pricing.base_price_revision r
        JOIN pricing.base_price_subject s USING (variant_reference, product_reference)
        WHERE r.variant_reference = NEW.variant_reference
          AND r.product_reference = NEW.product_reference
          AND r.revision = NEW.revision AND s.head_revision = NEW.revision
          AND r.insertion_transaction = pg_current_xact_id()
          AND ((NEW.action = 'INITIALIZE' AND r.kind = 'ASSIGN' AND r.previous_revision IS NULL)
            OR (NEW.action = 'REPLACE' AND r.kind = 'ASSIGN' AND r.previous_revision IS NOT NULL)
            OR (NEW.action = 'WITHDRAW' AND r.kind = 'WITHDRAW'))
    ) THEN
        RAISE EXCEPTION 'Pricing audit requires its exact effect inserted in this transaction' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER base_price_operation_audit_binding BEFORE INSERT ON pricing.base_price_operation_audit
    FOR EACH ROW EXECUTE FUNCTION pricing.validate_base_price_operation_audit();
CREATE TRIGGER base_price_operation_audit_immutable BEFORE UPDATE OR DELETE ON pricing.base_price_operation_audit
    FOR EACH ROW EXECUTE FUNCTION pricing.preserve_base_price_history();
CREATE TRIGGER base_price_operation_audit_no_truncate BEFORE TRUNCATE ON pricing.base_price_operation_audit
    FOR EACH STATEMENT EXECUTE FUNCTION pricing.preserve_base_price_history();
