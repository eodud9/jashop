CREATE TABLE stock_records (
    id BIGINT NOT NULL AUTO_INCREMENT,
    product_variant_id BIGINT NOT NULL,
    storage_location_id BIGINT NOT NULL,
    last_verified_quantity INT NULL,
    last_verified_at DATETIME(6) NULL,
    last_verified_by BIGINT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_stock_records_variant_location UNIQUE (product_variant_id, storage_location_id),
    CONSTRAINT fk_stock_records_variant FOREIGN KEY (product_variant_id) REFERENCES product_variants(id),
    CONSTRAINT fk_stock_records_location FOREIGN KEY (storage_location_id) REFERENCES storage_locations(id),
    CONSTRAINT fk_stock_records_verifier FOREIGN KEY (last_verified_by) REFERENCES users(id),
    CONSTRAINT ck_stock_records_quantity CHECK (last_verified_quantity IS NULL OR last_verified_quantity >= 0),
    CONSTRAINT ck_stock_records_verification CHECK (
        (last_verified_quantity IS NULL AND last_verified_at IS NULL AND last_verified_by IS NULL) OR
        (last_verified_quantity IS NOT NULL AND last_verified_at IS NOT NULL AND last_verified_by IS NOT NULL)),
    CONSTRAINT ck_stock_records_version CHECK (version >= 0)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
