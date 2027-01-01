package com.jashop.backend.inventory.domain;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import com.jashop.backend.global.error.*;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
@Entity @Table(name="stock_fetch_requests")
public class StockFetchRequest {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name="product_variant_id",nullable=false,updatable=false)
    private Long productVariantId;
    @Column(name="storage_location_id",nullable=false,updatable=false)
    private Long storageLocationId;
    @Column(name="requested_by",nullable=false,updatable=false)
    private Long requestedBy;
    @Column(name="destination_store_id",nullable=false,updatable=false)
    private Long destinationStoreId;
    @Column(name="requested_quantity",nullable=false,updatable=false)
    private Integer requestedQuantity;
    @Column(name="actual_quantity")
    private Integer actualQuantity;
    @Column(name="remaining_quantity")
    private Integer remainingQuantity;
    @Column(name="assigned_to")
    private Long assignedTo;
    @Enumerated(EnumType.STRING) @JdbcTypeCode(SqlTypes.VARCHAR) @Column(nullable=false,length=24)
    private StockFetchStatus status;
    @Column(length=500)
    private String note;
    @JdbcTypeCode(SqlTypes.TIMESTAMP) @Column(name="requested_at",nullable=false,updatable=false,columnDefinition="datetime(6)")
    private Instant requestedAt;
    @JdbcTypeCode(SqlTypes.TIMESTAMP) @Column(name="accepted_at",columnDefinition="datetime(6)")
    private Instant acceptedAt;
    @JdbcTypeCode(SqlTypes.TIMESTAMP) @Column(name="departed_at",columnDefinition="datetime(6)")
    private Instant departedAt;
    @JdbcTypeCode(SqlTypes.TIMESTAMP) @Column(name="completed_at",columnDefinition="datetime(6)")
    private Instant completedAt;
    @JdbcTypeCode(SqlTypes.TIMESTAMP) @Column(name="outbound_at",columnDefinition="datetime(6)")
    private Instant outboundAt;
    @JdbcTypeCode(SqlTypes.TIMESTAMP) @Column(name="returned_at",columnDefinition="datetime(6)")
    private Instant returnedAt;
    @JdbcTypeCode(SqlTypes.TIMESTAMP) @Column(name="released_at",columnDefinition="datetime(6)")
    private Instant releasedAt;
    @Column(name="released_by")
    private Long releasedBy;
    @Column(name="release_reason",length=250)
    private String releaseReason;

    protected StockFetchRequest() {}

    public void depart(Long actor, Instant now) {
        requireAssignee(actor);
        require(StockFetchStatus.ACCEPTED);
        if (outboundAt == null) outboundAt = now.truncatedTo(ChronoUnit.MICROS);
    }

    public void confirmReturn(Long actor, Instant now) {
        requireAssignee(actor);
        boolean unavailable = status == StockFetchStatus.UNAVAILABLE && outboundAt != null;
        boolean releasedAway = releasedAt != null && (outboundAt != null || departedAt != null);
        if (!unavailable && !releasedAway) throw new BusinessException(ErrorCode.STOCK_FETCH_INVALID_STATE);
        if (returnedAt == null) returnedAt = now.truncatedTo(ChronoUnit.MICROS);
    }

    public void release(Long actor, String reason, Instant now) {
        if (releasedAt != null) return;
        if (status != StockFetchStatus.ACCEPTED && status != StockFetchStatus.IN_TRANSIT
                && !(status == StockFetchStatus.UNAVAILABLE && outboundAt != null && returnedAt == null)) {
            throw new BusinessException(ErrorCode.STOCK_FETCH_INVALID_STATE);
        }
        releasedBy = actor;
        releaseReason = reason.strip();
        releasedAt = now.truncatedTo(ChronoUnit.MICROS);
    }

    public static StockFetchRequest create(Long variant, Long location, Long actor, Long store, int quantity, Instant now) {
        if (quantity <= 0) throw new BusinessException(ErrorCode.VALIDATION_FAILED);
        var request=new StockFetchRequest();
        request.productVariantId=variant; request.storageLocationId=location; request.requestedBy=actor;
        request.destinationStoreId=store; request.requestedQuantity=quantity;
        request.status=StockFetchStatus.REQUESTED; request.requestedAt=now.truncatedTo(ChronoUnit.MICROS);
        return request;
    }
    public void accept(Long actor, Instant now) {
        if (releasedAt == null && status==StockFetchStatus.ACCEPTED && Objects.equals(assignedTo,actor)) return;
        require(StockFetchStatus.REQUESTED);
        assignedTo=actor; acceptedAt=now.truncatedTo(ChronoUnit.MICROS); status=StockFetchStatus.ACCEPTED;
    }
    public boolean pickup(Long actor, int actual, int remaining, String note, Instant now) {
        requireAssignee(actor);
        if (releasedAt != null) throw new BusinessException(ErrorCode.STOCK_FETCH_INVALID_STATE);
        if (actual < 0 || actual > requestedQuantity || remaining < 0) throw new BusinessException(ErrorCode.VALIDATION_FAILED);
        if (status==StockFetchStatus.IN_TRANSIT || status==StockFetchStatus.COMPLETED || status==StockFetchStatus.UNAVAILABLE) {
            if (Objects.equals(actualQuantity,actual) && Objects.equals(remainingQuantity,remaining) && Objects.equals(this.note,note)) return false;
            throw new BusinessException(ErrorCode.STOCK_FETCH_INVALID_STATE);
        }
        require(StockFetchStatus.ACCEPTED);
        actualQuantity=actual; remainingQuantity=remaining; this.note=note;
        Instant time=now.truncatedTo(ChronoUnit.MICROS);
        if (actual==0) { status=StockFetchStatus.UNAVAILABLE; completedAt=time; }
        else { status=StockFetchStatus.IN_TRANSIT; departedAt=time; }
        return true;
    }
    public void complete(Long actor, Instant now) {
        requireAssignee(actor);
        if (status==StockFetchStatus.COMPLETED) return;
        require(StockFetchStatus.IN_TRANSIT);
        completedAt=now.truncatedTo(ChronoUnit.MICROS); status=StockFetchStatus.COMPLETED;
    }
    public void requireAssignee(Long actor) {
        if (!Objects.equals(actor,assignedTo)) throw new BusinessException(ErrorCode.STOCK_FETCH_NOT_ASSIGNED);
    }
    private void require(StockFetchStatus expected) {
        if (releasedAt != null || status!=expected) throw new BusinessException(ErrorCode.STOCK_FETCH_INVALID_STATE);
    }
    public Long getId() { return id; }
    public Long getProductVariantId() { return productVariantId; }
    public Long getStorageLocationId() { return storageLocationId; }
    public Long getRequestedBy() { return requestedBy; }
    public Long getDestinationStoreId() { return destinationStoreId; }
    public Integer getRequestedQuantity() { return requestedQuantity; }
    public Integer getActualQuantity() { return actualQuantity; }
    public Integer getRemainingQuantity() { return remainingQuantity; }
    public Long getAssignedTo() { return assignedTo; }
    public StockFetchStatus getStatus() { return releasedAt == null ? status : StockFetchStatus.CANCELLED; }
    public Instant getOutboundAt() { return outboundAt; }
    public Instant getReturnedAt() { return returnedAt; }
    public String getNote() { return note; }
    public Instant getRequestedAt() { return requestedAt; }
    public Instant getAcceptedAt() { return acceptedAt; }
    public Instant getDepartedAt() { return departedAt; }
    public Instant getCompletedAt() { return completedAt; }
}
