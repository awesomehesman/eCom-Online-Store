-- Committed Product-owned operation and audit facts. Existing observations confer no authority.
-- publication_generation tracks representation-driven changes.
-- acceptance_epoch tracks acceptance renewal independently of content changes.
ALTER TABLE product.product ADD COLUMN publication_generation BIGINT NOT NULL DEFAULT 0;
ALTER TABLE product.product ADD COLUMN acceptance_epoch BIGINT NOT NULL DEFAULT 0;

CREATE FUNCTION product.advance_publication_generation() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.lifecycle IS DISTINCT FROM OLD.lifecycle
        OR NEW.representation_revision IS DISTINCT FROM OLD.representation_revision THEN
        NEW.publication_generation := OLD.publication_generation + 1;
    ELSE
        NEW.publication_generation := OLD.publication_generation;
    END IF;
    -- Do NOT touch acceptance_epoch here - let explicit updates (like RENEW_EPOCH) change it
    -- and let no-change updates preserve it naturally via PostgreSQL's default behavior
    RETURN NEW;
END;
$$;
CREATE TRIGGER publication_generation BEFORE UPDATE ON product.product
    FOR EACH ROW EXECUTE FUNCTION product.advance_publication_generation();

CREATE TABLE product.publication_operation (
    operation_id UUID PRIMARY KEY,
    product_id TEXT COLLATE "C" NOT NULL REFERENCES product.product(product_id),
    revision TEXT COLLATE "C" NOT NULL CHECK (revision ~ '^v1_[0-9a-f]{64}$'),
    generation BIGINT NOT NULL,
    acceptance_epoch BIGINT NOT NULL DEFAULT 0,
    action TEXT NOT NULL CHECK (action IN ('ACCEPT', 'PUBLISH', 'INVALIDATE', 'WITHDRAW', 'UNPUBLISH', 'RENEW_EPOCH')),
    actor_id UUID NOT NULL,
    approver_id UUID CHECK (approver_id <> actor_id),
    independent_approval_required BOOLEAN NOT NULL,
    CHECK (NOT independent_approval_required OR approver_id IS NOT NULL),
    correlation TEXT NOT NULL CHECK (correlation ~ '^[A-Za-z0-9._-]{1,128}$'),
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    evidence JSONB,
    target_id UUID,
    UNIQUE (operation_id, product_id, revision),
    FOREIGN KEY (target_id, product_id, revision)
        REFERENCES product.publication_operation(operation_id, product_id, revision),
    CHECK ((action = 'ACCEPT') = (evidence IS NOT NULL)),
    CHECK ((action NOT IN ('ACCEPT')) = (target_id IS NOT NULL)),
    CHECK (operation_id IS DISTINCT FROM target_id)
);
CREATE INDEX publication_operation_scope
    ON product.publication_operation(product_id, revision, generation, acceptance_epoch, action);
-- Unique acceptance per (product, revision, generation, acceptance_epoch) allows renewal via epoch advancement
CREATE UNIQUE INDEX publication_single_acceptance
    ON product.publication_operation(product_id, revision, generation, acceptance_epoch) WHERE action = 'ACCEPT';
CREATE UNIQUE INDEX publication_single_effect
    ON product.publication_operation(target_id, action) WHERE action NOT IN ('ACCEPT');
CREATE TRIGGER publication_operation_immutable BEFORE UPDATE OR DELETE
    ON product.publication_operation FOR EACH ROW EXECUTE FUNCTION product.preserve_evidence_history();
CREATE TRIGGER publication_operation_no_truncate BEFORE TRUNCATE
    ON product.publication_operation FOR EACH STATEMENT EXECUTE FUNCTION product.preserve_evidence_history();

-- Update the parent tuple even when only evidence changes. A concurrent repeatable-read
-- observer with an older snapshot then fails rather than locking and reading stale evidence.
CREATE FUNCTION product.order_publication_operation() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE
    current_epoch BIGINT;
