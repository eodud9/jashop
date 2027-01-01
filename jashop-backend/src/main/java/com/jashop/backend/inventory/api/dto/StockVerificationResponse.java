package com.jashop.backend.inventory.api.dto;
import java.time.Instant;
import com.jashop.backend.inventory.domain.*;
public record StockVerificationResponse(Long id, Long stockFetchRequestId, Long productVariantId, Long storageLocationId, Integer verifiedQuantity, Long verifiedBy, Instant verifiedAt, String note) {
    public static StockVerificationResponse from(StockVerification r) { return new StockVerificationResponse(r.getId(), r.getStockFetchRequestId(), r.getProductVariantId(), r.getStorageLocationId(), r.getVerifiedQuantity(), r.getVerifiedBy(), r.getVerifiedAt(), r.getNote()); }
}
