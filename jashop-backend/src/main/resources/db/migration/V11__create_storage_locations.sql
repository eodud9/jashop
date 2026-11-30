CREATE TABLE storage_locations (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(120) NOT NULL,
    type VARCHAR(32) NOT NULL,
    store_id BIGINT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    scope_store_id BIGINT GENERATED ALWAYS AS (COALESCE(store_id, 0)) STORED,
    PRIMARY KEY (id),
    CONSTRAINT fk_storage_locations_store FOREIGN KEY (store_id) REFERENCES stores(id),
    CONSTRAINT ck_storage_locations_name CHECK (CHAR_LENGTH(TRIM(name)) > 0),
    CONSTRAINT ck_storage_locations_type_store CHECK (
        (type = 'INTERNAL' AND store_id IS NOT NULL AND store_id > 0)
        OR (type = 'SHARED_EXTERNAL' AND store_id IS NULL)
    ),
    CONSTRAINT uk_storage_locations_scope_name UNIQUE (type, scope_store_id, name),
    INDEX ix_storage_locations_active_id (active, id),
    INDEX ix_storage_locations_type_active_id (type, active, id),
    INDEX ix_storage_locations_store_active_id (store_id, active, id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 확정 공용 물리 위치만 한 번 등록하며 매장별 복제는 만들지 않는다.
INSERT INTO storage_locations (name, type, store_id, created_at, updated_at)
VALUES ('외부창고', 'SHARED_EXTERNAL', NULL, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
       ('143', 'SHARED_EXTERNAL', NULL, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));
