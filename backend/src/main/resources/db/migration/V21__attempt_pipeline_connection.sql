-- V2-05B (v2-media-3): connect the user-run Worker exchange, media items and assets, human holds and rollback holds.
-- Rules of earlier pipelines are unchanged.
CREATE TABLE production_hold_decision (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    production_request_id BIGINT NOT NULL,
    hold_code VARCHAR(64) NOT NULL,
    subject_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    decision VARCHAR(16) NOT NULL,
    actor_id BIGINT NOT NULL,
    reason VARCHAR(500) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT UTC_TIMESTAMP(6),
    CONSTRAINT fk_phd_request FOREIGN KEY (production_request_id) REFERENCES production_request (id),
    UNIQUE KEY uk_phd_subject (production_request_id, hold_code, subject_sha256),
    CONSTRAINT ck_phd_decision CHECK (decision IN ('APPROVE', 'REJECT'))
) ENGINE=InnoDB;

-- What a held step waits for; replaced by the next hold of the request.
CREATE TABLE production_hold (
    production_request_id BIGINT NOT NULL PRIMARY KEY,
    production_step_id BIGINT NOT NULL,
    hold_code VARCHAR(64) NOT NULL,
    subject_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    subject_ref VARCHAR(160) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT UTC_TIMESTAMP(6),
    CONSTRAINT fk_ph_step FOREIGN KEY (production_request_id, production_step_id)
        REFERENCES production_step (production_request_id, id)
) ENGINE=InnoDB;

-- Why spending of a request is blocked (V2-05B 25-5). A cause is released on its own, never as a side effect.
CREATE TABLE production_spending_hold (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    production_request_id BIGINT NOT NULL,
    cause VARCHAR(32) NOT NULL,
    rollback_id VARCHAR(64) NOT NULL,
    previous_blocked BOOLEAN NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT UTC_TIMESTAMP(6),
    released_at DATETIME(6) NULL,
    CONSTRAINT fk_psh_request FOREIGN KEY (production_request_id) REFERENCES production_request (id),
    UNIQUE KEY uk_psh_cause (production_request_id, cause, rollback_id),
    CONSTRAINT ck_psh_cause CHECK ((cause = 'ROLLBACK' AND rollback_id <> '')
        OR (cause = 'COST_EVIDENCE' AND rollback_id = ''))
) ENGINE=InnoDB;

-- A verdict counts only for the revision submitted with the same issued exchange, by its reviewer and policy.
ALTER TABLE production_script_revision
    ADD exchange_ref VARCHAR(64) NOT NULL,
    ADD reviewer VARCHAR(64) NOT NULL,
    ADD policy_version VARCHAR(64) NOT NULL;

-- Revisions stored before this column keep their history; no issued exchange has a name of this form (II-RV-05).
UPDATE production_script_revision SET exchange_ref = CONCAT('v20:', id), reviewer = 'v20', policy_version = 'v20';

ALTER TABLE production_script_revision
    ADD UNIQUE KEY uk_psv_exchange (production_request_id, exchange_ref);

DELIMITER $$
CREATE TRIGGER trg_phd_update BEFORE UPDATE ON production_hold_decision FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'hold decision is immutable';
END$$

