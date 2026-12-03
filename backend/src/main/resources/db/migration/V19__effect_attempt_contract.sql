-- V2-05B ADR-093 (v2-media-3 only): attempt authorizations, adopted verdicts and execution basis.
-- Operations of earlier pipelines keep every new column NULL and their existing rules.
CREATE TABLE media_policy_generation (
    id TINYINT NOT NULL PRIMARY KEY,
    generation BIGINT NOT NULL,
    updated_at DATETIME(6) NOT NULL DEFAULT UTC_TIMESTAMP(6),
    CONSTRAINT ck_mpg CHECK (id = 1 AND generation >= 1)
) ENGINE=InnoDB;

INSERT INTO media_policy_generation (id, generation) VALUES (1, 1);

CREATE TABLE production_effect_authorization (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    production_request_id BIGINT NOT NULL,
    production_step_id BIGINT NOT NULL,
    logical_target VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    kind VARCHAR(24) NOT NULL,
    from_generation INT NOT NULL,
    from_retry INT NOT NULL,
    to_generation INT NOT NULL,
    to_retry INT NOT NULL,
    input_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    previous_operation_id BIGINT NULL,
    basis_type VARCHAR(24) NOT NULL,
    basis_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    basis_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    revision_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    policy_generation BIGINT NOT NULL,
    retry_limit INT NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT UTC_TIMESTAMP(6),
    CONSTRAINT fk_pea_step FOREIGN KEY (production_request_id, production_step_id)
        REFERENCES production_step (production_request_id, id),
    CONSTRAINT fk_pea_previous FOREIGN KEY (previous_operation_id) REFERENCES provider_operation (id),
    UNIQUE KEY uk_pea_to (production_request_id, production_step_id, logical_target, to_generation, to_retry),
    UNIQUE KEY uk_pea_from (production_request_id, production_step_id, logical_target, from_generation, from_retry),
    UNIQUE KEY uk_pea_previous (previous_operation_id),
    UNIQUE KEY uk_pea_basis (production_request_id, basis_type, basis_id, logical_target),
    CONSTRAINT ck_pea_kind CHECK (
        (kind IN ('UNEXECUTED_RETRY', 'QUALITY_RETRY', 'RECOVERY_RETRY') AND to_generation = from_generation
            AND to_retry = from_retry + 1 AND previous_operation_id IS NOT NULL)
        OR (kind = 'INPUT_CHANGE' AND to_generation = from_generation + 1 AND to_retry = 1)),
    CONSTRAINT ck_pea_basis CHECK (
        (kind = 'UNEXECUTED_RETRY' AND basis_type = 'UNEXECUTED_EVIDENCE')
        OR (kind = 'QUALITY_RETRY' AND basis_type = 'VERDICT')
        OR (kind = 'RECOVERY_RETRY' AND basis_type = 'USER_APPROVAL')
        OR (kind = 'INPUT_CHANGE' AND basis_type = 'UPSTREAM_CHANGE')),
    CONSTRAINT ck_pea_numbers CHECK (from_generation >= 1 AND from_retry >= 1 AND retry_limit >= 0
        AND policy_generation >= 1)
) ENGINE=InnoDB;

-- One verdict per (result, revision, policy generation, reviewer); the first recorded one is the adopted one.
CREATE TABLE production_effect_verdict (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    operation_id BIGINT NOT NULL,
    result_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    revision_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    policy_generation BIGINT NOT NULL,
    reviewer VARCHAR(64) COLLATE utf8mb4_bin NOT NULL,
    outcome VARCHAR(12) NOT NULL,
    detail_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT UTC_TIMESTAMP(6),
    CONSTRAINT fk_pev_operation FOREIGN KEY (operation_id) REFERENCES provider_operation (id),
    UNIQUE KEY uk_pev_condition (operation_id, result_sha256, revision_sha256, policy_generation, reviewer),
    CONSTRAINT ck_pev_outcome CHECK (outcome IN ('PASS', 'REJECT', 'UNCERTAIN'))
) ENGINE=InnoDB;

-- What the request currently considers valid. Changed only under the request lock.
CREATE TABLE production_effect_pointer (
    production_request_id BIGINT NOT NULL PRIMARY KEY,
    revision_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    reviewer VARCHAR(64) COLLATE utf8mb4_bin NOT NULL,
    version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT fk_pep_request FOREIGN KEY (production_request_id) REFERENCES production_request (id),
    CONSTRAINT ck_pep CHECK (version >= 1)
) ENGINE=InnoDB;

ALTER TABLE production_request ADD CONSTRAINT ck_pr_attempt_media_limit
    CHECK (pipeline_version <> 'v2-media-3' OR (content_type = 'SHORTS' AND limit_krw <= 3000));

