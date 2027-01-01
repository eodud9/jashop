package com.jashop.backend.inventory.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import com.jashop.backend.global.error.BusinessException;
import com.jashop.backend.global.error.ErrorCode;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 마지막 수동 확인값. StockVerification 이력과 같은 트랜잭션에서만 갱신한다. */
@Entity
@Table(name = "stock_records", uniqueConstraints = @UniqueConstraint(
        name = "uk_stock_records_variant_location", columnNames = {"product_variant_id", "storage_location_id"}))
public class StockRecord {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "product_variant_id", nullable = false, updatable = false)
    private Long productVariantId;
    @Column(name = "storage_location_id", nullable = false, updatable = false)
    private Long storageLocationId;
    @Column(name = "last_verified_quantity")
    private Integer lastVerifiedQuantity;
    @JdbcTypeCode(SqlTypes.TIMESTAMP) @Column(name = "last_verified_at", columnDefinition = "datetime(6)")
    private Instant lastVerifiedAt;
    @Column(name = "last_verified_by")
    private Long lastVerifiedBy;
    @Version @Column(nullable = false)
    private Long version;
    @JdbcTypeCode(SqlTypes.TIMESTAMP) @Column(name = "updated_at", nullable = false, columnDefinition = "datetime(6)")
    private Instant updatedAt;

    protected StockRecord() {}

    public static StockRecord create(Long variantId, Long locationId) {
        var record = new StockRecord();
        record.productVariantId = variantId;
        record.storageLocationId = locationId;
        return record;
    }

    public void verify(int quantity, Long actor, Instant now) {
        if (quantity < 0 || actor == null || actor <= 0) {
            throw new BusinessException(ErrorCode.INVALID_VERIFIED_QUANTITY);
        }
        lastVerifiedQuantity = quantity;
        lastVerifiedBy = actor;
        lastVerifiedAt = now.truncatedTo(ChronoUnit.MICROS);
        updatedAt = lastVerifiedAt;
    }
}
