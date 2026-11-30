package com.jashop.backend.inventory.api.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.jashop.backend.inventory.domain.StorageLocationType;
import jakarta.validation.constraints.*;

public record CreateStorageLocationRequest(@NotBlank @Size(max = 120) String name,
        @NotNull StorageLocationType type, @Positive Long storeId) {
    public CreateStorageLocationRequest { name = name == null ? null : name.strip(); }
    @JsonAnySetter
    public void rejectUnknownField(String field, Object value) {
        throw new IllegalArgumentException("허용하지 않는 보관 위치 생성 필드입니다.");
    }
}
