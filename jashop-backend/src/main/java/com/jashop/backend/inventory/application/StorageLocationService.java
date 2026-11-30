package com.jashop.backend.inventory.application;

import java.time.Clock;
import java.time.Instant;
import com.jashop.backend.global.error.BusinessException;
import com.jashop.backend.global.error.ErrorCode;
import com.jashop.backend.inventory.api.dto.*;
import com.jashop.backend.inventory.domain.StorageLocation;
import com.jashop.backend.inventory.domain.StorageLocationType;
import com.jashop.backend.inventory.infrastructure.StorageLocationRepository;
import com.jashop.backend.store.domain.Store;
import com.jashop.backend.store.infrastructure.StoreRepository;
import com.jashop.backend.user.application.UserAuthorizationService;
import jakarta.validation.Validator;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class StorageLocationService {
    private final StorageLocationRepository locations;
    private final StoreRepository stores;
    private final UserAuthorizationService authorization;
    private final Validator validator;
    private final Clock clock;

    public StorageLocationService(StorageLocationRepository locations, StoreRepository stores,
            UserAuthorizationService authorization, Validator validator, Clock clock) {
        this.locations = locations;
        this.stores = stores;
        this.authorization = authorization;
        this.validator = validator;
        this.clock = clock;
    }

    @Transactional
    public StorageLocationResponse create(Long actorId, CreateStorageLocationRequest request) {
        authorization.requireManager(actorId);
        validate(request);
        StorageLocation.validateScope(request.type(), request.storeId());
        if (request.type() == StorageLocationType.INTERNAL) requireActiveStore(lockStore(request.storeId()));
        return StorageLocationResponse.from(save(StorageLocation.create(request.name(), request.type(),
                request.storeId(), Instant.now(clock))));
    }

    @Transactional
    public StorageLocationResponse update(Long actorId, Long id, UpdateStorageLocationRequest request) {
        authorization.requireManager(actorId);
        validate(request);
        var owner = locations.findOwner(validId(id)).orElseThrow(() -> new BusinessException(ErrorCode.STORAGE_LOCATION_NOT_FOUND));
        // INTERNAL은 Store → StorageLocation 순서로 잠근다. 공용 위치는 위치만 잠근다.
        Store store = owner.getStoreId() == null ? null : lockStore(owner.getStoreId());
        var location = locations.findByIdForUpdate(id).orElseThrow(() -> new BusinessException(ErrorCode.STORAGE_LOCATION_NOT_FOUND));
        if (request.active() && store != null) requireActiveStore(store);
        location.change(request.name(), request.active(), Instant.now(clock));
        return StorageLocationResponse.from(save(location));
    }

    public StorageLocationPageResponse list(Long actorId, StorageLocationType type, Long storeId,
            boolean includeInactive, int page, int size) {
        requireReader(actorId, includeInactive);
        if (storeId != null) validId(storeId);
        if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED);
        }
        return StorageLocationPageResponse.from(locations.findPage(type, storeId, includeInactive,
                PageRequest.of(page, size, Sort.by("id"))));
    }

    public StorageLocationResponse get(Long actorId, Long id, boolean includeInactive) {
        requireReader(actorId, includeInactive);
        var location = locations.findById(validId(id)).orElseThrow(() -> new BusinessException(ErrorCode.STORAGE_LOCATION_NOT_FOUND));
        if (!includeInactive && !location.isActive()) throw new BusinessException(ErrorCode.STORAGE_LOCATION_NOT_FOUND);
        return StorageLocationResponse.from(location);
    }

    private StorageLocation save(StorageLocation location) {
        try { return locations.saveAndFlush(location); }
        catch (DataIntegrityViolationException exception) {
            for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
                if (cause instanceof ConstraintViolationException violation) {
                    String name = violation.getConstraintName();
                    if ("uk_storage_locations_scope_name".equals(name)
                            || (name != null && name.endsWith(".uk_storage_locations_scope_name"))) {
                        throw new BusinessException(ErrorCode.DUPLICATE_STORAGE_LOCATION);
                    }
                }
            }
            throw exception;
        }
    }

    private Store lockStore(Long id) {
        return stores.findByIdForUpdate(id).orElseThrow(() -> new BusinessException(ErrorCode.STORE_NOT_FOUND));
    }
    private void requireActiveStore(Store store) {
        if (!store.isActive()) throw new BusinessException(ErrorCode.STORAGE_LOCATION_STORE_INACTIVE);
    }
    private void requireReader(Long actorId, boolean includeInactive) {
        if (includeInactive) authorization.requireManager(actorId);
        else authorization.requireActive(actorId);
    }
    private Long validId(Long id) {
        if (id == null || id <= 0) throw new BusinessException(ErrorCode.VALIDATION_FAILED);
        return id;
    }
    private void validate(Object request) {
        if (request == null || !validator.validate(request).isEmpty()) throw new BusinessException(ErrorCode.VALIDATION_FAILED);
    }
}
