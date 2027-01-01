package com.jashop.backend.inventory.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import com.jashop.backend.catalog.infrastructure.*;
import com.jashop.backend.global.error.*;
import com.jashop.backend.inventory.api.dto.*;
import com.jashop.backend.inventory.domain.*;
import com.jashop.backend.inventory.infrastructure.*;
import com.jashop.backend.staffing.application.CurrentWorkStatusService;
import com.jashop.backend.staffing.domain.*;
import com.jashop.backend.store.infrastructure.StoreRepository;
import jakarta.validation.Validator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StockVerificationService {
    private final CurrentWorkStatusService current;
    private final StoreRepository stores;
    private final ProductRepository products;
    private final ProductVariantRepository variants;
    private final StorageLocationRepository locations;
    private final StockRecordRepository records;
    private final StockVerificationRepository verifications;
    private final Validator validator;
    private final Clock clock;

    public StockVerificationService(CurrentWorkStatusService current, StoreRepository stores, ProductRepository products,
            ProductVariantRepository variants, StorageLocationRepository locations, StockRecordRepository records,
            StockVerificationRepository verifications, Validator validator, Clock clock) {
        this.current=current; this.stores=stores; this.products=products; this.variants=variants;
        this.locations=locations; this.records=records; this.verifications=verifications;
        this.validator=validator; this.clock=clock;
    }

    @Transactional
    public StockVerificationResponse verify(Long actor, CreateStockVerificationRequest request) {
        validate(request);
        var work=workStatus(actor);
        requireWorking(work,null);
        lockActiveStore(work.currentStoreId());
        var location=lockItem(request.productVariantId(),request.storageLocationId(),true);
        if (location.getType()==StorageLocationType.INTERNAL && !Objects.equals(location.getStoreId(),work.currentStoreId())) {
            throw new BusinessException(ErrorCode.STORE_ACCESS_DENIED);
        }
        return StockVerificationResponse.from(recordLocked(null,request.productVariantId(),location.getId(),
                request.verifiedQuantity(),actor,Instant.now(clock),normalizeNote(request.note())));
    }

    CurrentWorkStatus workStatus(Long actor) { return current.currentForUpdate(actor); }

    void requireWorking(CurrentWorkStatus work, Long store) {
        if (work.status()!=WorkLocationStatus.WORKING) throw new BusinessException(ErrorCode.WORKING_REQUIRED);
        if (store!=null && !Objects.equals(work.currentStoreId(),store)) throw new BusinessException(ErrorCode.STORE_ACCESS_DENIED);
    }

    void lockActiveStore(Long id) {
        var store=stores.findByIdForUpdate(id).orElseThrow(() -> new BusinessException(ErrorCode.STORE_NOT_FOUND));
        if (!store.isActive()) throw new BusinessException(ErrorCode.STORE_INACTIVE);
    }

    // 모든 확인 쓰기는 User/근무 -> Store(신규 명령) -> Product -> Variant -> Location -> Record 순서다.
    StorageLocation lockItem(Long variantId, Long locationId, boolean activeRequired) {
        validId(variantId); validId(locationId);
        Long parent=variants.findProductId(variantId).orElseThrow(() -> new BusinessException(ErrorCode.PRODUCT_VARIANT_NOT_FOUND));
        var product=products.findByIdForUpdate(parent).orElseThrow(() -> new BusinessException(ErrorCode.PRODUCT_NOT_FOUND));
        var variant=variants.findByIdForUpdate(variantId).orElseThrow(() -> new BusinessException(ErrorCode.PRODUCT_VARIANT_NOT_FOUND));
        if (activeRequired && !variant.effectiveActive(product)) throw new BusinessException(ErrorCode.PRODUCT_VARIANT_NOT_FOUND);
        var location=locations.findByIdForUpdate(locationId).orElseThrow(() -> new BusinessException(ErrorCode.STORAGE_LOCATION_NOT_FOUND));
        if (activeRequired && !location.isActive()) throw new BusinessException(ErrorCode.STORAGE_LOCATION_NOT_FOUND);
        return location;
    }

    // 호출자는 위의 Product/Variant/Location 잠금을 보유한다. 동일 키 최초 INSERT도 부모 잠금으로 직렬화한다.
    StockVerification recordLocked(Long fetchId, Long variantId, Long locationId, int quantity, Long actor, Instant now, String note) {
        var verification=verifications.saveAndFlush(StockVerification.create(fetchId,variantId,locationId,quantity,actor,now,note));
        var record=records.findByProductVariantIdAndStorageLocationId(variantId,locationId)
                .orElseGet(() -> StockRecord.create(variantId,locationId));
        record.verify(quantity,actor,now);
        records.saveAndFlush(record);
        return verification;
    }

    void validate(Object request) {
        if (request==null || !validator.validate(request).isEmpty()) throw new BusinessException(ErrorCode.VALIDATION_FAILED);
    }
    Long validId(Long id) {
        if (id==null || id<=0) throw new BusinessException(ErrorCode.VALIDATION_FAILED);
        return id;
    }
    String normalizeNote(String note) { return note==null || note.isBlank() ? null : note.strip(); }
}
