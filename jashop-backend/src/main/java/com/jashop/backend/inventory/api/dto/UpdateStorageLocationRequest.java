package com.jashop.backend.inventory.api.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.*;

public record UpdateStorageLocationRequest(@NotBlank @Size(max = 120) String name, @NotNull Boolean active) {
    public UpdateStorageLocationRequest { name = name == null ? null : name.strip(); }
    @JsonAnySetter
    public void rejectUnknownField(String field, Object value) {
        throw new IllegalArgumentException("보관 위치의 이름과 활성 여부만 수정할 수 있습니다.");
    }
}
