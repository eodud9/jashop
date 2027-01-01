package com.jashop.backend.inventory.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import com.jashop.backend.global.error.*;
import com.jashop.backend.inventory.api.dto.*;
import com.jashop.backend.inventory.domain.*;
import com.jashop.backend.inventory.infrastructure.StockFetchRequestRepository;
import com.jashop.backend.staffing.application.CurrentWorkStatusService;
import com.jashop.backend.staffing.domain.WorkLocationStatus;
import com.jashop.backend.staffing.domain.FieldActivity.State;
import com.jashop.backend.staffing.infrastructure.FieldOperationsRepository;
import com.jashop.backend.user.infrastructure.UserRepository;
import com.jashop.backend.user.application.UserAuthorizationService;
import com.jashop.backend.user.domain.UserRole;
import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly=true)
public class StockFetchService {
    private final StockFetchRequestRepository requests;
    private final StockVerificationService verification;
    private final UserAuthorizationService authorization;
    private final CurrentWorkStatusService current;
    private final Clock clock;
    private final FieldOperationsRepository operations;
    private final UserRepository users;
    public StockFetchService(StockFetchRequestRepository requests, StockVerificationService verification,
            UserAuthorizationService authorization, CurrentWorkStatusService current, Clock clock, FieldOperationsRepository operations, UserRepository users) {
        this.requests=requests; this.verification=verification; this.authorization=authorization; this.current=current; this.clock=clock; this.operations=operations; this.users=users;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public StockFetchResponse create(Long actor, CreateStockFetchRequest request) {
        verification.validate(request);
        var work=verification.workStatus(actor);
        verification.requireWorking(work,null);
        verification.lockActiveStore(work.currentStoreId());
        var location=verification.lockItem(request.productVariantId(),request.storageLocationId(),true);
        if (location.getType()!=StorageLocationType.SHARED_EXTERNAL) throw new BusinessException(ErrorCode.STOCK_FETCH_SHARED_ONLY);
        return StockFetchResponse.from(requests.saveAndFlush(StockFetchRequest.create(request.productVariantId(),location.getId(),
                actor,work.currentStoreId(),request.requestedQuantity(),Instant.now(clock))));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public StockFetchResponse accept(Long actor, Long id) {
        var work=verification.workStatus(actor);
        var request=lock(id);
        verification.requireWorking(work,request.getDestinationStoreId());
        verification.lockActiveStore(work.currentStoreId());
        verification.lockItem(request.getProductVariantId(),request.getStorageLocationId(),true);
        if (request.getAssignedTo() == null) {
            requireFree(actor, id);
            if (!requests.findUnfinishedForUpdate(actor).isEmpty()) throw new BusinessException(ErrorCode.FIELD_ACTIVITY_CONFLICT);
        }
        request.accept(actor,Instant.now(clock));
        return StockFetchResponse.from(requests.saveAndFlush(request));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public StockFetchResponse pickup(Long actor, Long id, PickupStockFetchRequest body) {
        verification.validate(body);
        var work=verification.workStatus(actor);
        var request=lock(id);
        request.requireAssignee(actor);
        String note=verification.normalizeNote(body.note());
        // 동일 내용의 재전송은 확인 이력·최신값을 다시 쓰지 않는다.
        if (request.getActualQuantity()!=null) {
            request.pickup(actor,body.actualQuantity(),body.remainingQuantity(),note,Instant.now(clock));
            return StockFetchResponse.from(request);
        }
        verification.requireWorking(work,request.getDestinationStoreId());
        requireFree(actor, id);
        // 수락 후 마스터 비활성화로 기존 업무를 종료하지 못하는 상황을 피한다.
        verification.lockItem(request.getProductVariantId(),request.getStorageLocationId(),false);
        Instant now=Instant.now(clock);
        request.pickup(actor,body.actualQuantity(),body.remainingQuantity(),note,now);
        verification.recordLocked(request.getId(),request.getProductVariantId(),request.getStorageLocationId(),
                body.remainingQuantity(),actor,now,note);
        return StockFetchResponse.from(requests.saveAndFlush(request));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public StockFetchResponse complete(Long actor, Long id) {
        var work=verification.workStatus(actor);
        var request=lock(id);
        request.requireAssignee(actor);
        if (request.getStatus()!=StockFetchStatus.COMPLETED) verification.requireWorking(work,request.getDestinationStoreId());
        request.complete(actor,Instant.now(clock));
        return StockFetchResponse.from(requests.saveAndFlush(request));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public StockFetchResponse depart(Long actor, Long id) {
        var work = verification.workStatus(actor);
        var request = lock(id);
        request.requireAssignee(actor);
        verification.requireWorking(work, request.getDestinationStoreId());
        requireFree(actor, id);
        request.depart(actor, Instant.now(clock));
        return StockFetchResponse.from(requests.saveAndFlush(request));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public StockFetchResponse confirmReturn(Long actor, Long id) {
        var work = verification.workStatus(actor);
        var request = lock(id);
        verification.requireWorking(work, request.getDestinationStoreId());
        request.confirmReturn(actor, Instant.now(clock));
        return StockFetchResponse.from(requests.saveAndFlush(request));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public StockFetchResponse release(Long actor, Long id, String reason) {
        var visible = requests.findAssignment(verification.validId(id))
                .orElseThrow(() -> new BusinessException(ErrorCode.STOCK_FETCH_NOT_FOUND));
        var supervisor = authorization.requireActive(actor);
        if (supervisor.getRole() != UserRole.MANAGER) {
            authorization.requireStoreAssistantManager(actor, visible.getDestinationStoreId());
        }
        if (visible.getAssignedTo() == null) throw new BusinessException(ErrorCode.STOCK_FETCH_INVALID_STATE);
        users.findByIdForUpdate(visible.getAssignedTo()).orElseThrow();
        var request = lock(id);
        request.release(actor, reason, Instant.now(clock));
        return StockFetchResponse.from(requests.saveAndFlush(request));
    }

    private void requireFree(Long actor, Long requestId) {
        if (operations.active(actor, true).stream().anyMatch(a -> a.supportRequestId() == null && a.state() != State.ASSIGNED)
                || requests.findAwayForUpdate(actor).stream().anyMatch(other -> !other.equals(requestId))) {
            throw new BusinessException(ErrorCode.FIELD_ACTIVITY_CONFLICT);
        }
    }

    public StockFetchResponse get(Long actor, Long id) {
        authorization.requireActive(actor);
        var request=requests.findById(verification.validId(id)).orElseThrow(() -> new BusinessException(ErrorCode.STOCK_FETCH_NOT_FOUND));
        if (!Objects.equals(actor,request.getRequestedBy()) && !Objects.equals(actor,request.getAssignedTo())) requireReader(actor,request.getDestinationStoreId());
        return StockFetchResponse.from(request);
    }
    public StockFetchPageResponse list(Long actor, Long storeId, int page, int size) {
        verification.validId(storeId);
        requireReader(actor,storeId);
        return StockFetchPageResponse.from(requests.findByDestinationStoreId(storeId,page(page,size)));
    }
    public StockFetchPageResponse mine(Long actor, int page, int size) {
        authorization.requireActive(actor);
        return StockFetchPageResponse.from(requests.findByRequestedBy(actor,page(page,size)));
    }
    private void requireReader(Long actor, Long storeId) {
        var user=authorization.requireActive(actor);
        if (user.getRole()==UserRole.MANAGER || (user.getRole()==UserRole.ASSISTANT_MANAGER && Objects.equals(user.getHomeStoreId(),storeId))) return;
        var work=current.current(actor);
        if (work.status()!=WorkLocationStatus.WORKING || !Objects.equals(work.currentStoreId(),storeId)) throw new BusinessException(ErrorCode.STORE_ACCESS_DENIED);
    }
    private PageRequest page(int page, int size) {
        if (page<0 || size<1 || size>100 || (long)page*size>Integer.MAX_VALUE) throw new BusinessException(ErrorCode.VALIDATION_FAILED);
        return PageRequest.of(page,size,Sort.by(Sort.Direction.DESC,"id"));
    }
    private StockFetchRequest lock(Long id) {
        return requests.findByIdForUpdate(verification.validId(id)).orElseThrow(() -> new BusinessException(ErrorCode.STOCK_FETCH_NOT_FOUND));
    }
}
