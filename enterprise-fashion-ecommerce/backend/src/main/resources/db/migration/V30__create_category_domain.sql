-- V30: Create Category domain schema with semantic uniqueness and operation evidence.
-- DEC-0018 bounded Option A: roots only, one exposed navigation tier.
-- Status: Proposed policy, Draft contract — isolated qualification scope only.

CREATE SCHEMA IF NOT EXISTS category;

-- Category aggregate with stable identity, governed label, and taxonomy placement.
-- comparison_key enforces semantic uniqueness: NFC-normalized, lowercased, space-collapsed.
CREATE TABLE category.category (
    category_id UUID PRIMARY KEY CHECK (category_id::text ~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'),
    display_label TEXT COLLATE "C" NOT NULL CHECK (char_length(display_label) BETWEEN 1 AND 80
        AND display_label IS NFC NORMALIZED AND display_label = btrim(display_label)
        AND strpos(display_label, '  ') = 0),
    comparison_key TEXT COLLATE "C" NOT NULL CHECK (octet_length(comparison_key) BETWEEN 1 AND 320),
    placement TEXT NOT NULL CHECK (placement IN ('ROOT')),
    lifecycle TEXT NOT NULL CHECK (lifecycle IN ('CREATED')),
    revision BIGINT NOT NULL CHECK (revision = 1),
    navigation_eligible BOOLEAN NOT NULL DEFAULT FALSE CHECK (NOT navigation_eligible),
    UNIQUE (category_id, display_label, comparison_key)
);

-- Semantic uniqueness across all roots: one comparison-key namespace.
-- Uses C collation for deterministic byte ordering independent of database locale.
CREATE UNIQUE INDEX category_root_comparison_key_unique
    ON category.category (comparison_key COLLATE "C")
    WHERE placement = 'ROOT';

-- Successful operation evidence for idempotent replay.
-- Binds operation ID to exact Category ID, taxonomy scope, actor, and prepared display label.
-- comparison_key is for uniqueness checks only; exact replay requires display_label match.
CREATE TABLE category.category_operation (
    operation_id UUID PRIMARY KEY CHECK (operation_id::text ~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'),
    category_id UUID NOT NULL,
    taxonomy_scope TEXT NOT NULL CHECK (taxonomy_scope IN ('CONTROLLED')),
    principal_reference TEXT COLLATE "C" NOT NULL CHECK (btrim(principal_reference) <> ''),
    display_label TEXT COLLATE "C" NOT NULL CHECK (char_length(display_label) BETWEEN 1 AND 80
        AND display_label IS NFC NORMALIZED AND display_label = btrim(display_label)
        AND strpos(display_label, '  ') = 0),
    comparison_key TEXT COLLATE "C" NOT NULL CHECK (octet_length(comparison_key) BETWEEN 1 AND 320),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (category_id),
    UNIQUE (operation_id, category_id, principal_reference, created_at),
    FOREIGN KEY (category_id, display_label, comparison_key)
        REFERENCES category.category (category_id, display_label, comparison_key) DEFERRABLE INITIALLY DEFERRED
);

-- Audit records for create operations.
-- Material audit: trusted actor, action, exact identity, trusted time, outcome.
CREATE TABLE category.category_audit (
    audit_id BIGSERIAL PRIMARY KEY,
    category_id UUID NOT NULL,
    operation_id UUID NOT NULL,
    action TEXT NOT NULL CHECK (action IN ('CREATE_CATEGORY')),
    principal_reference TEXT COLLATE "C" NOT NULL CHECK (btrim(principal_reference) <> ''),
    outcome TEXT NOT NULL CHECK (outcome IN ('CREATED')),
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (operation_id),
    FOREIGN KEY (operation_id, category_id, principal_reference, recorded_at)
        REFERENCES category.category_operation (operation_id, category_id, principal_reference, created_at)
        DEFERRABLE INITIALLY DEFERRED
);

-- Both directions are required at commit: no standalone Category, receipt or audit.
ALTER TABLE category.category ADD CONSTRAINT category_required_creation_operation
    FOREIGN KEY (category_id) REFERENCES category.category_operation (category_id) DEFERRABLE INITIALLY DEFERRED;
ALTER TABLE category.category_operation ADD CONSTRAINT category_required_creation_audit
    FOREIGN KEY (operation_id) REFERENCES category.category_audit (operation_id) DEFERRABLE INITIALLY DEFERRED;

CREATE INDEX category_audit_by_category ON category.category_audit (category_id);

-- Immutability triggers: prevent modification or deletion of committed records.
CREATE FUNCTION category.protect_category() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Category records are immutable' USING ERRCODE = '23514';
END;
$$;

CREATE TRIGGER category_immutable BEFORE UPDATE OR DELETE ON category.category
    FOR EACH ROW EXECUTE FUNCTION category.protect_category();
CREATE TRIGGER category_no_truncate BEFORE TRUNCATE ON category.category
    FOR EACH STATEMENT EXECUTE FUNCTION category.protect_category();

CREATE TRIGGER category_operation_immutable BEFORE UPDATE OR DELETE ON category.category_operation
    FOR EACH ROW EXECUTE FUNCTION category.protect_category();
CREATE TRIGGER category_operation_no_truncate BEFORE TRUNCATE ON category.category_operation
    FOR EACH STATEMENT EXECUTE FUNCTION category.protect_category();

CREATE TRIGGER category_audit_immutable BEFORE UPDATE OR DELETE ON category.category_audit
    FOR EACH ROW EXECUTE FUNCTION category.protect_category();
CREATE TRIGGER category_audit_no_truncate BEFORE TRUNCATE ON category.category_audit
    FOR EACH STATEMENT EXECUTE FUNCTION category.protect_category();

COMMENT ON TABLE category.category IS 'Category aggregate root with stable identity, governed label, and taxonomy placement. CATEGORY-C creates roots only with initial CREATED state.';
COMMENT ON COLUMN category.category.category_id IS 'Stable opaque identity: UUID v4 variant 2, lowercase hyphenated.';
COMMENT ON COLUMN category.category.display_label IS 'NFC-normalized display label, 1-80 code points.';
COMMENT ON COLUMN category.category.comparison_key IS 'NFC-normalized, lowercased comparison key for semantic uniqueness.';
COMMENT ON COLUMN category.category.placement IS 'Taxonomy placement: ROOT only in CATEGORY-C.';
COMMENT ON COLUMN category.category.lifecycle IS 'Lifecycle state: CREATED only in CATEGORY-C.';
COMMENT ON COLUMN category.category.revision IS 'Revision counter, starts at 1.';
COMMENT ON COLUMN category.category.navigation_eligible IS 'False in CATEGORY-C; navigation enablement requires separate authority.';

COMMENT ON TABLE category.category_operation IS 'Successful operation evidence for idempotent replay and exact binding validation.';
COMMENT ON COLUMN category.category_operation.display_label IS 'Exact prepared display label bound to operation. Replay requires exact match.';
COMMENT ON COLUMN category.category_operation.comparison_key IS 'Comparison key for semantic uniqueness. Does not substitute for display_label binding.';
COMMENT ON TABLE category.category_audit IS 'Immutable audit records for Category operations.';
