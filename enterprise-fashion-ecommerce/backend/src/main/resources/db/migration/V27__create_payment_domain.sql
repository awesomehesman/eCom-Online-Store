-- Payment domain schema for PRODUCT-05B
-- Provides durable Payment persistence with provider-neutral architecture, exact amount binding,
-- deterministic synthetic adapter support, and authoritative Payment outcome evidence.

CREATE SCHEMA payment;

-- Provider-neutral method and provider descriptors
-- Disabled descriptors remain unavailable for execution and hidden from operational storefront
CREATE TABLE payment.provider_descriptor (
    provider_id TEXT PRIMARY KEY CHECK (provider_id ~ '^[a-z][a-z0-9_]{0,63}$'),
    display_name TEXT NOT NULL CHECK (btrim(display_name) <> ''),
    method_category TEXT NOT NULL CHECK (method_category IN (
        'INSTANT_EFT', 'CARD', 'DIGITAL_WALLET', 'BNPL', 'QR_CODE', 'SYNTHETIC'
    )),
    adapter_type TEXT NOT NULL CHECK (adapter_type IN ('SYNTHETIC', 'EXTERNAL')),
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    operational BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (NOT operational OR enabled)
);

-- Payment attempt representing a single Payment execution
CREATE TABLE payment.payment_attempt (
    payment_id UUID PRIMARY KEY,
    operation_id UUID NOT NULL UNIQUE,
    owner_id UUID NOT NULL,
    checkout_id UUID NOT NULL,
    order_id UUID,
    provider_id TEXT NOT NULL REFERENCES payment.provider_descriptor,
    amount NUMERIC(12, 2) NOT NULL CHECK (amount > 0),
    currency TEXT NOT NULL DEFAULT 'ZAR' CHECK (currency = 'ZAR'),
    status TEXT NOT NULL CHECK (status IN (
        'INITIATED', 'PENDING', 'CONFIRMED', 'DECLINED', 'FAILED', 'UNCERTAIN', 'DUPLICATE'
    )),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    resolved_at TIMESTAMPTZ,
    provider_reference TEXT,
    failure_code TEXT,
    failure_message TEXT,
    CHECK ((status IN ('CONFIRMED', 'DECLINED', 'FAILED')) = (resolved_at IS NOT NULL)),
    CHECK ((status IN ('DECLINED', 'FAILED')) = (failure_code IS NOT NULL))
);
CREATE INDEX payment_owner ON payment.payment_attempt (owner_id, created_at DESC);
CREATE INDEX payment_checkout ON payment.payment_attempt (checkout_id);
CREATE UNIQUE INDEX payment_one_confirmed ON payment.payment_attempt (checkout_id)
    WHERE status = 'CONFIRMED';

-- Payment evidence with immutable audit trail
CREATE TABLE payment.payment_evidence (
    payment_id UUID NOT NULL REFERENCES payment.payment_attempt,
    evidence_id UUID NOT NULL,
    evidence_type TEXT NOT NULL CHECK (evidence_type IN (
        'INITIATION', 'PROVIDER_CALLBACK', 'PROVIDER_QUERY', 'RECONCILIATION',
        'TIMEOUT', 'CONFIRMATION', 'DECLINE', 'FAILURE'
    )),
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    provider_data JSONB NOT NULL CHECK (jsonb_typeof(provider_data) = 'object'),
    PRIMARY KEY (payment_id, evidence_id)
);

-- Committed Payment operations for idempotency and reconciliation
CREATE TABLE payment.committed_operation (
    payment_id UUID NOT NULL REFERENCES payment.payment_attempt,
    operation_id UUID NOT NULL UNIQUE,
    operation_type TEXT NOT NULL CHECK (operation_type IN (
        'INITIATE', 'EXECUTE', 'CONFIRM', 'DECLINE', 'FAIL', 'RECONCILE'
    )),
    committed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    correlation TEXT CHECK (correlation ~ '^[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$'),
    PRIMARY KEY (payment_id, operation_id)
);

-- Protect Payment evidence
CREATE FUNCTION payment.protect_payment_evidence() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Payment evidence is immutable' USING ERRCODE = '23514';
END;
$$;
CREATE TRIGGER payment_evidence_immutable BEFORE UPDATE OR DELETE ON payment.payment_evidence
    FOR EACH ROW EXECUTE FUNCTION payment.protect_payment_evidence();
CREATE TRIGGER payment_evidence_no_truncate BEFORE TRUNCATE ON payment.payment_evidence
    FOR EACH STATEMENT EXECUTE FUNCTION payment.protect_payment_evidence();
CREATE TRIGGER payment_operation_immutable BEFORE UPDATE OR DELETE ON payment.committed_operation
    FOR EACH ROW EXECUTE FUNCTION payment.protect_payment_evidence();
CREATE TRIGGER payment_operation_no_truncate BEFORE TRUNCATE ON payment.committed_operation
    FOR EACH STATEMENT EXECUTE FUNCTION payment.protect_payment_evidence();

