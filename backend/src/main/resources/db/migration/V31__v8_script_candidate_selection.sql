-- Allow selecting an earlier V8 draft while preserving the original verdict.
DELIMITER $$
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
            OR (OLD.state = 'SUPERSEDED' AND OLD.policy_version = 'script-verdict-3' AND NEW.state = 'APPROVED'
                AND EXISTS (SELECT 1 FROM production_script_verdict v WHERE v.script_revision_id = OLD.id
                    AND v.policy_version = 'script-selection-1' AND v.reviewer = 'system' AND v.decision = 'APPROVED'))
            OR (OLD.state = 'REVISION_REQUIRED' AND NEW.state IN ('SUPERSEDED', 'HOLD_HUMAN'))) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'script revision is immutable';
    END IF;
END$$
DELIMITER ;
