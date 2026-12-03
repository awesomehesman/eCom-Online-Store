CREATE TABLE inventory.stock_commitment (
    operation_id UUID PRIMARY KEY,
    reservation_id UUID NOT NULL UNIQUE,
    creation_operation UUID NOT NULL UNIQUE,
    checkout_line TEXT NOT NULL,
    order_id UUID NOT NULL,
    order_item UUID NOT NULL,
    product_reference TEXT NOT NULL,
    variant_reference TEXT NOT NULL,
    location_reference TEXT NOT NULL,
    quantity BIGINT NOT NULL CHECK (quantity > 0),
    recorded_at TIMESTAMPTZ NOT NULL,
    actor UUID NOT NULL,
    authorization_reference TEXT NOT NULL CHECK (btrim(authorization_reference) <> ''),
    UNIQUE (order_id, order_item)
);

CREATE TABLE inventory.stock_commitment_release (
    operation_id UUID PRIMARY KEY,
    commitment_operation UUID NOT NULL UNIQUE REFERENCES inventory.stock_commitment(operation_id),
    recorded_at TIMESTAMPTZ NOT NULL,
    actor UUID NOT NULL,
    authorization_reference TEXT NOT NULL CHECK (btrim(authorization_reference) <> '')
);

CREATE TRIGGER stock_commitment_immutable BEFORE UPDATE OR DELETE ON inventory.stock_commitment
    FOR EACH ROW EXECUTE FUNCTION inventory.preserve_stock_initialization();
CREATE TRIGGER stock_commitment_no_truncate BEFORE TRUNCATE ON inventory.stock_commitment
    FOR EACH STATEMENT EXECUTE FUNCTION inventory.preserve_stock_initialization();
CREATE TRIGGER commitment_release_immutable BEFORE UPDATE OR DELETE ON inventory.stock_commitment_release
    FOR EACH ROW EXECUTE FUNCTION inventory.preserve_stock_initialization();
CREATE TRIGGER commitment_release_no_truncate BEFORE TRUNCATE ON inventory.stock_commitment_release
    FOR EACH STATEMENT EXECUTE FUNCTION inventory.preserve_stock_initialization();

CREATE FUNCTION inventory.validate_stock_commitment() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE original inventory.reservation_operation%ROWTYPE;
BEGIN
    PERFORM 1 FROM inventory.stock_initialization
      WHERE variant_reference = NEW.variant_reference AND location_reference = NEW.location_reference
        AND product_reference = NEW.product_reference FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Commitment requires exact Stock' USING ERRCODE = '23514';
    END IF;
    SELECT * INTO original FROM inventory.reservation_operation WHERE operation_id = NEW.creation_operation;
    IF NOT FOUND OR original.action <> 'RESERVE' OR original.reservation_id <> NEW.reservation_id
        OR original.checkout_reference <> NEW.checkout_line OR original.product_reference <> NEW.product_reference
        OR original.variant_reference <> NEW.variant_reference OR original.location_reference <> NEW.location_reference
        OR original.quantity <> NEW.quantity OR NEW.recorded_at < original.recorded_at
        OR NEW.recorded_at >= original.expires_at OR NEW.operation_id = NEW.creation_operation
        OR EXISTS (SELECT 1 FROM inventory.reservation_operation WHERE creation_operation = NEW.creation_operation)
        OR NOT EXISTS (SELECT 1 FROM inventory.reservation_time t WHERE t.variant_reference = NEW.variant_reference
            AND t.location_reference = NEW.location_reference AND t.observed_at = NEW.recorded_at) THEN
        RAISE EXCEPTION 'Commitment requires an exact active reservation and ordered time' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER stock_commitment_binding BEFORE INSERT ON inventory.stock_commitment
    FOR EACH ROW EXECUTE FUNCTION inventory.validate_stock_commitment();

CREATE FUNCTION inventory.validate_commitment_release() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE commitment inventory.stock_commitment%ROWTYPE;
BEGIN
    SELECT * INTO commitment FROM inventory.stock_commitment WHERE operation_id = NEW.commitment_operation;
    IF NOT FOUND OR NEW.operation_id = NEW.commitment_operation OR NEW.recorded_at < commitment.recorded_at THEN
        RAISE EXCEPTION 'Commitment release requires exact original evidence' USING ERRCODE = '23514';
    END IF;
    PERFORM 1 FROM inventory.stock_initialization
      WHERE variant_reference = commitment.variant_reference AND location_reference = commitment.location_reference
      FOR UPDATE;
    IF NOT FOUND OR NOT EXISTS (SELECT 1 FROM inventory.reservation_time t
        WHERE t.variant_reference = commitment.variant_reference AND t.location_reference = commitment.location_reference
          AND t.observed_at = NEW.recorded_at) THEN
        RAISE EXCEPTION 'Commitment release requires exact Stock and ordered time' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER commitment_release_binding BEFORE INSERT ON inventory.stock_commitment_release
    FOR EACH ROW EXECUTE FUNCTION inventory.validate_commitment_release();

CREATE FUNCTION inventory.active_obligations(variant TEXT, location TEXT, observed TIMESTAMPTZ)
RETURNS SETOF BIGINT LANGUAGE sql STABLE AS $$
    SELECT creation.quantity FROM inventory.reservation_operation creation
    WHERE creation.variant_reference = variant AND creation.location_reference = location
      AND creation.action = 'RESERVE' AND creation.expires_at > observed
      AND NOT EXISTS (SELECT 1 FROM inventory.reservation_operation effect
                        WHERE effect.creation_operation = creation.operation_id)
      AND NOT EXISTS (SELECT 1 FROM inventory.stock_commitment c
                        WHERE c.creation_operation = creation.operation_id)
    UNION ALL
    SELECT c.quantity FROM inventory.stock_commitment c
    WHERE c.variant_reference = variant AND c.location_reference = location
      AND NOT EXISTS (SELECT 1 FROM inventory.stock_commitment_release r
                        WHERE r.commitment_operation = c.operation_id)
$$;

CREATE OR REPLACE FUNCTION inventory.validate_reservation_operation() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE on_hand BIGINT;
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
        SELECT SUM(obligation) FROM inventory.active_obligations(
            NEW.variant_reference, NEW.location_reference, NEW.recorded_at) AS obligation
    ), 0) > on_hand THEN
        RAISE EXCEPTION 'Reservation exceeds on-hand Stock' USING ERRCODE = '23514';
    END IF;
    IF NEW.action = 'RELEASE' AND (
        NOT EXISTS (SELECT 1 FROM inventory.reservation_operation creation
                     WHERE creation.operation_id = NEW.creation_operation AND creation.action = 'RESERVE'
                       AND NEW.recorded_at >= creation.recorded_at)
        OR EXISTS (SELECT 1 FROM inventory.stock_commitment c WHERE c.creation_operation = NEW.creation_operation)
    ) THEN
        RAISE EXCEPTION 'Reservation release requires a previously created, unconverted reservation' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
