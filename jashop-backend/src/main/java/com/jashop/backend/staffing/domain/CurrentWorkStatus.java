package com.jashop.backend.staffing.domain;

public record CurrentWorkStatus(Long userId, WorkLocationStatus status, Long currentStoreId) {}
