package com.jashop.backend.inventory.domain;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
@Entity @Table(name="stock_verifications")
public class StockVerification {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY)
    private Long id;
    @Column(name="stock_fetch_request_id",updatable=false,unique=true)
    private Long stockFetchRequestId;
    @Column(name="product_variant_id",nullable=false,updatable=false)
    private Long productVariantId;
    @Column(name="storage_location_id",nullable=false,updatable=false)
    private Long storageLocationId;
    @Column(name="verified_quantity",nullable=false,updatable=false)
    private Integer verifiedQuantity;
    @Column(name="verified_by",nullable=false,updatable=false)
    private Long verifiedBy;
    @JdbcTypeCode(SqlTypes.TIMESTAMP) @Column(name="verified_at",nullable=false,updatable=false,columnDefinition="datetime(6)")
    private Instant verifiedAt;
    @Column(length=500,updatable=false)
    private String note;
    protected StockVerification() {}
    public static StockVerification create(Long fetch, Long variant, Long location, int quantity, Long actor, Instant now, String note) {
        if (quantity<0) throw new com.jashop.backend.global.error.BusinessException(com.jashop.backend.global.error.ErrorCode.INVALID_VERIFIED_QUANTITY);
        var verification=new StockVerification(); verification.stockFetchRequestId=fetch;
        verification.productVariantId=variant; verification.storageLocationId=location;
        verification.verifiedQuantity=quantity; verification.verifiedBy=actor;
        verification.verifiedAt=now.truncatedTo(ChronoUnit.MICROS); verification.note=note;
        return verification;
    }
    public Long getId() { return id; }
    public Long getStockFetchRequestId() { return stockFetchRequestId; }
    public Long getProductVariantId() { return productVariantId; }
    public Long getStorageLocationId() { return storageLocationId; }
    public Integer getVerifiedQuantity() { return verifiedQuantity; }
    public Long getVerifiedBy() { return verifiedBy; }
    public Instant getVerifiedAt() { return verifiedAt; }
    public String getNote() { return note; }
}
