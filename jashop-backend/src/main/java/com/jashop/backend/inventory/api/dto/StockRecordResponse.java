package com.jashop.backend.inventory.api.dto;

import java.util.List;

public record StockRecordResponse(Long productVariantId, List<StockLocationResponse> locations) {}