BEGIN
    IF NEW.action = 'RENEW_EPOCH' THEN
        IF NOT EXISTS (
            SELECT 1 FROM product.publication_operation accept
            WHERE accept.operation_id = NEW.target_id
              AND accept.product_id = NEW.product_id AND accept.revision = NEW.revision
              AND accept.acceptance_epoch = NEW.acceptance_epoch AND accept.action = 'ACCEPT'
              AND EXISTS (
                  SELECT 1 FROM product.publication_operation effect
                  WHERE effect.target_id = accept.operation_id AND effect.action IN ('INVALIDATE', 'WITHDRAW')
              )
        ) THEN
            RAISE EXCEPTION 'Epoch renewal requires the exact invalidated or withdrawn acceptance at current epoch'
                USING ERRCODE = '23514';
        END IF;

        UPDATE product.product SET acceptance_epoch = acceptance_epoch + 1
          WHERE product_id = NEW.product_id AND representation_revision = NEW.revision
            AND publication_generation = NEW.generation AND acceptance_epoch = NEW.acceptance_epoch
            AND lifecycle = 'DRAFT'
          RETURNING acceptance_epoch INTO current_epoch;
        IF NOT FOUND THEN
            RAISE EXCEPTION 'Epoch renewal requires current DRAFT Product scope' USING ERRCODE = '23514';
        END IF;
        NEW.acceptance_epoch := current_epoch;
        RETURN NEW;
    END IF;

    -- Standard operation ordering with action-specific lifecycle constraints:
    -- ACCEPT: requires DRAFT (pre-acceptance state)
    -- PUBLISH: requires PUBLISHED (post-transition state - Java transitions before INSERT)
    -- UNPUBLISH: requires PUBLISHED (pre-transition state, trigger transitions to DRAFT)
    -- WITHDRAW/INVALIDATE: no lifecycle constraint (can happen at any lifecycle)
    UPDATE product.product SET publication_generation = publication_generation
      WHERE product_id = NEW.product_id AND representation_revision = NEW.revision
        AND publication_generation = NEW.generation
        AND acceptance_epoch = NEW.acceptance_epoch
        AND (NEW.action NOT IN ('ACCEPT') OR lifecycle = 'DRAFT')
        AND (NEW.action NOT IN ('PUBLISH', 'UNPUBLISH') OR lifecycle = 'PUBLISHED');
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Publication operation requires current Product scope' USING ERRCODE = '23514';
    END IF;
    
    -- UNPUBLISH transitions lifecycle back to DRAFT after verification
    IF NEW.action = 'UNPUBLISH' THEN
        UPDATE product.product SET lifecycle = 'DRAFT'
          WHERE product_id = NEW.product_id AND representation_revision = NEW.revision
            AND lifecycle = 'PUBLISHED';
        IF NOT FOUND THEN
            RAISE EXCEPTION 'Unpublish requires PUBLISHED Product' USING ERRCODE = '23514';
        END IF;
    END IF;
    
    IF NEW.target_id IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM product.publication_operation
         WHERE operation_id = NEW.target_id AND action = 'ACCEPT'
           AND (NEW.action NOT IN ('PUBLISH', 'UNPUBLISH') OR generation = NEW.generation - 1)
    ) THEN
        RAISE EXCEPTION 'Publication operation requires acceptance target' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER publication_operation_order BEFORE INSERT ON product.publication_operation
    FOR EACH ROW EXECUTE FUNCTION product.order_publication_operation();

-- Independent usage-rights acceptance withdrawal tracking
ALTER TABLE product.product_image_evidence_withdrawal
    ADD COLUMN usage_rights_acceptance_id UUID NULL;

-- Update the exactly-one-target constraint to include the new column
ALTER TABLE product.product_image_evidence_withdrawal
    DROP CONSTRAINT product_image_evidence_withdrawal_exactly_one_target;
ALTER TABLE product.product_image_evidence_withdrawal
    ADD CONSTRAINT product_image_evidence_withdrawal_exactly_one_target CHECK (
        (CASE WHEN technical_check_id IS NOT NULL THEN 1 ELSE 0 END
       + CASE WHEN malware_observation_id IS NOT NULL THEN 1 ELSE 0 END
       + CASE WHEN binding_id IS NOT NULL THEN 1 ELSE 0 END
       + CASE WHEN usage_rights_acceptance_id IS NOT NULL THEN 1 ELSE 0 END) = 1
    );

