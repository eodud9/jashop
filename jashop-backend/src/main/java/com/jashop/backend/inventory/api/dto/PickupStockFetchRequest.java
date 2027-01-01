package com.jashop.backend.inventory.api.dto;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.*;
public record PickupStockFetchRequest(@NotNull @PositiveOrZero Integer actualQuantity, @NotNull @PositiveOrZero Integer remainingQuantity, @Size(max=500) String note) {
    @JsonAnySetter public void rejectUnknownField(String field,Object value) { throw new IllegalArgumentException("허용하지 않는 필드입니다."); }
}
