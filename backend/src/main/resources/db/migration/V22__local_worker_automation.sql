-- V2-05C: the local Worker carries a user-started v2-media-3 request through its file exchanges (design 3-3, 4-2,
-- 4-4). Only the FAKE mode exists: no subscription CLI and no paid call can run through these tables. Rules of earlier
-- pipelines and of the user-run Worker command are unchanged.

-- The request start is the approval of its automatic progress (design 3-3). REVOKED and COMPLETED are final.
CREATE TABLE request_automation_grant (
    production_request_id BIGINT NOT NULL PRIMARY KEY,
    mode VARCHAR(8) NOT NULL,
    state VARCHAR(12) NOT NULL,
    reason VARCHAR(64) NULL,
    version INT NOT NULL DEFAULT 0,
    started_by BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT UTC_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT UTC_TIMESTAMP(6),
    CONSTRAINT fk_rag_request FOREIGN KEY (production_request_id) REFERENCES production_request (id),
    CONSTRAINT ck_rag_mode CHECK (mode IN ('FAKE')),
    CONSTRAINT ck_rag_state CHECK (state IN ('ACTIVE', 'PAUSED', 'REVOKED', 'COMPLETED')),
    CONSTRAINT ck_rag_reason CHECK ((state = 'PAUSED') = (reason IS NOT NULL) OR state IN ('REVOKED', 'COMPLETED'))
) ENGINE=InnoDB;

-- One row per request and logical task. The counters only grow (design 4-4, C-RV-05); new revisions, inputs, leases,
-- exchanges and restarts never reset them. The limit is frozen when the task is first seen.
CREATE TABLE worker_task (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    production_request_id BIGINT NOT NULL,
    task VARCHAR(16) NOT NULL,
    failure_no INT NOT NULL DEFAULT 0,
    wait_no INT NOT NULL DEFAULT 0,
    failure_limit INT NOT NULL,
    version INT NOT NULL DEFAULT 0,
    CONSTRAINT fk_wt_request FOREIGN KEY (production_request_id) REFERENCES production_request (id),
    UNIQUE KEY uk_wt_task (production_request_id, task),
    CONSTRAINT ck_wt_task CHECK (task IN ('DISCOVER', 'RESEARCH', 'SCRIPT', 'SCENES', 'EDIT')),
    CONSTRAINT ck_wt_counts CHECK (failure_no >= 0 AND wait_no >= 0 AND failure_limit BETWEEN 0 AND 3)
) ENGINE=InnoDB;

-- One CLI run intent per role and exchange (design 4-4). The adopted result is applied once by the existing exchange
-- rules; a run never decides money.
CREATE TABLE worker_run (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    production_request_id BIGINT NOT NULL,
    worker_task_id BIGINT NOT NULL,
    job_id BIGINT NOT NULL,
    exchange_attempt INT NOT NULL,
    lease_epoch BIGINT NOT NULL,
    role VARCHAR(8) NOT NULL,
    worker_instance CHAR(36) NOT NULL,
    state VARCHAR(12) NOT NULL,
    exit_class VARCHAR(16) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT UTC_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT UTC_TIMESTAMP(6),
    CONSTRAINT fk_wr_request FOREIGN KEY (production_request_id) REFERENCES production_request (id),
    CONSTRAINT fk_wr_task FOREIGN KEY (worker_task_id) REFERENCES worker_task (id),
    UNIQUE KEY uk_wr_run (job_id, exchange_attempt, lease_epoch, role),
    CONSTRAINT ck_wr_role CHECK (role IN ('CLAUDE', 'CODEX')),
    CONSTRAINT ck_wr_state CHECK (state IN ('AUTHORIZED', 'STARTING', 'RUNNING', 'EXITED', 'PUBLISHED', 'ADOPTED',
        'REJECTED', 'SUPERSEDED', 'CANCELLED', 'UNCONFIRMED')),
    CONSTRAINT ck_wr_exit CHECK (exit_class IS NULL OR exit_class IN ('OK', 'FAILED', 'TIMEOUT', 'START_FAILED',
        'OUTPUT_LIMIT'))
) ENGINE=InnoDB;
