-- Order domain schema for PRODUCT-05A
-- Provides durable Order persistence with immutable purchase snapshots, exact commercial evidence binding,
-- and authoritative Order confirmation following successful Payment and Inventory commitment.

CREATE SCHEMA "order";

-- Core Order record with immutable purchase snapshot
CREATE TABLE "order".purchase_order (
    order_id UUID PRIMARY KEY,
    owner_id UUID NOT NULL,
    checkout_id UUID NOT NULL UNIQUE,
    cart_id UUID NOT NULL,
    cart_revision BIGINT NOT NULL CHECK (cart_revision >= 0),
    commercial_quote_id UUID NOT NULL,
    payment_id UUID,
    status TEXT NOT NULL CHECK (status IN ('CREATED', 'PAYMENT_PENDING', 'PAYMENT_CONFIRMED', 'COMMITTED', 'CONFIRMED', 'FAILED')),
    total_amount NUMERIC(12, 2) NOT NULL CHECK (total_amount > 0),
    currency TEXT NOT NULL DEFAULT 'ZAR' CHECK (currency = 'ZAR'),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    confirmed_at TIMESTAMPTZ,
    failure_reason TEXT,
    CHECK ((status = 'CONFIRMED') = (confirmed_at IS NOT NULL)),
    CHECK ((status = 'FAILED') = (failure_reason IS NOT NULL))
);
CREATE INDEX order_owner ON "order".purchase_order (owner_id, created_at DESC);
CREATE INDEX order_payment ON "order".purchase_order (payment_id) WHERE payment_id IS NOT NULL;

-- Immutable Order line items with exact commercial evidence
CREATE TABLE "order".order_line (
    order_id UUID NOT NULL REFERENCES "order".purchase_order,
    line_number SMALLINT NOT NULL CHECK (line_number > 0),
    product_reference TEXT COLLATE "C" NOT NULL CHECK (product_reference ~ '^[A-Za-z0-9_-]{1,128}$'),
    variant_reference TEXT COLLATE "C" NOT NULL CHECK (variant_reference ~ '^[A-Za-z0-9_-]{1,128}$'),
    quantity INTEGER NOT NULL CHECK (quantity > 0),
    unit_price NUMERIC(12, 2) NOT NULL CHECK (unit_price > 0),
    line_amount NUMERIC(12, 2) NOT NULL CHECK (line_amount > 0),
    product_evidence TEXT NOT NULL,
    price_evidence TEXT NOT NULL,
    reservation_id UUID NOT NULL,
    commitment_operation_id UUID,
    PRIMARY KEY (order_id, line_number),
    CHECK (line_amount = unit_price * quantity)
);

-- Order revision history with immutable audit
CREATE TABLE "order".order_revision (
    order_id UUID NOT NULL REFERENCES "order".purchase_order,
    revision BIGINT NOT NULL CHECK (revision >= 0),
    previous_status TEXT NOT NULL,
    new_status TEXT NOT NULL,
    operation_id UUID NOT NULL,
    operation_type TEXT NOT NULL,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (order_id, revision)
);

-- Committed operations for idempotency
CREATE TABLE "order".committed_operation (
    order_id UUID NOT NULL REFERENCES "order".purchase_order,
    operation_id UUID NOT NULL UNIQUE,
    operation_type TEXT NOT NULL CHECK (operation_type IN ('CREATE', 'CONFIRM_PAYMENT', 'COMMIT_INVENTORY', 'CONFIRM', 'FAIL')),
    committed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    evidence JSONB NOT NULL CHECK (jsonb_typeof(evidence) = 'object'),
    PRIMARY KEY (order_id, operation_id)
);

-- Record Order revisions automatically
CREATE FUNCTION "order".record_order_revision() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF NEW.order_id <> OLD.order_id OR NEW.owner_id <> OLD.owner_id
           OR NEW.checkout_id <> OLD.checkout_id OR NEW.cart_id <> OLD.cart_id
           OR NEW.cart_revision <> OLD.cart_revision OR NEW.commercial_quote_id <> OLD.commercial_quote_id
           OR NEW.total_amount <> OLD.total_amount OR NEW.currency <> OLD.currency
           OR NEW.created_at <> OLD.created_at THEN
            RAISE EXCEPTION 'Order identity and commercial evidence are immutable' USING ERRCODE = '23514';
        END IF;
        IF OLD.status = 'CONFIRMED' OR OLD.status = 'FAILED' THEN
            RAISE EXCEPTION 'Terminal Order status is immutable' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER order_revision_guard BEFORE UPDATE ON "order".purchase_order
    FOR EACH ROW EXECUTE FUNCTION "order".record_order_revision();

-- Protect committed operations and line items
CREATE FUNCTION "order".protect_order_evidence() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Order evidence is immutable' USING ERRCODE = '23514';
END;
$$;
CREATE TRIGGER order_line_immutable BEFORE UPDATE OR DELETE ON "order".order_line
    FOR EACH ROW EXECUTE FUNCTION "order".protect_order_evidence();
CREATE TRIGGER order_line_no_truncate BEFORE TRUNCATE ON "order".order_line
    FOR EACH STATEMENT EXECUTE FUNCTION "order".protect_order_evidence();
CREATE TRIGGER order_operation_immutable BEFORE UPDATE OR DELETE ON "order".committed_operation
    FOR EACH ROW EXECUTE FUNCTION "order".protect_order_evidence();
CREATE TRIGGER order_operation_no_truncate BEFORE TRUNCATE ON "order".committed_operation
    FOR EACH STATEMENT EXECUTE FUNCTION "order".protect_order_evidence();
CREATE TRIGGER order_revision_immutable BEFORE UPDATE OR DELETE ON "order".order_revision
    FOR EACH ROW EXECUTE FUNCTION "order".protect_order_evidence();
CREATE TRIGGER order_revision_no_truncate BEFORE TRUNCATE ON "order".order_revision
    FOR EACH STATEMENT EXECUTE FUNCTION "order".protect_order_evidence();
