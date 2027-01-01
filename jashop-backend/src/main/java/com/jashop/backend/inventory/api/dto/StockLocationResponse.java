package com.jashop.backend.inventory.api.dto;

import java.time.Instant;
import com.jashop.backend.inventory.domain.StorageLocationType;

public record StockLocationResponse(Long storageLocationId, String name, StorageLocationType type, Long storeId,
        Integer lastVerifiedQuantity, Instant lastVerifiedAt, Long lastVerifiedBy) {}
