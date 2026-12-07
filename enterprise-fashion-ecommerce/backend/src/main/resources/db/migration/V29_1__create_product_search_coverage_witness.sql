-- A single Product-owned committed observation identity for controlled Price Search.
CREATE TABLE product.search_coverage_witness (
    singleton BOOLEAN PRIMARY KEY CHECK (singleton),
    incarnation UUID NOT NULL CHECK (incarnation <> '00000000-0000-0000-0000-000000000000'),
    generation BIGINT NOT NULL CHECK (generation >= 0)
);

INSERT INTO product.search_coverage_witness VALUES (TRUE, gen_random_uuid(), 0);

CREATE FUNCTION product.lock_search_coverage_witness() RETURNS void
LANGUAGE plpgsql AS $$
DECLARE
    prior_timeout text := current_setting('lock_timeout');
    limited boolean;
BEGIN
    SELECT setting::integer = 0 OR setting::integer > 500 INTO STRICT limited
        FROM pg_settings WHERE name = 'lock_timeout';
    IF limited THEN
        PERFORM set_config('lock_timeout', '500ms', true);
    END IF;
    PERFORM 1 FROM product.search_coverage_witness
        WHERE singleton AND generation < 9223372036854775807 FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Product search coverage witness unavailable' USING ERRCODE = '23514';
    END IF;
    -- Bound only singleton acquisition and retain a caller's shorter timeout.
    IF limited THEN
        PERFORM set_config('lock_timeout', prior_timeout, true);
    END IF;
END;
$$;

CREATE FUNCTION product.guard_search_coverage_write() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'TRUNCATE' THEN
        RAISE EXCEPTION 'Product search coverage requires row-level mutation evidence' USING ERRCODE = '23514';
    END IF;
    PERFORM product.lock_search_coverage_witness();
    RETURN NULL;
END;
$$;

CREATE FUNCTION product.advance_search_coverage_witness() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM changed_rows) THEN
        UPDATE product.search_coverage_witness
            SET generation = generation + 1
            WHERE singleton AND generation < 9223372036854775807;
        IF NOT FOUND THEN
            RAISE EXCEPTION 'Product search coverage witness unavailable' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NULL;
END;
$$;

CREATE FUNCTION product.protect_search_coverage_witness() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    -- Trigger-driven Product operations may nest more deeply than direct DML.
    IF TG_OP = 'UPDATE' THEN
        IF pg_trigger_depth() >= 2
            AND NEW.singleton IS NOT DISTINCT FROM OLD.singleton
            AND NEW.incarnation IS NOT DISTINCT FROM OLD.incarnation
            AND NEW.generation = OLD.generation + 1 THEN
            RETURN NEW;
        END IF;
    END IF;
    RAISE EXCEPTION 'Product search coverage identity is protected' USING ERRCODE = '23514';
END;
$$;

CREATE TRIGGER protect_search_coverage_rows BEFORE INSERT OR UPDATE OR DELETE
    ON product.search_coverage_witness FOR EACH ROW EXECUTE FUNCTION product.protect_search_coverage_witness();
CREATE TRIGGER protect_search_coverage_truncate BEFORE TRUNCATE
    ON product.search_coverage_witness FOR EACH STATEMENT EXECUTE FUNCTION product.protect_search_coverage_witness();

DO $$
DECLARE
    covered_table text;
BEGIN
    FOREACH covered_table IN ARRAY ARRAY[
        'product', 'product_variant', 'product_media', 'publication_operation',
        'product_usage_rights_acceptance', 'product_image_association_binding', 'product_image_evidence_withdrawal'
    ] LOOP
        EXECUTE format('CREATE TRIGGER search_coverage_lock BEFORE INSERT OR UPDATE OR DELETE OR TRUNCATE
            ON product.%I FOR EACH STATEMENT EXECUTE FUNCTION product.guard_search_coverage_write()', covered_table);
        EXECUTE format('CREATE TRIGGER search_coverage_insert AFTER INSERT ON product.%I
            REFERENCING NEW TABLE AS changed_rows FOR EACH STATEMENT
            EXECUTE FUNCTION product.advance_search_coverage_witness()', covered_table);
        EXECUTE format('CREATE TRIGGER search_coverage_update AFTER UPDATE ON product.%I
            REFERENCING NEW TABLE AS changed_rows FOR EACH STATEMENT
            EXECUTE FUNCTION product.advance_search_coverage_witness()', covered_table);
        EXECUTE format('CREATE TRIGGER search_coverage_delete AFTER DELETE ON product.%I
            REFERENCING OLD TABLE AS changed_rows FOR EACH STATEMENT
            EXECUTE FUNCTION product.advance_search_coverage_witness()', covered_table);
    END LOOP;
END;
$$;
