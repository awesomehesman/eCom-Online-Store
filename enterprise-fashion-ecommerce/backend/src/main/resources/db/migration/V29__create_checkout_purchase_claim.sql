CREATE TABLE checkout.purchase_claim (
    operation_id UUID PRIMARY KEY,
    checkout_id UUID NOT NULL UNIQUE REFERENCES checkout.attempt(checkout_id),
    owner_id UUID NOT NULL,
    cart_id UUID NOT NULL,
    checkout_revision BIGINT NOT NULL CHECK (checkout_revision >= 0),
    evidence JSONB NOT NULL CHECK (jsonb_typeof(evidence) = 'object'),
    UNIQUE (owner_id, cart_id)
);
CREATE TABLE checkout.purchase_dispatch (
    operation_id UUID PRIMARY KEY REFERENCES checkout.purchase_claim(operation_id),
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TRIGGER purchase_claim_immutable BEFORE UPDATE OR DELETE ON checkout.purchase_claim
    FOR EACH ROW EXECUTE FUNCTION checkout.protect_attempt_revision();
CREATE TRIGGER purchase_claim_no_truncate BEFORE TRUNCATE ON checkout.purchase_claim
    FOR EACH STATEMENT EXECUTE FUNCTION checkout.protect_attempt_revision();
CREATE TRIGGER purchase_dispatch_immutable BEFORE UPDATE OR DELETE ON checkout.purchase_dispatch
    FOR EACH ROW EXECUTE FUNCTION checkout.protect_attempt_revision();
CREATE TRIGGER purchase_dispatch_no_truncate BEFORE TRUNCATE ON checkout.purchase_dispatch
    FOR EACH STATEMENT EXECUTE FUNCTION checkout.protect_attempt_revision();

CREATE FUNCTION checkout.require_unclaimed_attempt() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM checkout.purchase_claim c WHERE c.checkout_id = OLD.checkout_id) THEN
        RAISE EXCEPTION 'Purchase progression owns the claimed Checkout' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER checkout_attempt_unclaimed BEFORE UPDATE ON checkout.attempt
    FOR EACH ROW EXECUTE FUNCTION checkout.require_unclaimed_attempt();
