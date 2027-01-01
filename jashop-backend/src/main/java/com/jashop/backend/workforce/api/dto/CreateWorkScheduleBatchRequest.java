package com.jashop.backend.workforce.api.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;

public record CreateWorkScheduleBatchRequest(@NotEmpty @Size(max = 100) List<@NotNull @Positive Long> userIds,
        @NotNull Assignment assignment, @Positive Long storeId, @NotNull OffsetDateTime startAt, OffsetDateTime endAt) {
    public enum Assignment { HOME_STORE, SELECTED_STORE }

    @JsonAnySetter
    public void rejectUnknownField(String field, Object value) {
        throw new IllegalArgumentException("허용하지 않는 일괄 일정 필드입니다.");
    }
}
