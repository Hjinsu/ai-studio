CREATE TABLE production_mybox_delivery (
    production_request_id BIGINT NOT NULL PRIMARY KEY,
    revision_id BIGINT NOT NULL,
    asset_id BIGINT NOT NULL,
    sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    root_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    folder_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NULL,
    remote_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NULL,
    remote_bytes BIGINT NULL,
    status VARCHAR(24) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    FOREIGN KEY (production_request_id) REFERENCES production_request(id),
    CHECK (status IN ('RETRYABLE', 'INELIGIBLE', 'AUTH_REQUIRED', 'VERIFY_PENDING', 'DELIVERED'))
) ENGINE=InnoDB;
