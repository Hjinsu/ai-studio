CREATE TABLE production_media_motion_review (
    production_request_id BIGINT NOT NULL PRIMARY KEY,
    source_sha256 CHAR(64) NOT NULL,
    scenes_json JSON NOT NULL,
    approvals_json JSON NOT NULL,
    CONSTRAINT fk_motion_review_request FOREIGN KEY (production_request_id) REFERENCES production_request (id),
    CHECK (JSON_TYPE(scenes_json) = 'ARRAY' AND JSON_TYPE(approvals_json) = 'OBJECT')
);

-- Existing H03 holds predate the review snapshot. Let RENDER rebuild it from its adopted inputs.
UPDATE production_step s JOIN production_request r ON r.id = s.production_request_id
SET s.last_error_code = NULL, s.retry_at = NULL, s.attempts = GREATEST(s.attempts - 1, 0)
WHERE r.pipeline_version = 'v2-media-2' AND r.status = 'RUNNING' AND r.cancel_requested_at IS NULL
  AND s.stage = 'RENDER' AND s.status = 'RETRY_WAIT'
  AND s.last_error_code = 'MEDIA_SUBJECT_MOTION_REVIEW_REQUIRED';
