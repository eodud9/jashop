package com.jashop.backend.inventory.application;

import com.jashop.backend.catalog.application.CatalogService;
import com.jashop.backend.inventory.api.dto.StockRecordResponse;
import com.jashop.backend.inventory.infrastructure.StockRecordRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class StockRecordService {
    private final CatalogService catalog;
    private final StockRecordRepository records;

    public StockRecordService(CatalogService catalog, StockRecordRepository records) {
        this.catalog = catalog;
        this.records = records;
    }

    public StockRecordResponse get(Long actorId, Long variantId) {
        // 공통 카탈로그와 동일한 ACTIVE 계정·활성 부모 상품/옵션 규칙을 사용한다.
        catalog.getVariant(actorId, variantId, false);
        return new StockRecordResponse(variantId, records.findActiveLocationStocks(variantId));
    }
}
