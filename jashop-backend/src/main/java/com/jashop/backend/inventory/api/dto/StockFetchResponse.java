package com.jashop.backend.inventory.api.dto;
import java.time.Instant;
import com.jashop.backend.inventory.domain.*;
public record StockFetchResponse(Long id, Long productVariantId, Long storageLocationId, Long requestedBy, Long destinationStoreId, Integer requestedQuantity, Integer actualQuantity, Integer remainingQuantity, Long assignedTo, StockFetchStatus status, String note, Instant requestedAt, Instant acceptedAt, Instant departedAt, Instant completedAt, Instant outboundAt, Instant returnedAt) {
    public static StockFetchResponse from(StockFetchRequest r) { return new StockFetchResponse(r.getId(), r.getProductVariantId(), r.getStorageLocationId(), r.getRequestedBy(), r.getDestinationStoreId(), r.getRequestedQuantity(), r.getActualQuantity(), r.getRemainingQuantity(), r.getAssignedTo(), r.getStatus(), r.getNote(), r.getRequestedAt(), r.getAcceptedAt(), r.getDepartedAt(), r.getCompletedAt(), r.getOutboundAt(), r.getReturnedAt()); }
}
