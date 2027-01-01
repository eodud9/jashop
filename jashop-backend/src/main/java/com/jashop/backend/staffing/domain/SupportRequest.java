package com.jashop.backend.staffing.domain;

import java.time.Instant;

public record SupportRequest(Long id, Long requestingStoreId, Long sourceStoreId, int headcount, State state,
        Instant createdAt) {
    public enum State { REQUESTED, APPROVED, REJECTED }
}
