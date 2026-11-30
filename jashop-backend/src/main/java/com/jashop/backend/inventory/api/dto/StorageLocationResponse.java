package com.jashop.backend.inventory.api.dto;

import java.time.Instant;
import com.jashop.backend.inventory.domain.StorageLocation;
import com.jashop.backend.inventory.domain.StorageLocationType;

public record StorageLocationResponse(Long id, String name, StorageLocationType type, Long storeId,
        boolean active, Instant createdAt, Instant updatedAt) {
    public static StorageLocationResponse from(StorageLocation location) {
        return new StorageLocationResponse(location.getId(), location.getName(), location.getType(),
                location.getStoreId(), location.isActive(), location.getCreatedAt(), location.getUpdatedAt());
    }
}
