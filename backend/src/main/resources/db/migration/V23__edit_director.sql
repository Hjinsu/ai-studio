-- V2-05C MVP-2: Claude's final edit (design 7-4, 7-5) and the person's resume of a paused automation (design 4-4).
-- Only requests carried by the local Worker use the edit task; earlier requests keep the V2-05B render unchanged.

-- One edit revision of a request. The input (frozen shots, measured events, offered sounds) is hashed by the server;
-- a plan is applied only for the current input, and RENDER renders only the applied plan.
CREATE TABLE production_edit_task (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    production_request_id BIGINT NOT NULL,
    edit_revision INT NOT NULL,
    input_json JSON NOT NULL,
    input_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    state VARCHAR(12) NOT NULL,
    plan_json JSON NULL,
    plan_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    reject_reason VARCHAR(300) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT UTC_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT UTC_TIMESTAMP(6),
    CONSTRAINT fk_pet_request FOREIGN KEY (production_request_id) REFERENCES production_request (id),
    UNIQUE KEY uk_pet_revision (production_request_id, edit_revision),
    CONSTRAINT ck_pet_state CHECK (state IN ('ISSUED', 'APPLIED', 'REJECTED', 'SUPERSEDED')),
    CONSTRAINT ck_pet_input CHECK (BINARY input_sha256 = BINARY SHA2(input_json, 256) AND JSON_TYPE(input_json) = 'OBJECT'),
    CONSTRAINT ck_pet_plan CHECK ((state = 'APPLIED') = (plan_sha256 IS NOT NULL)
        AND (plan_json IS NULL OR BINARY plan_sha256 = BINARY SHA2(plan_json, 256)))
) ENGINE=InnoDB;

-- A run belongs to a stage exchange or to an edit task; their ids come from different tables.
ALTER TABLE worker_run ADD COLUMN exchange_kind VARCHAR(8) NOT NULL DEFAULT 'STAGE' AFTER worker_task_id,
    ADD CONSTRAINT ck_wr_kind CHECK (exchange_kind IN ('STAGE', 'EDIT')),
    DROP INDEX uk_wr_run,
    ADD UNIQUE KEY uk_wr_run (exchange_kind, job_id, exchange_attempt, lease_epoch, role);

-- Runs a person allowed after a pause; the failure counter itself never goes down.
ALTER TABLE worker_task ADD COLUMN approved_retries INT NOT NULL DEFAULT 0 AFTER failure_limit,
    ADD CONSTRAINT ck_wt_approved CHECK (approved_retries BETWEEN 0 AND 20);

-- Real subscription CLI preconditions (design 2-1, 3-5). Nothing here enables a real run: the real CLI executor is
-- not part of this build, and every condition fails closed when a row is missing, expired or revoked.
CREATE TABLE app_installation (
    id TINYINT NOT NULL PRIMARY KEY,
    environment VARCHAR(16) NOT NULL,
    installation_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    boot_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    updated_at DATETIME(6) NOT NULL DEFAULT UTC_TIMESTAMP(6),
    CONSTRAINT ck_ai_single CHECK (id = 1),
    CONSTRAINT ck_ai_environment CHECK (environment IN ('DEVELOPMENT', 'PRODUCTION'))
) ENGINE=InnoDB;

-- The operating PC: only the hash of its DPAPI-protected activation secret is stored; one valid row at most.
CREATE TABLE operating_pc_registration (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    installation_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    secret_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    registered_by BIGINT NOT NULL,
    registered_at DATETIME(6) NOT NULL DEFAULT UTC_TIMESTAMP(6),
    expires_at DATETIME(6) NOT NULL,
    revoked_at DATETIME(6) NULL,
    CONSTRAINT ck_opr_window CHECK (expires_at > registered_at)
) ENGINE=InnoDB;

-- A person's check of a subscription before real runs (design 3-5). Balances and credit settings are what the person
-- saw on the provider's own page; the server never queried them.
CREATE TABLE subscription_check (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    provider VARCHAR(8) NOT NULL,
    account_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    auth_method VARCHAR(32) NOT NULL,
    cli_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    arguments_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    usage_credits_off BOOLEAN NOT NULL,
    balance_zero BOOLEAN NOT NULL,
    auto_reload_off BOOLEAN NOT NULL,
    no_api_key BOOLEAN NOT NULL,
    checked_by BIGINT NOT NULL,
    checked_at DATETIME(6) NOT NULL DEFAULT UTC_TIMESTAMP(6),
    expires_at DATETIME(6) NOT NULL,
    invalidated_at DATETIME(6) NULL,
    CONSTRAINT ck_sc_provider CHECK (provider IN ('CLAUDE', 'CODEX')),
    CONSTRAINT ck_sc_window CHECK (expires_at > checked_at)
) ENGINE=InnoDB;
