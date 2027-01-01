CREATE TABLE stock_fetch_requests (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 product_variant_id BIGINT NOT NULL,
 storage_location_id BIGINT NOT NULL,
 requested_by BIGINT NOT NULL,
 destination_store_id BIGINT NOT NULL,
 requested_quantity INT NOT NULL,
 actual_quantity INT NULL,
 remaining_quantity INT NULL,
 assigned_to BIGINT NULL,
 status VARCHAR(24) NOT NULL,
 note VARCHAR(500) NULL,
 requested_at DATETIME(6) NOT NULL,
 accepted_at DATETIME(6) NULL,
 departed_at DATETIME(6) NULL,
 completed_at DATETIME(6) NULL,
 CONSTRAINT fk_stock_fetch_variant FOREIGN KEY(product_variant_id) REFERENCES product_variants(id),
 CONSTRAINT fk_stock_fetch_location FOREIGN KEY(storage_location_id) REFERENCES storage_locations(id),
 CONSTRAINT fk_stock_fetch_requester FOREIGN KEY(requested_by) REFERENCES users(id),
 CONSTRAINT fk_stock_fetch_destination FOREIGN KEY(destination_store_id) REFERENCES stores(id),
 CONSTRAINT fk_stock_fetch_assignee FOREIGN KEY(assigned_to) REFERENCES users(id),
 CONSTRAINT ck_stock_fetch_quantity CHECK (requested_quantity > 0 AND
  (actual_quantity IS NULL OR (actual_quantity >= 0 AND actual_quantity <= requested_quantity)) AND
  (remaining_quantity IS NULL OR remaining_quantity >= 0)),
 CONSTRAINT ck_stock_fetch_state CHECK (
  (status='REQUESTED' AND assigned_to IS NULL AND accepted_at IS NULL AND actual_quantity IS NULL AND remaining_quantity IS NULL AND departed_at IS NULL AND completed_at IS NULL) OR
  (status='ACCEPTED' AND assigned_to IS NOT NULL AND accepted_at IS NOT NULL AND actual_quantity IS NULL AND remaining_quantity IS NULL AND departed_at IS NULL AND completed_at IS NULL) OR
  (status='IN_TRANSIT' AND assigned_to IS NOT NULL AND accepted_at IS NOT NULL AND actual_quantity IS NOT NULL AND actual_quantity > 0 AND remaining_quantity IS NOT NULL AND departed_at IS NOT NULL AND completed_at IS NULL) OR
  (status='COMPLETED' AND assigned_to IS NOT NULL AND accepted_at IS NOT NULL AND actual_quantity IS NOT NULL AND actual_quantity > 0 AND remaining_quantity IS NOT NULL AND departed_at IS NOT NULL AND completed_at IS NOT NULL) OR
  (status='UNAVAILABLE' AND assigned_to IS NOT NULL AND accepted_at IS NOT NULL AND actual_quantity IS NOT NULL AND actual_quantity=0 AND remaining_quantity IS NOT NULL AND departed_at IS NULL AND completed_at IS NOT NULL)),
 CONSTRAINT ck_stock_fetch_time CHECK ((accepted_at IS NULL OR accepted_at >= requested_at) AND
  (departed_at IS NULL OR departed_at >= accepted_at) AND (completed_at IS NULL OR completed_at >= COALESCE(departed_at,accepted_at))),
 INDEX ix_stock_fetch_store_status_id(destination_store_id,status,id),
 INDEX ix_stock_fetch_assignee_status(assigned_to,status),
 INDEX ix_stock_fetch_requester_id(requested_by,id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE stock_verifications (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 stock_fetch_request_id BIGINT NULL,
 product_variant_id BIGINT NOT NULL,
 storage_location_id BIGINT NOT NULL,
 verified_quantity INT NOT NULL,
 verified_by BIGINT NOT NULL,
 verified_at DATETIME(6) NOT NULL,
 note VARCHAR(500) NULL,
 CONSTRAINT uk_stock_verifications_fetch UNIQUE(stock_fetch_request_id),
 CONSTRAINT fk_stock_verifications_fetch FOREIGN KEY(stock_fetch_request_id) REFERENCES stock_fetch_requests(id),
 CONSTRAINT fk_stock_verifications_variant FOREIGN KEY(product_variant_id) REFERENCES product_variants(id),
 CONSTRAINT fk_stock_verifications_location FOREIGN KEY(storage_location_id) REFERENCES storage_locations(id),
 CONSTRAINT fk_stock_verifications_verifier FOREIGN KEY(verified_by) REFERENCES users(id),
 CONSTRAINT ck_stock_verifications_quantity CHECK (verified_quantity >= 0),
 INDEX ix_stock_verifications_variant_location_id(product_variant_id,storage_location_id,id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
