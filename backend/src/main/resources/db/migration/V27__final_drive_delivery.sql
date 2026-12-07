CREATE TABLE production_drive_delivery (
    request_id BIGINT NOT NULL PRIMARY KEY,
    revision_id BIGINT NOT NULL,
    asset_id BIGINT NOT NULL,
    sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    approved_by BIGINT NOT NULL,
    approved_at DATETIME(6) NOT NULL,
    target_month CHAR(7) NOT NULL,
    status VARCHAR(16) NOT NULL,
    error_code VARCHAR(32) NULL,
    CONSTRAINT fk_pdd_request FOREIGN KEY (request_id) REFERENCES production_request (id),
    CONSTRAINT fk_pdd_revision FOREIGN KEY (revision_id) REFERENCES content_revision (id),
    CONSTRAINT fk_pdd_asset FOREIGN KEY (asset_id) REFERENCES production_media_asset (id),
    CONSTRAINT fk_pdd_actor FOREIGN KEY (approved_by) REFERENCES admin_user (id),
    CONSTRAINT ck_pdd_status CHECK (status IN ('PENDING', 'COPIED', 'SYNC_CONFIRMED', 'FAILED'))
);