-- Partial unique index to prevent duplicate withdrawal of the same rights acceptance
CREATE UNIQUE INDEX product_image_evidence_withdrawal_rights_unique
    ON product.product_image_evidence_withdrawal (usage_rights_acceptance_id)
    WHERE usage_rights_acceptance_id IS NOT NULL;

-- Product-owned relational reference for usage-rights acceptances.
-- Each rights acceptance in evidence is recorded with exact Product ownership.
-- This enables rights withdrawals to participate in the Product ordering boundary.
CREATE TABLE product.product_usage_rights_acceptance (
    acceptance_id UUID PRIMARY KEY,
    product_id TEXT COLLATE "C" NOT NULL REFERENCES product.product(product_id),
    revision TEXT COLLATE "C" NOT NULL CHECK (revision ~ '^v1_[0-9a-f]{64}$'),
    media_association_id TEXT COLLATE "C" NOT NULL CHECK (media_association_id <> ''),
    publication_acceptance_id UUID NOT NULL,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (acceptance_id, product_id, revision),
    FOREIGN KEY (publication_acceptance_id, product_id, revision)
        REFERENCES product.publication_operation(operation_id, product_id, revision)
);
CREATE INDEX product_usage_rights_acceptance_lookup
    ON product.product_usage_rights_acceptance(product_id, revision, media_association_id);

-- Immutability protection for rights acceptance references
CREATE TRIGGER product_usage_rights_acceptance_immutable
    BEFORE UPDATE OR DELETE ON product.product_usage_rights_acceptance
    FOR EACH ROW EXECUTE FUNCTION product.preserve_evidence_history();
CREATE TRIGGER product_usage_rights_acceptance_no_truncate
    BEFORE TRUNCATE ON product.product_usage_rights_acceptance
    FOR EACH STATEMENT EXECUTE FUNCTION product.preserve_evidence_history();

-- Foreign key from withdrawal to rights acceptance (optional - only for rights withdrawals)
ALTER TABLE product.product_image_evidence_withdrawal
    ADD CONSTRAINT product_image_evidence_withdrawal_rights_fk
    FOREIGN KEY (usage_rights_acceptance_id)
    REFERENCES product.product_usage_rights_acceptance(acceptance_id);

-- A V15 withdrawal remains supporting evidence. Serialize it with reliance so a
-- committed withdrawal of a referenced observation cannot be missed by a reader.
-- Rights withdrawals now resolve through the Product-owned rights acceptance table.
CREATE FUNCTION product.order_publication_supporting_withdrawal() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE
    resolved_product TEXT;
BEGIN
    -- Resolve the owning Product for this withdrawal target
    SELECT INTO resolved_product COALESCE(
        (SELECT product_id FROM product.product_image_association_binding WHERE binding_id = NEW.binding_id),
        (SELECT product_id FROM product.product_image_security_check WHERE check_id = NEW.technical_check_id),
        (SELECT product_id FROM product.product_image_malware_observation WHERE observation_id = NEW.malware_observation_id),
        (SELECT product_id FROM product.product_usage_rights_acceptance WHERE acceptance_id = NEW.usage_rights_acceptance_id)
    );
    
    -- Reject withdrawal with unknown or unresolvable target
    IF resolved_product IS NULL THEN
        RAISE EXCEPTION 'Withdrawal target does not resolve to any Product' USING ERRCODE = '23503';
    END IF;
    
    -- Acquire the Product ordering boundary
    UPDATE product.product SET publication_generation = publication_generation
    WHERE product_id = resolved_product;
    
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Withdrawal Product ordering boundary unavailable' USING ERRCODE = '23514';
    END IF;
    
    RETURN NEW;
END;
$$;
CREATE TRIGGER publication_supporting_withdrawal_order
    BEFORE INSERT ON product.product_image_evidence_withdrawal
    FOR EACH ROW EXECUTE FUNCTION product.order_publication_supporting_withdrawal();
