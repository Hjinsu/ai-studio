-- V2-05C AI engine switch (user approval 2026-12-08). The Worker keeps its two slots: CLAUDE is the author slot and
-- CODEX the reviewer slot, as before. Which AI actually ran a slot is recorded separately, so a slot can be run by the
-- other AI when one is unavailable. Existing rows are not changed: a NULL engine means the slot's own AI (V22-V27).

ALTER TABLE worker_run
    ADD COLUMN engine VARCHAR(8) NULL AFTER role,
    ADD CONSTRAINT ck_wr_engine CHECK (engine IS NULL OR engine IN ('CLAUDE', 'CODEX')),
    DROP CONSTRAINT ck_wr_exit,
    ADD CONSTRAINT ck_wr_exit CHECK (exit_class IS NULL OR exit_class IN ('OK', 'FAILED', 'TIMEOUT', 'START_FAILED',
        'OUTPUT_LIMIT', 'USAGE_LIMIT'));

-- Existing grants keep the fixed Claude-author/Codex-review pairing; new grants take the configured default.
ALTER TABLE request_automation_grant
    ADD COLUMN engine_mode VARCHAR(12) NOT NULL DEFAULT 'HYBRID',
    ADD CONSTRAINT ck_rag_engine_mode CHECK (engine_mode IN ('AUTO', 'HYBRID', 'CLAUDE_ONLY', 'CODEX_ONLY'));

-- The AIs a person approved for REAL runs; NULL is the V25 approval of both.
ALTER TABLE worker_automation_feature
    ADD COLUMN engines VARCHAR(16) NULL,
    ADD CONSTRAINT ck_waf_engines CHECK (engines IS NULL OR engines IN ('CLAUDE', 'CODEX', 'CLAUDE,CODEX'));

-- Whether an AI may be given work. Only a person or a documented usage-limit response makes it unavailable.
CREATE TABLE ai_engine_status (
    engine VARCHAR(8) NOT NULL PRIMARY KEY,
    state VARCHAR(12) NOT NULL,
    reason VARCHAR(16) NULL,
    note VARCHAR(200) NULL,
    reset_at DATETIME(6) NULL,
    updated_by BIGINT NULL,
    version INT NOT NULL DEFAULT 0,
    updated_at DATETIME(6) NOT NULL DEFAULT UTC_TIMESTAMP(6),
    CONSTRAINT fk_aes_admin FOREIGN KEY (updated_by) REFERENCES admin_user (id),
    CONSTRAINT ck_aes_engine CHECK (engine IN ('CLAUDE', 'CODEX')),
    CONSTRAINT ck_aes_state CHECK (state IN ('AVAILABLE', 'UNAVAILABLE')),
    CONSTRAINT ck_aes_reason CHECK ((state = 'AVAILABLE' AND reason IS NULL AND reset_at IS NULL)
        OR (state = 'UNAVAILABLE' AND reason IN ('OPERATOR', 'USAGE_LIMIT')))
) ENGINE=InnoDB;
INSERT INTO ai_engine_status(engine, state) VALUES ('CLAUDE', 'AVAILABLE'), ('CODEX', 'AVAILABLE');

CREATE TABLE ai_engine_setting (
    id TINYINT NOT NULL PRIMARY KEY,
    default_mode VARCHAR(12) NOT NULL,
    updated_by BIGINT NULL,
    version INT NOT NULL DEFAULT 0,
    updated_at DATETIME(6) NOT NULL DEFAULT UTC_TIMESTAMP(6),
    CONSTRAINT fk_aeset_admin FOREIGN KEY (updated_by) REFERENCES admin_user (id),
    CONSTRAINT ck_aeset_single CHECK (id = 1),
    CONSTRAINT ck_aeset_mode CHECK (default_mode IN ('AUTO', 'HYBRID', 'CLAUDE_ONLY', 'CODEX_ONLY'))
) ENGINE=InnoDB;
INSERT INTO ai_engine_setting(id, default_mode) VALUES (1, 'AUTO');
