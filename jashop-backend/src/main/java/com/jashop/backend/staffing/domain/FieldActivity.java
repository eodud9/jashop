package com.jashop.backend.staffing.domain;

import java.time.Instant;

public record FieldActivity(Long id, Long workerId, Long teamStoreId, Long supportRequestId, Long destinationStoreId,
        String title, String destination, State state, Instant startedAt, Instant changedAt) {
    public enum State { ASSIGNED, OUTBOUND, ARRIVED, RETURNING, COMPLETED, CANCELLED }
}
