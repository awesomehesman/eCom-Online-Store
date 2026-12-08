-- Category-owned controlled lifecycle ledger. The last committed revision is current.
CREATE TABLE category.lifecycle_lock (
    singleton BOOLEAN PRIMARY KEY CHECK (singleton)
);
INSERT INTO category.lifecycle_lock VALUES (TRUE);

CREATE TABLE category.lifecycle_operation (
    operation_id UUID PRIMARY KEY CHECK
        (operation_id::text ~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'),
    principal_reference TEXT NOT NULL CHECK (btrim(principal_reference) <> ''),
    taxonomy_scope TEXT NOT NULL DEFAULT 'CONTROLLED' CHECK (taxonomy_scope = 'CONTROLLED'),
    action TEXT NOT NULL,
    product_id TEXT COLLATE "C" CHECK (product_id ~ '^[A-Za-z0-9_-]{1,128}$'),
    source_category UUID REFERENCES category.category,
    target_category UUID REFERENCES category.category,
    expected_revision BIGINT NOT NULL CHECK (expected_revision >= 0),
    revision BIGINT NOT NULL CHECK (revision = expected_revision + 1),
    product_lifecycle TEXT CHECK (product_lifecycle IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')),
    product_revision TEXT CHECK (product_revision ~ '^v1_[0-9a-f]{64}$'),
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CHECK ((product_lifecycle IS NULL) = (product_revision IS NULL)),
    CHECK (CASE action
        WHEN 'ASSIGN' THEN product_id IS NOT NULL AND source_category IS NULL AND target_category IS NOT NULL
            AND product_lifecycle IS NOT NULL AND product_lifecycle IN ('DRAFT', 'PUBLISHED')
        WHEN 'RECLASSIFY' THEN product_id IS NOT NULL AND source_category IS NOT NULL AND target_category IS NOT NULL
            AND source_category <> target_category AND product_lifecycle IS NOT NULL
            AND product_lifecycle IN ('DRAFT', 'PUBLISHED')
        WHEN 'UNCLASSIFY' THEN product_id IS NOT NULL AND source_category IS NOT NULL AND target_category IS NULL
        WHEN 'ENABLE' THEN product_id IS NULL AND source_category IS NULL AND target_category IS NOT NULL
            AND product_lifecycle IS NULL AND expected_revision = 0
        WHEN 'WITHDRAW' THEN product_id IS NULL AND source_category IS NULL AND target_category IS NOT NULL
            AND product_lifecycle IS NULL AND expected_revision = 1
        ELSE FALSE END)
);
CREATE UNIQUE INDEX lifecycle_membership_revision ON category.lifecycle_operation (product_id, revision DESC)
    WHERE product_id IS NOT NULL;
CREATE UNIQUE INDEX lifecycle_navigation_revision ON category.lifecycle_operation (target_category, revision DESC)
    WHERE product_id IS NULL;

-- This append-only audit identifies the exact receipt; its join gives actor, action, facts and trusted time.
CREATE TABLE category.lifecycle_audit (
    operation_id UUID PRIMARY KEY REFERENCES category.lifecycle_operation,
    outcome TEXT NOT NULL CHECK (outcome IN ('ASSIGNED', 'RECLASSIFIED', 'UNCLASSIFIED', 'ENABLED', 'WITHDRAWN'))
);
ALTER TABLE category.lifecycle_operation ADD CONSTRAINT lifecycle_operation_requires_audit
    FOREIGN KEY (operation_id) REFERENCES category.lifecycle_audit DEFERRABLE INITIALLY DEFERRED;

CREATE FUNCTION category.validate_lifecycle_append() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    prior category.lifecycle_operation%ROWTYPE;
BEGIN
    PERFORM singleton FROM category.lifecycle_lock WHERE singleton FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Category lifecycle coordination unavailable' USING ERRCODE = '23514';
    END IF;
    IF NEW.product_id IS NULL THEN
        SELECT * INTO prior FROM category.lifecycle_operation
            WHERE product_id IS NULL AND target_category = NEW.target_category
            ORDER BY revision DESC LIMIT 1;
        IF NEW.action = 'WITHDRAW' AND prior.action IS DISTINCT FROM 'ENABLE' THEN
            RAISE EXCEPTION 'Category root was not enabled' USING ERRCODE = '23514';
        END IF;
    ELSE
        SELECT * INTO prior FROM category.lifecycle_operation WHERE product_id = NEW.product_id
            ORDER BY revision DESC LIMIT 1;
        IF NEW.expected_revision <> COALESCE(prior.revision, 0)
            OR NEW.source_category IS DISTINCT FROM prior.target_category THEN
            RAISE EXCEPTION 'Invalid Category membership predecessor' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER lifecycle_append BEFORE INSERT ON category.lifecycle_operation
    FOR EACH ROW EXECUTE FUNCTION category.validate_lifecycle_append();

CREATE FUNCTION category.validate_lifecycle_audit() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM category.lifecycle_operation WHERE operation_id = NEW.operation_id
        AND NEW.outcome = CASE action WHEN 'ASSIGN' THEN 'ASSIGNED' WHEN 'RECLASSIFY' THEN 'RECLASSIFIED'
        WHEN 'UNCLASSIFY' THEN 'UNCLASSIFIED' WHEN 'ENABLE' THEN 'ENABLED' WHEN 'WITHDRAW' THEN 'WITHDRAWN' END) THEN
        RAISE EXCEPTION 'Category audit disagrees with operation' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER lifecycle_audit_binding BEFORE INSERT ON category.lifecycle_audit
    FOR EACH ROW EXECUTE FUNCTION category.validate_lifecycle_audit();
CREATE TRIGGER lifecycle_operation_immutable BEFORE UPDATE OR DELETE ON category.lifecycle_operation
    FOR EACH ROW EXECUTE FUNCTION category.protect_category();
CREATE TRIGGER lifecycle_operation_no_truncate BEFORE TRUNCATE ON category.lifecycle_operation
    FOR EACH STATEMENT EXECUTE FUNCTION category.protect_category();
CREATE TRIGGER lifecycle_audit_immutable BEFORE UPDATE OR DELETE ON category.lifecycle_audit
    FOR EACH ROW EXECUTE FUNCTION category.protect_category();
CREATE TRIGGER lifecycle_audit_no_truncate BEFORE TRUNCATE ON category.lifecycle_audit
    FOR EACH STATEMENT EXECUTE FUNCTION category.protect_category();
CREATE TRIGGER lifecycle_lock_immutable BEFORE UPDATE OR DELETE ON category.lifecycle_lock
    FOR EACH ROW EXECUTE FUNCTION category.protect_category();
CREATE TRIGGER lifecycle_lock_no_truncate BEFORE TRUNCATE ON category.lifecycle_lock
    FOR EACH STATEMENT EXECUTE FUNCTION category.protect_category();
