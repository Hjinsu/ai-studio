-- V2-05C RESEARCH evidence (user approval 2026-12-08): documents the server itself retrieved from approved free
-- scholarly and reference APIs, and the evidence pack frozen for each request and candidate before RESEARCH.
-- Documents are immutable and keyed by the SHA-256 of their stored text (the hash RESEARCH cites); a pack lists the
-- exact excerpts (offsets into that text) the Worker receives. Nothing here is written by a Worker or an AI.

CREATE TABLE research_document (
    document_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    source VARCHAR(16) NOT NULL,
    kind VARCHAR(16) NOT NULL,
    tier VARCHAR(16) NOT NULL,
    url VARCHAR(1024) NOT NULL,
    title VARCHAR(1000) NOT NULL,
    publisher VARCHAR(500) NOT NULL,
    authors VARCHAR(1000) NULL,
    published_on VARCHAR(10) NULL,
    license VARCHAR(200) NOT NULL,
    external_id VARCHAR(200) NULL,
    raw_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    body MEDIUMTEXT NOT NULL,
    retrieved_at DATETIME(6) NOT NULL,
    CONSTRAINT ck_rd_source CHECK (source IN ('OPENALEX', 'CROSSREF', 'ARXIV', 'WIKIPEDIA', 'OPERATOR')),
    CONSTRAINT ck_rd_kind CHECK (kind IN ('ABSTRACT', 'ARTICLE_TEXT')),
    CONSTRAINT ck_rd_tier CHECK (tier IN ('PEER_REVIEWED', 'PREPRINT', 'REFERENCE', 'OTHER')),
    FULLTEXT KEY ft_rd_body (title, body)
) ENGINE=InnoDB;

CREATE INDEX ix_rd_url ON research_document (url(255));

-- One row per request and tried candidate: READY with the frozen pack hash, or FAILED with the reason.
CREATE TABLE request_evidence_pack (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    production_request_id BIGINT NOT NULL,
    candidate_id INT NOT NULL,
    status VARCHAR(12) NOT NULL,
    reason VARCHAR(64) NULL,
    pack_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    created_at DATETIME(6) NOT NULL DEFAULT UTC_TIMESTAMP(6),
    CONSTRAINT fk_rep_request FOREIGN KEY (production_request_id) REFERENCES production_request (id),
    CONSTRAINT uq_rep_candidate UNIQUE (production_request_id, candidate_id),
    CONSTRAINT ck_rep_status CHECK ((status = 'READY' AND pack_sha256 IS NOT NULL AND reason IS NULL)
        OR (status = 'FAILED' AND pack_sha256 IS NULL AND reason IS NOT NULL))
) ENGINE=InnoDB;

CREATE TABLE request_evidence_item (
    pack_id BIGINT NOT NULL,
    ordinal INT NOT NULL,
    document_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    question_index INT NOT NULL,
    excerpt_start INT NOT NULL,
    excerpt_end INT NOT NULL,
    PRIMARY KEY (pack_id, ordinal),
    CONSTRAINT fk_rei_pack FOREIGN KEY (pack_id) REFERENCES request_evidence_pack (id),
    CONSTRAINT fk_rei_document FOREIGN KEY (document_hash) REFERENCES research_document (document_hash),
    CONSTRAINT ck_rei_range CHECK (excerpt_start >= 0 AND excerpt_end > excerpt_start AND question_index >= 0)
) ENGINE=InnoDB;

-- External calls and candidates tried for one request. The counters only grow; a candidate switch never resets them.
CREATE TABLE request_evidence_budget (
    production_request_id BIGINT NOT NULL PRIMARY KEY,
    calls_used INT NOT NULL DEFAULT 0,
    candidates_tried INT NOT NULL DEFAULT 0,
    updated_at DATETIME(6) NOT NULL DEFAULT UTC_TIMESTAMP(6),
    CONSTRAINT fk_reb_request FOREIGN KEY (production_request_id) REFERENCES production_request (id),
    CONSTRAINT ck_reb_counts CHECK (calls_used >= 0 AND candidates_tried >= 0)
) ENGINE=InnoDB;

-- Calls per free API and UTC day. Once a provider reports its free allowance spent (or the local daily cap is
-- reached) it is not called again that day.
CREATE TABLE research_provider_usage (
    provider VARCHAR(16) NOT NULL,
    usage_day DATE NOT NULL,
    calls INT NOT NULL DEFAULT 0,
    exhausted_reason VARCHAR(32) NULL,
    updated_at DATETIME(6) NOT NULL DEFAULT UTC_TIMESTAMP(6),
    PRIMARY KEY (provider, usage_day),
    CONSTRAINT ck_rpu_provider CHECK (provider IN ('OPENALEX', 'CROSSREF', 'ARXIV', 'WIKIPEDIA')),
    CONSTRAINT ck_rpu_calls CHECK (calls >= 0)
) ENGINE=InnoDB;
