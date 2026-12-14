CREATE TABLE worker_automation_feature (
    id TINYINT NOT NULL PRIMARY KEY CHECK (id = 1),
    execution_level VARCHAR(3) NOT NULL CHECK (execution_level IN ('OFF', 'L1', 'L2')),
    readiness_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    policy_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    expires_at DATETIME(6) NULL,
    approved_by BIGINT NULL REFERENCES admin_user(id),
    version INT NOT NULL DEFAULT 0,
    updated_at DATETIME(6) NOT NULL DEFAULT UTC_TIMESTAMP(6)
) ENGINE=InnoDB;
INSERT INTO worker_automation_feature(id, execution_level) VALUES (1, 'OFF');

ALTER TABLE request_automation_grant
    DROP CONSTRAINT ck_rag_mode,
    ADD CONSTRAINT ck_rag_mode CHECK (mode IN ('FAKE', 'REAL')),
    ADD COLUMN execution_level VARCHAR(2) NULL,
    ADD COLUMN feature_version INT NULL,
    ADD COLUMN profile_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN policy_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN authorized_task VARCHAR(16) NULL,
    ADD COLUMN expires_at DATETIME(6) NULL,
    ADD COLUMN single_job_id BIGINT NULL,
    ADD COLUMN single_attempt INT NULL,
    ADD COLUMN single_epoch BIGINT NULL,
    ADD COLUMN verified_at DATETIME(6) NULL,
    ADD CONSTRAINT ck_rag_real_scope CHECK (
        (mode = 'FAKE' AND execution_level IS NULL)
        OR (mode = 'REAL' AND execution_level IS NOT NULL AND execution_level IN ('L1','L2') AND feature_version IS NOT NULL
            AND profile_sha256 IS NOT NULL AND policy_sha256 IS NOT NULL AND expires_at IS NOT NULL
            AND ((execution_level = 'L1' AND authorized_task IS NOT NULL AND authorized_task IN ('DISCOVER','RESEARCH','SCRIPT','SCENES','EDIT'))
                 OR (execution_level = 'L2' AND authorized_task IS NULL)))
    );

ALTER TABLE worker_run ADD COLUMN approval_version INT NULL;
