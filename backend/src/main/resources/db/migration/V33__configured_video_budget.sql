ALTER TABLE production_request
    DROP CONSTRAINT ck_pr_real_media_limit,
    DROP CONSTRAINT ck_pr_attempt_media_limit,
    ADD CONSTRAINT ck_pr_media_shorts
        CHECK (pipeline_version NOT IN ('v2-media-2', 'v2-media-3') OR content_type = 'SHORTS');
