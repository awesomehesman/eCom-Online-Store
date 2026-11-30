-- One isolated operation. Expires eligibility without deleting or rebinding the original intent.
CREATE TABLE customer.registration_intent (
    intent_id UUID PRIMARY KEY,
    protected_scope UUID NOT NULL,
    idempotency_key UUID NOT NULL,
    accepted_at TIMESTAMPTZ NOT NULL,
    binding_expires_at TIMESTAMPTZ NOT NULL,
    expiry_recorded_at TIMESTAMPTZ,
    UNIQUE (protected_scope, idempotency_key),
    CHECK (binding_expires_at = accepted_at + INTERVAL '168 hours'),
    CHECK (expiry_recorded_at >= binding_expires_at)
);

-- Only the first expiry transition may update an existing binding.
CREATE FUNCTION customer.record_registration_intent_expiry() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.expiry_recorded_at IS NOT NULL OR NEW.expiry_recorded_at IS NULL OR
       ROW(NEW.intent_id, NEW.protected_scope, NEW.idempotency_key, NEW.accepted_at, NEW.binding_expires_at)
       IS DISTINCT FROM
       ROW(OLD.intent_id, OLD.protected_scope, OLD.idempotency_key, OLD.accepted_at, OLD.binding_expires_at) THEN
        RAISE EXCEPTION 'Registration intent binding is immutable';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER record_registration_intent_expiry
    BEFORE UPDATE ON customer.registration_intent
    FOR EACH ROW EXECUTE FUNCTION customer.record_registration_intent_expiry();
