package com.jashop.backend.inventory.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import com.jashop.backend.global.error.BusinessException;
import com.jashop.backend.global.error.ErrorCode;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "storage_locations")
public class StorageLocation {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 120)
    private String name;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32, updatable = false)
    private StorageLocationType type;
    @Column(name = "store_id", updatable = false)
    private Long storeId;
    @Column(nullable = false)
    private boolean active;
    @JdbcTypeCode(SqlTypes.TIMESTAMP)
    @Column(name = "created_at", nullable = false, updatable = false, columnDefinition = "datetime(6)")
    private Instant createdAt;
    @JdbcTypeCode(SqlTypes.TIMESTAMP)
    @Column(name = "updated_at", nullable = false, columnDefinition = "datetime(6)")
    private Instant updatedAt;

    protected StorageLocation() {}

    public static StorageLocation create(String name, StorageLocationType type, Long storeId, Instant now) {
        validateScope(type, storeId);
        var location = new StorageLocation();
        location.type = type;
        location.storeId = storeId;
        location.createdAt = now.truncatedTo(ChronoUnit.MICROS);
        location.change(name, true, now);
        return location;
    }

    public static void validateScope(StorageLocationType type, Long storeId) {
        if (type == null || (type == StorageLocationType.INTERNAL && (storeId == null || storeId <= 0))
                || (type == StorageLocationType.SHARED_EXTERNAL && storeId != null)) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED);
        }
    }

    public void change(String name, boolean active, Instant now) {
        String normalized = name == null ? null : name.strip();
        if (normalized == null || normalized.isBlank() || normalized.codePointCount(0, normalized.length()) > 120) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED);
        }
        this.name = normalized;
        this.active = active;
        this.updatedAt = now.truncatedTo(ChronoUnit.MICROS);
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public StorageLocationType getType() { return type; }
    public Long getStoreId() { return storeId; }
    public boolean isActive() { return active; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