CREATE TRIGGER trg_psh_update BEFORE UPDATE ON production_spending_hold FOR EACH ROW
BEGIN
    IF NOT (NEW.id <=> OLD.id AND NEW.production_request_id <=> OLD.production_request_id AND NEW.cause <=> OLD.cause
            AND NEW.rollback_id <=> OLD.rollback_id AND NEW.previous_blocked <=> OLD.previous_blocked
            AND NEW.created_at <=> OLD.created_at)
        OR (OLD.released_at IS NOT NULL AND NOT (NEW.released_at <=> OLD.released_at)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'spending hold is immutable';
    END IF;
END$$

-- A person may decide a held script: approve it or end it.
CREATE OR REPLACE TRIGGER trg_psv_update BEFORE UPDATE ON production_script_revision FOR EACH ROW
BEGIN
    IF NOT (NEW.id <=> OLD.id AND NEW.production_request_id <=> OLD.production_request_id
            AND NEW.production_step_id <=> OLD.production_step_id AND NEW.revision_no <=> OLD.revision_no
            AND BINARY NEW.body_json <=> BINARY OLD.body_json AND NEW.body_sha256 <=> OLD.body_sha256
            AND NEW.evidence_sha256 <=> OLD.evidence_sha256 AND NEW.cause_verdict_id <=> OLD.cause_verdict_id
            AND NEW.exchange_ref <=> OLD.exchange_ref AND NEW.reviewer <=> OLD.reviewer
            AND NEW.policy_version <=> OLD.policy_version)
        OR NOT (NEW.state = OLD.state
            OR (OLD.state = 'CANDIDATE' AND NEW.state IN ('REVISION_REQUIRED', 'APPROVED', 'BLOCKED', 'HOLD_HUMAN'))
            OR (OLD.state = 'HOLD_HUMAN' AND NEW.state IN ('APPROVED', 'BLOCKED'))
            OR (OLD.state = 'REVISION_REQUIRED' AND NEW.state = 'SUPERSEDED')) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'script revision is immutable';
    END IF;
END$$

CREATE OR REPLACE TRIGGER trg_pwe_insert BEFORE INSERT ON production_worker_exchange FOR EACH ROW
BEGIN
    IF NEW.draft_sha256 IS NOT NULL OR NEW.result_sha256 IS NOT NULL OR NEW.applied_at IS NOT NULL
        OR NOT EXISTS (
            SELECT 1 FROM production_step s JOIN production_request r ON r.id = s.production_request_id
            WHERE s.id = NEW.production_step_id AND r.id = NEW.production_request_id
                AND r.pipeline_version IN ('v2-media-2', 'v2-media-3')
                AND s.stage IN ('DISCOVER','RESEARCH','SCRIPT','SCENES')
                AND s.status = 'RUNNING' AND s.attempts = NEW.attempt_no
                AND r.lease_epoch = NEW.issued_epoch AND r.lease_until > UTC_TIMESTAMP(6)
                AND r.cancel_requested_at IS NULL
                AND (r.selection_hash <=> NEW.selection_sha256)
                AND ((s.stage = 'DISCOVER') = (NEW.selection_sha256 IS NULL))
        ) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Invalid worker exchange owner';
    END IF;
END$$

-- v2-media-3 SCRIPT: the exchange result is the verdict, so the stored body is the reviewed draft, once approved.
CREATE OR REPLACE TRIGGER trg_psr_owner BEFORE INSERT ON production_stage_result FOR EACH ROW
BEGIN
    IF NEW.operation_id IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM provider_operation o JOIN production_step s ON s.id = o.production_step_id
        WHERE o.id = NEW.operation_id AND o.production_request_id = NEW.request_id
            AND o.production_step_id = NEW.step_id AND s.stage IN ('RESEARCH', 'SCRIPT', 'SCENES')
    ) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Stage result operation owner mismatch';
    END IF;
    IF NEW.worker_exchange_id IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM production_worker_exchange w
        JOIN production_request r ON r.id = w.production_request_id
        JOIN production_step s ON s.id = w.production_step_id AND s.production_request_id = r.id
        WHERE w.id = NEW.worker_exchange_id AND r.id = NEW.request_id AND s.id = NEW.step_id
            AND NOT (r.pipeline_version = 'v2-media-3' AND s.stage = 'SCRIPT')
            AND s.stage IN ('RESEARCH', 'SCRIPT', 'SCENES') AND s.attempts = w.attempt_no
            AND r.lease_epoch = w.issued_epoch AND r.lease_until > UTC_TIMESTAMP(6)
            AND r.cancel_requested_at IS NULL AND (r.selection_hash <=> w.selection_sha256)
            AND w.applied_at IS NOT NULL AND w.input_sha256 = NEW.input_hash
            AND NEW.body_json IS NOT NULL AND NEW.validation_json IS NOT NULL
            AND w.result_sha256 = NEW.body_hash
    ) AND NOT EXISTS (
        SELECT 1 FROM production_worker_exchange w
        JOIN production_request r ON r.id = w.production_request_id
        JOIN production_step s ON s.id = w.production_step_id AND s.production_request_id = r.id
        JOIN production_script_approval a ON a.production_request_id = r.id
        WHERE w.id = NEW.worker_exchange_id AND r.id = NEW.request_id AND s.id = NEW.step_id
            AND r.pipeline_version = 'v2-media-3' AND s.stage = 'SCRIPT'
            AND r.cancel_requested_at IS NULL AND (r.selection_hash <=> w.selection_sha256)
            AND w.applied_at IS NOT NULL AND w.input_sha256 = NEW.input_hash
            AND NEW.body_json IS NOT NULL AND NEW.validation_json IS NOT NULL
            AND w.draft_sha256 = NEW.body_hash AND a.body_sha256 = NEW.body_hash
    ) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Stage result worker owner mismatch';
    END IF;
END$$

CREATE OR REPLACE TRIGGER trg_pmi_insert BEFORE INSERT ON production_media_item FOR EACH ROW
BEGIN
    IF NEW.operation_id IS NOT NULL OR NOT EXISTS (
        SELECT 1 FROM production_step s JOIN production_request r ON r.id = s.production_request_id
        WHERE s.id = NEW.production_step_id AND s.production_request_id = NEW.production_request_id
          AND r.pipeline_version IN ('v2-media-1', 'v2-media-2', 'v2-media-3')
          AND stage = IF(NEW.kind = 'PROFILE', 'IMAGE', NEW.kind)
          AND input_generation = NEW.generation
          AND (NEW.kind <> 'PROFILE' OR target_key = 'video')
    ) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Invalid media item owner';
    END IF;
END$$

CREATE OR REPLACE TRIGGER trg_pma_insert BEFORE INSERT ON production_media_asset FOR EACH ROW
BEGIN
    IF NEW.state <> 'STAGED' OR NOT EXISTS (
        SELECT 1 FROM production_media_item i JOIN production_request r ON r.id = i.production_request_id
        WHERE i.id = NEW.item_id AND i.attempt_no = NEW.attempt_no
          AND i.state IN ('ACTIVE', 'PROVEN') AND (
            (i.kind = 'IMAGE' AND NEW.role IN ('SOURCE_IMAGE', 'NORMALIZED_IMAGE')) OR
            (i.kind = 'IMAGE' AND r.pipeline_version IN ('v2-media-2', 'v2-media-3')
                AND NEW.role IN ('SOURCE_VIDEO', 'NORMALIZED_VIDEO')) OR
            (i.kind = 'TTS' AND NEW.role IN ('SOURCE_AUDIO', 'PCM_AUDIO', 'ALIGNMENT')) OR
            (i.kind = 'SUBTITLE' AND NEW.role IN ('ASS', 'SRT')) OR
            (i.kind = 'RENDER' AND NEW.role = 'MP4') OR
            (i.kind = 'METADATA' AND NEW.role = 'MEDIA_METADATA') OR
            (i.kind = 'QC' AND NEW.role IN ('QC_REPORT', 'MANIFEST')))) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Invalid media asset owner';
    END IF;
END$$
DELIMITER ;
