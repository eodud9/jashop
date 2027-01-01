package com.jashop.backend.inventory.api.dto;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.*;
public record CreateStockFetchRequest(@NotNull @Positive Long productVariantId, @NotNull @Positive Long storageLocationId, @NotNull @Positive Integer requestedQuantity) {
    @JsonAnySetter public void rejectUnknownField(String field,Object value) { throw new IllegalArgumentException("허용하지 않는 필드입니다."); }
}