-- Guard against Payment identity mutation
CREATE FUNCTION payment.guard_payment_identity() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF NEW.payment_id <> OLD.payment_id OR NEW.attempt_id <> OLD.attempt_id
           OR NEW.operation_id <> OLD.operation_id
           OR NEW.owner_id <> OLD.owner_id OR NEW.checkout_id <> OLD.checkout_id
           OR NEW.provider_id <> OLD.provider_id OR NEW.amount <> OLD.amount
           OR NEW.currency <> OLD.currency OR NEW.created_at <> OLD.created_at THEN
            RAISE EXCEPTION 'Payment identity and amount are immutable' USING ERRCODE = '23514';
        END IF;
        IF OLD.status IN ('CONFIRMED', 'DECLINED', 'FAILED') THEN
            RAISE EXCEPTION 'Terminal Payment status is immutable' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER payment_identity_guard BEFORE UPDATE ON payment.payment_attempt
    FOR EACH ROW EXECUTE FUNCTION payment.guard_payment_identity();

-- Insert initial synthetic provider (disabled by default)
INSERT INTO payment.provider_descriptor (provider_id, display_name, method_category, adapter_type, enabled, operational)
VALUES ('synthetic_test', 'Synthetic Test Provider', 'SYNTHETIC', 'SYNTHETIC', FALSE, FALSE);

-- Future provider descriptors (all disabled) per 05-D05
INSERT INTO payment.provider_descriptor (provider_id, display_name, method_category, adapter_type, enabled, operational)
VALUES
    ('ozow', 'Ozow', 'INSTANT_EFT', 'EXTERNAL', FALSE, FALSE),
    ('payfast', 'Payfast', 'CARD', 'EXTERNAL', FALSE, FALSE),
    ('peach_payments', 'Peach Payments', 'CARD', 'EXTERNAL', FALSE, FALSE),
    ('yoco', 'Yoco', 'CARD', 'EXTERNAL', FALSE, FALSE),
    ('apple_pay', 'Apple Pay', 'DIGITAL_WALLET', 'EXTERNAL', FALSE, FALSE),
    ('google_pay', 'Google Pay', 'DIGITAL_WALLET', 'EXTERNAL', FALSE, FALSE),
    ('samsung_pay', 'Samsung Pay', 'DIGITAL_WALLET', 'EXTERNAL', FALSE, FALSE),
    ('payflex', 'Payflex', 'BNPL', 'EXTERNAL', FALSE, FALSE),
    ('mobicred', 'Mobicred', 'BNPL', 'EXTERNAL', FALSE, FALSE),
    ('snapscan', 'SnapScan', 'QR_CODE', 'EXTERNAL', FALSE, FALSE),
    ('zapper', 'Zapper', 'QR_CODE', 'EXTERNAL', FALSE, FALSE);


-- A Payment candidate's descriptive method coverage is separate from activation.
CREATE TABLE payment.provider_capability (
    provider_id TEXT NOT NULL REFERENCES payment.provider_descriptor(provider_id),
    method_category TEXT NOT NULL CHECK (method_category IN ('INSTANT_EFT', 'CARD', 'DIGITAL_WALLET', 'BNPL', 'QR_CODE')),
    role TEXT NOT NULL CHECK (role IN ('PROVIDER_CANDIDATE', 'WALLET_BRAND')),
    PRIMARY KEY (provider_id, method_category)
);

INSERT INTO payment.provider_capability (provider_id, method_category, role)
SELECT provider_id, method_category,
       CASE WHEN method_category = 'DIGITAL_WALLET' THEN 'WALLET_BRAND' ELSE 'PROVIDER_CANDIDATE' END
  FROM payment.provider_descriptor WHERE adapter_type = 'EXTERNAL';

INSERT INTO payment.provider_capability (provider_id, method_category, role)
VALUES ('payfast', 'INSTANT_EFT', 'PROVIDER_CANDIDATE'),
       ('peach_payments', 'INSTANT_EFT', 'PROVIDER_CANDIDATE');

-- Pending and uncertain attempts are also excluded from replacement.
CREATE UNIQUE INDEX payment_one_unresolved_checkout ON payment.payment_attempt (checkout_id)
    WHERE status IN ('INITIATED', 'PENDING', 'CONFIRMED', 'UNCERTAIN');

-- A Payment attempt and its authoritative transaction have separate identities.
ALTER TABLE payment.payment_attempt ADD COLUMN attempt_id UUID NOT NULL DEFAULT gen_random_uuid();
ALTER TABLE payment.payment_attempt ADD UNIQUE (payment_id, attempt_id);

CREATE TABLE payment.financial_transaction (
    transaction_id UUID PRIMARY KEY,
    payment_id UUID NOT NULL UNIQUE,
    attempt_id UUID NOT NULL,
    operation_id UUID NOT NULL UNIQUE,
    amount NUMERIC(12, 2) NOT NULL CHECK (amount > 0),
    currency TEXT NOT NULL CHECK (currency = 'ZAR'),
    provider_reference TEXT NOT NULL CHECK (btrim(provider_reference) <> ''),
    recorded_at TIMESTAMPTZ NOT NULL,
    FOREIGN KEY (payment_id, attempt_id) REFERENCES payment.payment_attempt(payment_id, attempt_id)
);
CREATE TRIGGER financial_transaction_immutable BEFORE UPDATE OR DELETE ON payment.financial_transaction
    FOR EACH ROW EXECUTE FUNCTION payment.protect_payment_evidence();
CREATE TRIGGER financial_transaction_no_truncate BEFORE TRUNCATE ON payment.financial_transaction
    FOR EACH STATEMENT EXECUTE FUNCTION payment.protect_payment_evidence();
