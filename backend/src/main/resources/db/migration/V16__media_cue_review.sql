CREATE TABLE production_media_cue_review (
    production_request_id BIGINT NOT NULL PRIMARY KEY,
    source_sha256 CHAR(64) NOT NULL,
    pending_json LONGTEXT NOT NULL,
    positions_json LONGTEXT NULL,
    CONSTRAINT fk_media_cue_request FOREIGN KEY (production_request_id) REFERENCES production_request (id),
    CHECK (JSON_VALID(pending_json)),
    CHECK (positions_json IS NULL OR JSON_VALID(positions_json))
);
