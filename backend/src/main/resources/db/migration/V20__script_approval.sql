-- V2-05B ADR-094 (v2-media-3 only): script revisions, independent verdicts and the approval that opens paid stages.
CREATE TABLE production_script_revision (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    production_request_id BIGINT NOT NULL,
    production_step_id BIGINT NOT NULL,
    revision_no INT NOT NULL,
    body_json JSON NOT NULL,
    body_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    evidence_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    cause_verdict_id BIGINT NULL,
    state VARCHAR(20) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT UTC_TIMESTAMP(6),
    CONSTRAINT fk_psv_step FOREIGN KEY (production_request_id, production_step_id)
        REFERENCES production_step (production_request_id, id),
    UNIQUE KEY uk_psv_revision (production_request_id, revision_no),
    UNIQUE KEY uk_psv_cause (cause_verdict_id),
    UNIQUE KEY uk_psv_identity (id, production_request_id, body_sha256),
    CONSTRAINT ck_psv_state CHECK (state IN ('CANDIDATE', 'REVISION_REQUIRED', 'SUPERSEDED', 'APPROVED', 'BLOCKED',
        'HOLD_HUMAN')),
    CONSTRAINT ck_psv_number CHECK (revision_no >= 1 AND (revision_no = 1) = (cause_verdict_id IS NULL)),
    CONSTRAINT ck_psv_body CHECK (BINARY body_sha256 = BINARY SHA2(body_json, 256) AND JSON_TYPE(body_json) = 'OBJECT')
) ENGINE=InnoDB;

CREATE TABLE production_script_verdict (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    script_revision_id BIGINT NOT NULL,
    policy_version VARCHAR(64) NOT NULL,
    reviewer VARCHAR(64) NOT NULL,
    decision VARCHAR(20) NOT NULL,
    score INT NOT NULL,
    payload_json JSON NOT NULL,
    payload_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT UTC_TIMESTAMP(6),
    CONSTRAINT fk_psd_revision FOREIGN KEY (script_revision_id) REFERENCES production_script_revision (id),
    UNIQUE KEY uk_psd_identity (id, script_revision_id),
    UNIQUE KEY uk_psd_condition (script_revision_id, policy_version, reviewer),
    CONSTRAINT ck_psd_decision CHECK (decision IN ('APPROVED', 'REVISION_REQUIRED', 'BLOCKED', 'HOLD_HUMAN',
        'NOT_APPLIED')),
    CONSTRAINT ck_psd_score CHECK (score BETWEEN 0 AND 100),
    CONSTRAINT ck_psd_payload CHECK (BINARY payload_sha256 = BINARY SHA2(payload_json, 256))
) ENGINE=InnoDB;

ALTER TABLE production_script_revision
    ADD CONSTRAINT fk_psv_cause FOREIGN KEY (cause_verdict_id) REFERENCES production_script_verdict (id);

CREATE TABLE production_script_approval (
    production_request_id BIGINT NOT NULL PRIMARY KEY,
    script_revision_id BIGINT NOT NULL,
    verdict_id BIGINT NOT NULL,
    body_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    approved_at DATETIME(6) NOT NULL DEFAULT UTC_TIMESTAMP(6),
    CONSTRAINT fk_psa_revision FOREIGN KEY (script_revision_id, production_request_id, body_sha256)
        REFERENCES production_script_revision (id, production_request_id, body_sha256),
    CONSTRAINT fk_psa_verdict FOREIGN KEY (verdict_id, script_revision_id)
        REFERENCES production_script_verdict (id, script_revision_id),
    UNIQUE KEY uk_psa_revision (script_revision_id)
) ENGINE=InnoDB;

DELIMITER $$
CREATE TRIGGER trg_psv_update BEFORE UPDATE ON production_script_revision FOR EACH ROW
BEGIN
    IF NOT (NEW.id <=> OLD.id AND NEW.production_request_id <=> OLD.production_request_id
            AND NEW.production_step_id <=> OLD.production_step_id AND NEW.revision_no <=> OLD.revision_no
            AND BINARY NEW.body_json <=> BINARY OLD.body_json AND NEW.body_sha256 <=> OLD.body_sha256
            AND NEW.evidence_sha256 <=> OLD.evidence_sha256 AND NEW.cause_verdict_id <=> OLD.cause_verdict_id)
        OR NOT (NEW.state = OLD.state
            OR (OLD.state = 'CANDIDATE' AND NEW.state IN ('REVISION_REQUIRED', 'APPROVED', 'BLOCKED', 'HOLD_HUMAN'))
            OR (OLD.state = 'REVISION_REQUIRED' AND NEW.state = 'SUPERSEDED')) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'script revision is immutable';
    END IF;
END$$

CREATE TRIGGER trg_psd_update BEFORE UPDATE ON production_script_verdict FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'script verdict is immutable';
END$$

CREATE TRIGGER trg_psa_update BEFORE UPDATE ON production_script_approval FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'script approval is immutable';
END$$
DELIMITER ;
