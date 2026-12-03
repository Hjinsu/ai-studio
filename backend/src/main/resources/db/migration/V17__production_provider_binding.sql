CREATE TABLE production_provider_binding (
    operation_id BIGINT NOT NULL PRIMARY KEY,
    supplier_mode VARCHAR(4) NOT NULL,
    supplier_route VARCHAR(512) NOT NULL,
    price_version VARCHAR(128) NOT NULL,
    CONSTRAINT fk_provider_binding_operation FOREIGN KEY (operation_id) REFERENCES provider_operation(id),
    CONSTRAINT ck_provider_binding_mode CHECK (supplier_mode IN ('FAKE', 'REAL'))
);