ALTER TABLE provider_operation
    ADD logical_target VARCHAR(128) COLLATE utf8mb4_bin NULL,
    ADD input_generation INT NULL,
    ADD retry_no INT NULL,
    ADD input_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD authorization_id BIGINT NULL,
    ADD policy_generation BIGINT NULL,
    ADD provider_request_id VARCHAR(128) COLLATE utf8mb4_bin NULL,
    ADD provider_state VARCHAR(32) NULL,
    ADD execution_basis VARCHAR(32) NULL,
    ADD basis_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD CONSTRAINT fk_po_authorization FOREIGN KEY (authorization_id) REFERENCES production_effect_authorization (id),
    ADD UNIQUE KEY uk_po_authorization (authorization_id),
    ADD UNIQUE KEY uk_po_attempt (production_request_id, production_step_id, logical_target, input_generation, retry_no),
    ADD CONSTRAINT ck_po_attempt CHECK (
        (logical_target IS NULL AND input_generation IS NULL AND retry_no IS NULL AND input_sha256 IS NULL
            AND authorization_id IS NULL AND policy_generation IS NULL AND provider_request_id IS NULL
            AND provider_state IS NULL AND execution_basis IS NULL AND basis_sha256 IS NULL)
        OR (logical_target IS NOT NULL AND input_generation IS NOT NULL AND input_generation >= 1
            AND retry_no IS NOT NULL AND retry_no >= 1 AND input_sha256 IS NOT NULL
            AND policy_generation IS NOT NULL
            AND ((input_generation = 1 AND retry_no = 1) = (authorization_id IS NULL)))),
    ADD CONSTRAINT ck_po_basis CHECK (
        (execution_basis IS NULL) = (basis_sha256 IS NULL)
        AND (execution_basis IS NULL
            OR (execution_basis = 'NEVER_DISPATCHED' AND dispatched_at IS NULL)
            OR (execution_basis IN ('AUTHORITATIVE_NOT_FOUND', 'DOCUMENTED_REJECTION') AND dispatched_at IS NOT NULL)
            OR (execution_basis IN ('PROVIDER_RESULT', 'BILLING_EVENT') AND dispatched_at IS NOT NULL
                AND provider_request_id IS NOT NULL))),
    ADD CONSTRAINT ck_po_basis_outcome CHECK (logical_target IS NULL OR receipt_outcome IS NULL
        OR (execution_basis IS NOT NULL AND (
            (receipt_outcome = 'NOT_EXECUTED'
                AND execution_basis IN ('NEVER_DISPATCHED', 'AUTHORITATIVE_NOT_FOUND', 'DOCUMENTED_REJECTION'))
            OR (receipt_outcome = 'RESULT_ADOPTED' AND execution_basis = 'PROVIDER_RESULT')
            OR (receipt_outcome = 'EXECUTED_FAILED' AND execution_basis IN ('PROVIDER_RESULT', 'BILLING_EVENT')))));

DELIMITER $$
CREATE TRIGGER trg_provider_operation_attempt BEFORE INSERT ON provider_operation FOR EACH ROW
BEGIN
    IF (NEW.logical_target IS NOT NULL) <> EXISTS (SELECT 1 FROM production_request
            WHERE id = NEW.production_request_id AND pipeline_version = 'v2-media-3')
        OR NEW.execution_basis IS NOT NULL
        OR (NEW.authorization_id IS NOT NULL AND NOT EXISTS (
            SELECT 1 FROM production_effect_authorization a
            WHERE a.id = NEW.authorization_id AND a.production_request_id = NEW.production_request_id
              AND a.production_step_id = NEW.production_step_id AND a.logical_target = NEW.logical_target
              AND a.to_generation = NEW.input_generation AND a.to_retry = NEW.retry_no
              AND a.input_sha256 = NEW.input_sha256)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Invalid effect attempt';
    END IF;
END$$

CREATE OR REPLACE TRIGGER trg_provider_operation_immutable BEFORE UPDATE ON provider_operation FOR EACH ROW
BEGIN
    IF NOT (NEW.id <=> OLD.id AND NEW.production_request_id <=> OLD.production_request_id
            AND NEW.production_step_id <=> OLD.production_step_id AND NEW.effect_key <=> OLD.effect_key
            AND NEW.request_hash <=> OLD.request_hash AND NEW.reservation_id <=> OLD.reservation_id)
            OR (OLD.dispatched_at IS NOT NULL AND NOT (NEW.dispatched_at <=> OLD.dispatched_at))
            OR (OLD.evidence_hash IS NOT NULL AND NOT (NEW.evidence_hash <=> OLD.evidence_hash
                AND BINARY NEW.evidence_json <=> BINARY OLD.evidence_json))
            OR (OLD.receipt_at IS NOT NULL AND NOT (NEW.receipt_at <=> OLD.receipt_at
                AND NEW.receipt_event_id <=> OLD.receipt_event_id AND NEW.receipt_outcome <=> OLD.receipt_outcome))
            OR (OLD.applied_at IS NOT NULL AND NOT (NEW.applied_at <=> OLD.applied_at)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'provider operation evidence and receipt are immutable';
    END IF;
    IF NOT (NEW.logical_target <=> OLD.logical_target AND NEW.input_generation <=> OLD.input_generation
            AND NEW.retry_no <=> OLD.retry_no AND NEW.input_sha256 <=> OLD.input_sha256
            AND NEW.authorization_id <=> OLD.authorization_id AND NEW.policy_generation <=> OLD.policy_generation)
            OR (OLD.provider_request_id IS NOT NULL AND NOT (NEW.provider_request_id <=> OLD.provider_request_id))
            OR (OLD.execution_basis IS NOT NULL AND NOT (NEW.execution_basis <=> OLD.execution_basis
                AND NEW.basis_sha256 <=> OLD.basis_sha256)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'effect attempt identity and basis are immutable';
    END IF;
    IF OLD.logical_target IS NOT NULL AND (NEW.status = 'SETTLED' OR NEW.evidence_hash IS NOT NULL)
            AND NEW.execution_basis IS NULL THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'effect attempt has no execution basis';
    END IF;
END$$

CREATE TRIGGER trg_effect_authorization_immutable BEFORE UPDATE ON production_effect_authorization FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'effect authorization is immutable';
END$$

CREATE TRIGGER trg_effect_verdict_immutable BEFORE UPDATE ON production_effect_verdict FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'effect verdict is immutable';
END$$
DELIMITER ;
