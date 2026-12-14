CREATE TABLE production_vision_task (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    production_request_id BIGINT NOT NULL,
    input_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    input_json JSON NOT NULL,
    result_json JSON NULL,
    UNIQUE KEY uk_pvt_input (production_request_id, input_sha256),
    CONSTRAINT fk_pvt_request FOREIGN KEY (production_request_id) REFERENCES production_request(id),
    CONSTRAINT ck_pvt_input CHECK (BINARY input_sha256 = BINARY SHA2(input_json, 256)
        AND JSON_TYPE(input_json) = 'OBJECT')
) ENGINE=InnoDB;

ALTER TABLE worker_task DROP CONSTRAINT ck_wt_task,
    ADD CONSTRAINT ck_wt_task CHECK (task IN ('DISCOVER', 'RESEARCH', 'SCRIPT', 'SCENES', 'EDIT', 'VISION'));

ALTER TABLE worker_run DROP CONSTRAINT ck_wr_kind,
    ADD CONSTRAINT ck_wr_kind CHECK (exchange_kind IN ('STAGE', 'EDIT', 'VISION'));
