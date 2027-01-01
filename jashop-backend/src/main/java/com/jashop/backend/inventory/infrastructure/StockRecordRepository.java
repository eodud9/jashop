package com.jashop.backend.inventory.infrastructure;

import java.util.List;
import com.jashop.backend.inventory.api.dto.StockLocationResponse;
import com.jashop.backend.inventory.domain.StockRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StockRecordRepository extends JpaRepository<StockRecord, Long> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    java.util.Optional<StockRecord> findByProductVariantIdAndStorageLocationId(Long productVariantId, Long storageLocationId);

    @Query("""
            select new com.jashop.backend.inventory.api.dto.StockLocationResponse(
                l.id, l.name, l.type, l.storeId, r.lastVerifiedQuantity, r.lastVerifiedAt, r.lastVerifiedBy)
            from StorageLocation l left join StockRecord r
                on r.storageLocationId = l.id and r.productVariantId = :variantId
            where l.active = true order by l.id
            """)
    List<StockLocationResponse> findActiveLocationStocks(@Param("variantId") Long variantId);
}
