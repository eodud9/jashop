CREATE TABLE support_requests (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    requesting_store_id BIGINT NOT NULL,
    source_store_id BIGINT NOT NULL,
    requested_by BIGINT NOT NULL,
    headcount INT NOT NULL,
    state VARCHAR(16) NOT NULL DEFAULT 'REQUESTED',
    created_at DATETIME(6) NOT NULL,
    decided_at DATETIME(6),
    decided_by BIGINT,
    FOREIGN KEY (requesting_store_id) REFERENCES stores(id),
    FOREIGN KEY (source_store_id) REFERENCES stores(id),
    FOREIGN KEY (requested_by) REFERENCES users(id),
    FOREIGN KEY (decided_by) REFERENCES users(id),
    CHECK (headcount BETWEEN 1 AND 100 AND requesting_store_id <> source_store_id),
    CHECK ((state = 'REQUESTED' AND decided_at IS NULL AND decided_by IS NULL) OR
           (state IN ('APPROVED','REJECTED') AND decided_at IS NOT NULL AND decided_by IS NOT NULL)),
    INDEX ix_support_source (source_store_id,id),
    INDEX ix_support_destination (requesting_store_id,id)
) ENGINE=InnoDB;

CREATE TABLE field_activities (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    worker_id BIGINT NOT NULL,
    team_store_id BIGINT NOT NULL,
    created_by BIGINT NOT NULL,
    support_request_id BIGINT,
    title VARCHAR(100) NOT NULL,
    destination VARCHAR(100) NOT NULL,
    state VARCHAR(16) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    changed_at DATETIME(6) NOT NULL,
    started_at DATETIME(6),
    active_slot INT GENERATED ALWAYS AS (
        CASE WHEN state IN ('COMPLETED','CANCELLED') THEN NULL
             WHEN support_request_id IS NULL THEN 1 ELSE 2 END
    ) STORED,
    FOREIGN KEY (worker_id) REFERENCES users(id),
    FOREIGN KEY (team_store_id) REFERENCES stores(id),
    FOREIGN KEY (created_by) REFERENCES users(id),
    FOREIGN KEY (support_request_id) REFERENCES support_requests(id),
    UNIQUE KEY uk_field_worker_slot (worker_id,active_slot),
    INDEX ix_field_team (team_store_id,state),
    INDEX ix_field_support (support_request_id,state),
    CHECK (state IN ('ASSIGNED','OUTBOUND','ARRIVED','RETURNING','COMPLETED','CANCELLED')),
    CHECK (support_request_id IS NOT NULL OR state <> 'ARRIVED')
) ENGINE=InnoDB;

ALTER TABLE stock_fetch_requests
    ADD COLUMN outbound_at DATETIME(6) NULL,
    ADD COLUMN returned_at DATETIME(6) NULL,
    ADD COLUMN released_at DATETIME(6) NULL,
    ADD COLUMN released_by BIGINT NULL,
    ADD COLUMN release_reason VARCHAR(250) NULL,
    ADD CONSTRAINT fk_stock_fetch_released_by FOREIGN KEY (released_by) REFERENCES users(id),
    ADD CONSTRAINT ck_stock_fetch_release CHECK (
        (released_at IS NULL AND released_by IS NULL AND release_reason IS NULL) OR
        (released_at IS NOT NULL AND released_by IS NOT NULL AND release_reason IS NOT NULL AND assigned_to IS NOT NULL)
    ),
    ADD CONSTRAINT ck_stock_fetch_outbound CHECK (
        (outbound_at IS NULL OR (accepted_at IS NOT NULL AND outbound_at >= accepted_at)) AND
        (returned_at IS NULL OR
            (outbound_at IS NOT NULL AND completed_at IS NOT NULL AND returned_at >= completed_at) OR
            (released_at IS NOT NULL AND COALESCE(outbound_at, departed_at) IS NOT NULL AND returned_at >= released_at))
    );
