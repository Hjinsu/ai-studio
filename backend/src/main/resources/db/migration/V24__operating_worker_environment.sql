ALTER TABLE operating_pc_registration
    ADD COLUMN environment_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL;
