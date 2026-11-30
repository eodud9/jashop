package com.jashop.backend.inventory.api.dto;

import java.util.List;
import com.jashop.backend.inventory.domain.StorageLocation;
import org.springframework.data.domain.Page;

public record StorageLocationPageResponse(List<StorageLocationResponse> content, int page, int size,
        long totalElements, int totalPages) {
    public StorageLocationPageResponse { content = List.copyOf(content); }
    public static StorageLocationPageResponse from(Page<StorageLocation> page) {
        return new StorageLocationPageResponse(page.map(StorageLocationResponse::from).getContent(),
                page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }
}
