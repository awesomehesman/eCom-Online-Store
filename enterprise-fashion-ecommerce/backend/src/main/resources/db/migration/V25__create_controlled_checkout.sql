CREATE SCHEMA checkout;
CREATE TABLE checkout.attempt (
    checkout_id UUID PRIMARY KEY,
    owner_id UUID NOT NULL,
    cart_id UUID NOT NULL,
    cart_revision BIGINT NOT NULL CHECK (cart_revision >= 0),
    initiation_id UUID NOT NULL,
    revision BIGINT NOT NULL DEFAULT 0 CHECK (revision >= 0),
    terminal BOOLEAN NOT NULL DEFAULT FALSE,
    evidence JSONB NOT NULL CHECK (jsonb_typeof(evidence) = 'object'),
    UNIQUE (owner_id, cart_id, initiation_id)
);
CREATE UNIQUE INDEX checkout_one_active_attempt ON checkout.attempt(owner_id, cart_id) WHERE NOT terminal;

CREATE TABLE checkout.attempt_revision (
    checkout_id UUID NOT NULL REFERENCES checkout.attempt,
    revision BIGINT NOT NULL CHECK (revision >= 0),
    evidence JSONB NOT NULL CHECK (jsonb_typeof(evidence) = 'object'),
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (checkout_id, revision)
);

CREATE FUNCTION checkout.record_attempt_revision() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND (OLD.terminal OR NEW.checkout_id <> OLD.checkout_id
        OR NEW.owner_id <> OLD.owner_id OR NEW.cart_id <> OLD.cart_id
        OR NEW.cart_revision <> OLD.cart_revision OR NEW.initiation_id <> OLD.initiation_id
        OR NEW.revision <> OLD.revision + 1) THEN
        RAISE EXCEPTION 'Checkout attempt identity and revision ordering are immutable' USING ERRCODE = '23514';
    END IF;
    INSERT INTO checkout.attempt_revision (checkout_id, revision, evidence)
        VALUES (NEW.checkout_id, NEW.revision, NEW.evidence);
    RETURN NEW;
END;
$$;
CREATE TRIGGER checkout_record_revision AFTER INSERT OR UPDATE ON checkout.attempt
    FOR EACH ROW EXECUTE FUNCTION checkout.record_attempt_revision();

CREATE FUNCTION checkout.protect_attempt_revision() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Checkout operation evidence is immutable' USING ERRCODE = '23514';
END;
$$;
CREATE TRIGGER checkout_revision_immutable BEFORE UPDATE OR DELETE ON checkout.attempt_revision
    FOR EACH ROW EXECUTE FUNCTION checkout.protect_attempt_revision();
CREATE TRIGGER checkout_revision_no_truncate BEFORE TRUNCATE ON checkout.attempt_revision
    FOR EACH STATEMENT EXECUTE FUNCTION checkout.protect_attempt_revision();
