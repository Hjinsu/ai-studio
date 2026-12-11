CREATE TABLE v8_planning_candidate (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    review_run_id BIGINT NOT NULL,
    scope_id BIGINT NOT NULL,
    input_hash CHAR(64) NOT NULL,
    policy_hash CHAR(64) NOT NULL,
    author_hash CHAR(64) NOT NULL,
    review_hash CHAR(64) NOT NULL,
    body_json JSON NOT NULL,
    review_json JSON NOT NULL,
    score INT NULL,
    selected_by_run_id BIGINT NULL,
    CONSTRAINT fk_v8pc_review FOREIGN KEY (review_run_id) REFERENCES worker_run (id),
    CONSTRAINT fk_v8pc_selection FOREIGN KEY (selected_by_run_id) REFERENCES worker_run (id),
    UNIQUE KEY uk_v8pc_review (review_run_id),
    UNIQUE KEY uk_v8pc_selection (selected_by_run_id),
    KEY ix_v8pc_scope (scope_id, input_hash, policy_hash, score, id),
    CHECK (score IS NULL OR score BETWEEN 0 AND 100),
    CHECK (BINARY review_hash = BINARY SHA2(review_json, 256))
) ENGINE=InnoDB;

-- Keep all existing result ownership paths and require a current selection for an older SCENES exchange.
DELIMITER $$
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
    ) AND NOT EXISTS (
        SELECT 1 FROM production_worker_exchange w
        JOIN production_request r ON r.id = w.production_request_id
        JOIN production_step s ON s.id = w.production_step_id AND s.production_request_id = r.id
        JOIN worker_run original ON original.production_request_id = r.id
            AND original.exchange_kind = 'STAGE' AND original.role = 'CODEX' AND original.state = 'ADOPTED'
            AND original.job_id = w.id AND original.exchange_attempt = w.attempt_no AND original.lease_epoch = w.issued_epoch
        JOIN v8_planning_candidate c ON c.review_run_id = original.id AND c.scope_id = s.id
        JOIN worker_run decision ON decision.id = c.selected_by_run_id AND decision.production_request_id = r.id
            AND decision.exchange_kind = 'STAGE' AND decision.role = 'CODEX'
        JOIN production_worker_exchange active ON active.id = decision.job_id
            AND active.production_step_id = s.id AND active.production_request_id = r.id
            AND active.attempt_no = decision.exchange_attempt AND active.issued_epoch = decision.lease_epoch
        WHERE w.id = NEW.worker_exchange_id AND r.id = NEW.request_id AND s.id = NEW.step_id
            AND r.pipeline_version = 'v2-media-3' AND s.stage = 'SCENES' AND s.status = 'RUNNING'
            AND s.attempts = active.attempt_no AND r.lease_epoch = active.issued_epoch
            AND r.lease_until > UTC_TIMESTAMP(6) AND r.cancel_requested_at IS NULL
            AND (r.selection_hash <=> w.selection_sha256) AND (r.selection_hash <=> active.selection_sha256)
            AND w.applied_at IS NOT NULL AND w.attempt_no <= active.attempt_no
            AND BINARY w.input_sha256 = BINARY NEW.input_hash AND BINARY active.input_sha256 = BINARY NEW.input_hash
            AND BINARY c.input_hash = BINARY NEW.input_hash AND BINARY c.author_hash = BINARY w.draft_sha256
            AND BINARY c.review_hash = BINARY w.result_sha256 AND BINARY c.review_hash = BINARY NEW.body_hash
            AND BINARY c.body_json = BINARY NEW.body_json AND NEW.validation_json IS NOT NULL
    ) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Stage result worker owner mismatch';
    END IF;
END$$
DELIMITER ;
