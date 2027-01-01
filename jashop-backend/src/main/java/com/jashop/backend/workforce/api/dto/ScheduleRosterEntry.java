package com.jashop.backend.workforce.api.dto;

import com.jashop.backend.user.domain.UserRole;

public record ScheduleRosterEntry(Long userId, String name, UserRole role,
        Long homeStoreId, String homeStoreName, boolean homeStoreActive,
        Long scheduleId, Long scheduledStoreId, String scheduledStoreName) {}
