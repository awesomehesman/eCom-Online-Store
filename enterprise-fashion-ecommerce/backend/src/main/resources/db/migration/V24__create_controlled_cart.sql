CREATE SCHEMA cart;
CREATE TABLE cart.purchase_intent (
    cart_id UUID PRIMARY KEY,
    owner_id UUID NOT NULL UNIQUE,
    revision BIGINT NOT NULL DEFAULT 0 CHECK (revision BETWEEN 0 AND 9007199254740991)
);
CREATE TABLE cart.item (
    cart_id UUID NOT NULL REFERENCES cart.purchase_intent,
    product_reference TEXT COLLATE "C" NOT NULL CHECK (product_reference ~ '^[A-Za-z0-9_-]{1,128}$'),
    variant_reference TEXT COLLATE "C" NOT NULL CHECK (variant_reference ~ '^[A-Za-z0-9_-]{1,128}$'),
    quantity INTEGER NOT NULL CHECK (quantity > 0),
    PRIMARY KEY (cart_id, product_reference, variant_reference)
);
CREATE TABLE cart.committed_operation (
    cart_id UUID NOT NULL REFERENCES cart.purchase_intent,
    operation_id UUID NOT NULL,
    expected_revision BIGINT NOT NULL CHECK (expected_revision BETWEEN 0 AND 9007199254740990),
    action TEXT NOT NULL CHECK (action IN ('ADD', 'REPLACE', 'REMOVE')),
    product_reference TEXT COLLATE "C" NOT NULL CHECK (product_reference ~ '^[A-Za-z0-9_-]{1,128}$'),
    variant_reference TEXT COLLATE "C" NOT NULL CHECK (variant_reference ~ '^[A-Za-z0-9_-]{1,128}$'),
    quantity INTEGER NOT NULL CHECK (quantity >= 0 AND ((quantity = 0) = (action = 'REMOVE'))),
    committed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (cart_id, operation_id),
    UNIQUE (cart_id, expected_revision)
);
CREATE FUNCTION cart.protect_committed_operation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Cart committed operation evidence is immutable' USING ERRCODE = '23514';
END;
$$;
CREATE TRIGGER cart_operation_immutable BEFORE UPDATE OR DELETE ON cart.committed_operation
    FOR EACH ROW EXECUTE FUNCTION cart.protect_committed_operation();
CREATE TRIGGER cart_operation_no_truncate BEFORE TRUNCATE ON cart.committed_operation
    FOR EACH STATEMENT EXECUTE FUNCTION cart.protect_committed_operation();
