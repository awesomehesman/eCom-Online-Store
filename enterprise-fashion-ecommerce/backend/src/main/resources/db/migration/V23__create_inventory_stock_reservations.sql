-- Persist the latest authoritative observation per Stock resource. An older clock cannot
-- reactivate a reservation, even after reconstruction or an availability-only request.
CREATE TABLE inventory.reservation_time (
    variant_reference TEXT COLLATE "C" NOT NULL,
    location_reference TEXT COLLATE "C" NOT NULL,
    observed_at TIMESTAMPTZ NOT NULL CHECK (isfinite(observed_at)),
    PRIMARY KEY (variant_reference, location_reference),
    FOREIGN KEY (variant_reference, location_reference)
        REFERENCES inventory.stock_initialization (variant_reference, location_reference)
);
CREATE FUNCTION inventory.preserve_reservation_time() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'UPDATE' OR NEW.observed_at < OLD.observed_at
       OR NEW.variant_reference <> OLD.variant_reference OR NEW.location_reference <> OLD.location_reference THEN
        RAISE EXCEPTION 'Inventory reservation observation cannot regress or be removed' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER reservation_time_monotonic BEFORE UPDATE OR DELETE ON inventory.reservation_time
    FOR EACH ROW EXECUTE FUNCTION inventory.preserve_reservation_time();
CREATE TRIGGER reservation_time_no_truncate BEFORE TRUNCATE ON inventory.reservation_time
    FOR EACH STATEMENT EXECUTE FUNCTION inventory.preserve_reservation_time();

-- Each row is one effect and its attributable audit. V23 has no adjustment, consumption,
-- commitment or extension action and does not change the immutable V22 Stock fact.
CREATE TABLE inventory.reservation_operation (
    operation_id UUID PRIMARY KEY,
    action TEXT NOT NULL CHECK (action IN ('RESERVE', 'RELEASE')),
    reservation_id UUID NOT NULL,
    product_reference TEXT COLLATE "C" NOT NULL,
    variant_reference TEXT COLLATE "C" NOT NULL,
    location_reference TEXT COLLATE "C" NOT NULL,
    checkout_reference TEXT NOT NULL CHECK (checkout_reference ~ '^[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$'),
    quantity BIGINT NOT NULL CHECK (quantity > 0),
    recorded_at TIMESTAMPTZ NOT NULL CHECK (isfinite(recorded_at)),
    expires_at TIMESTAMPTZ NOT NULL CHECK (isfinite(expires_at) AND expires_at > recorded_at),
    creation_operation UUID,
    creation_action TEXT GENERATED ALWAYS AS ('RESERVE'::text) STORED,
    correlation TEXT NOT NULL CHECK (correlation ~ '^[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$'),
    actor UUID NOT NULL,
    assignment_reference TEXT NOT NULL CHECK (btrim(assignment_reference) <> ''),
    assurance_reference TEXT NOT NULL CHECK (btrim(assurance_reference) <> ''),
    decision_reference TEXT NOT NULL CHECK (btrim(decision_reference) <> ''),
    approver UUID CHECK (approver <> actor),
    approval_reference TEXT CHECK (btrim(approval_reference) <> ''),
    policy_reference TEXT NOT NULL CHECK (btrim(policy_reference) <> ''),
    product_revision TEXT NOT NULL CHECK (btrim(product_revision) <> ''),
    location_evidence TEXT NOT NULL CHECK (btrim(location_evidence) <> ''),
    CHECK ((action = 'RELEASE') = (creation_operation IS NOT NULL)),
    CHECK ((approver IS NULL) = (approval_reference IS NULL)),
    FOREIGN KEY (variant_reference, location_reference)
        REFERENCES inventory.stock_initialization (variant_reference, location_reference),
    UNIQUE (operation_id, action, reservation_id, product_reference, variant_reference, location_reference,
            checkout_reference, quantity, expires_at),
    FOREIGN KEY (creation_operation, creation_action, reservation_id, product_reference, variant_reference,
                 location_reference, checkout_reference, quantity, expires_at)
        REFERENCES inventory.reservation_operation (operation_id, action, reservation_id, product_reference,
                    variant_reference, location_reference, checkout_reference, quantity, expires_at)
);
CREATE UNIQUE INDEX reservation_one_creation ON inventory.reservation_operation (reservation_id) WHERE action = 'RESERVE';
CREATE UNIQUE INDEX reservation_one_release ON inventory.reservation_operation (creation_operation) WHERE action = 'RELEASE';
CREATE INDEX reservation_resource ON inventory.reservation_operation (variant_reference, location_reference, expires_at)
    WHERE action = 'RESERVE';
CREATE TRIGGER reservation_operation_immutable BEFORE UPDATE OR DELETE ON inventory.reservation_operation
    FOR EACH ROW EXECUTE FUNCTION inventory.preserve_stock_initialization();
CREATE TRIGGER reservation_operation_no_truncate BEFORE TRUNCATE ON inventory.reservation_operation
    FOR EACH STATEMENT EXECUTE FUNCTION inventory.preserve_stock_initialization();

CREATE FUNCTION inventory.validate_reservation_operation() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE
    on_hand BIGINT;
BEGIN
    SELECT quantity INTO on_hand FROM inventory.stock_initialization
     WHERE variant_reference = NEW.variant_reference AND location_reference = NEW.location_reference
       AND product_reference = NEW.product_reference FOR UPDATE;
    IF NOT FOUND OR NOT EXISTS (
        SELECT 1 FROM inventory.reservation_time t WHERE t.variant_reference = NEW.variant_reference
           AND t.location_reference = NEW.location_reference AND t.observed_at = NEW.recorded_at
    ) THEN
        RAISE EXCEPTION 'Reservation requires exact Stock and trusted ordered time' USING ERRCODE = '23514';
    END IF;
    IF NEW.action = 'RESERVE' AND NEW.quantity::numeric + COALESCE((
        SELECT SUM(creation.quantity) FROM inventory.reservation_operation creation
         WHERE creation.variant_reference = NEW.variant_reference AND creation.location_reference = NEW.location_reference
           AND creation.action = 'RESERVE' AND creation.expires_at > NEW.recorded_at
           AND NOT EXISTS (SELECT 1 FROM inventory.reservation_operation effect
                           WHERE effect.creation_operation = creation.operation_id)
    ), 0) > on_hand THEN
        RAISE EXCEPTION 'Reservation exceeds on-hand Stock' USING ERRCODE = '23514';
    END IF;
    IF NEW.action = 'RELEASE' AND NOT EXISTS (
        SELECT 1 FROM inventory.reservation_operation creation WHERE creation.operation_id = NEW.creation_operation
           AND creation.action = 'RESERVE' AND NEW.recorded_at >= creation.recorded_at
    ) THEN
        RAISE EXCEPTION 'Reservation release precedes creation' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER reservation_operation_binding BEFORE INSERT ON inventory.reservation_operation
    FOR EACH ROW EXECUTE FUNCTION inventory.validate_reservation_operation();
