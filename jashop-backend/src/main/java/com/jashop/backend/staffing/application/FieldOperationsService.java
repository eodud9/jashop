package com.jashop.backend.staffing.application;

import com.jashop.backend.global.error.BusinessException;
import com.jashop.backend.global.error.ErrorCode;
import com.jashop.backend.inventory.infrastructure.StockFetchRequestRepository;
import com.jashop.backend.staffing.domain.FieldActivity;
import com.jashop.backend.staffing.domain.FieldActivity.State;
import com.jashop.backend.staffing.domain.SupportRequest;
import com.jashop.backend.staffing.domain.WorkLocationStatus;
import com.jashop.backend.staffing.infrastructure.FieldOperationsRepository;
import com.jashop.backend.store.infrastructure.StoreRepository;
import com.jashop.backend.user.application.UserAuthorizationService;
import com.jashop.backend.user.domain.UserRole;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FieldOperationsService {
    private final FieldOperationsRepository activities;
    private final CurrentWorkStatusService current;
    private final UserAuthorizationService authorization;
    private final StoreRepository stores;
    private final StockFetchRequestRepository fetches;
    private final Clock clock;

    public FieldOperationsService(FieldOperationsRepository activities, CurrentWorkStatusService current,
            UserAuthorizationService authorization, StoreRepository stores, StockFetchRequestRepository fetches,
            Clock clock) {
        this.activities = activities;
        this.current = current;
        this.authorization = authorization;
        this.stores = stores;
        this.fetches = fetches;
        this.clock = clock;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public FieldActivity create(Long actor, Long worker, String title, String destination) {
        Long team = workingTeam(worker);
        boolean own = Objects.equals(actor, worker);
        if (!own) requireSupervisor(actor, team);
        if (!noGeneralWork(worker)) throw conflict();
        if (own) requireNoFetch(worker);
        return activities.create(worker, team, actor, null, title.strip(), destination.strip(),
                own ? State.OUTBOUND : State.ASSIGNED, clock.instant());
    }

    public enum Action { START, ARRIVE, FINISH, RETURN, CANCEL }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public FieldActivity transition(Long actor, Long id, Action action) {
        // Find the owner first, then serialize state changes on that User row.
        var initial = findActivity(id);
        if (action == Action.CANCEL) {
            requireSupervisor(actor, initial.teamStoreId());
        } else if (initial.supportRequestId() != null && action == Action.FINISH) {
            requireSupervisor(actor, initial.destinationStoreId());
        } else if (!Objects.equals(actor, initial.workerId())) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED);
        }
        var work = current.currentForUpdate(initial.workerId());
        var item = activities.active(initial.workerId(), true).stream().filter(a -> a.id().equals(id))
                .findFirst().orElseThrow(FieldOperationsService::conflict);
        boolean support = item.supportRequestId() != null;
        Long worker = item.workerId();
        if (action == Action.CANCEL) {
            requireState(item, State.ASSIGNED);
            return activities.transition(id, State.CANCELLED, clock.instant());
        }
        State next = switch (action) {
            case START -> {
                requireState(item, State.ASSIGNED);
                if (!Objects.equals(work.currentStoreId(), item.teamStoreId())) throw conflict();
                if (support && !noGeneralWork(worker)) throw conflict();
                requireNoFetch(worker);
                yield State.OUTBOUND;
            }
            case ARRIVE -> {
                if (!support) throw conflict();
                requireState(item, State.OUTBOUND);
                yield State.ARRIVED;
            }
            case FINISH -> {
                requireState(item, support ? State.ARRIVED : State.OUTBOUND);
                if (support && !noGeneralWork(worker)) throw conflict();
                if (support) requireNoFetch(worker);
                yield State.RETURNING;
            }
            case RETURN -> {
                requireState(item, State.RETURNING);
                yield State.COMPLETED;
            }
            case CANCEL -> throw conflict();
        };
        return activities.transition(id, next, clock.instant());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public SupportRequest requestSupport(Long actor, Long requestingStore, Long sourceStore, int headcount) {
        requireSupervisor(actor, requestingStore);
        if (requestingStore.equals(sourceStore)) throw new BusinessException(ErrorCode.VALIDATION_FAILED);
        requireActiveStore(requestingStore);
        requireActiveStore(sourceStore);
        return activities.createSupport(actor, requestingStore, sourceStore, headcount, clock.instant());
    }

    @Transactional(readOnly = true)
    public List<SupportRequest> supportRequests(Long actor, Long store) {
        var user = authorization.requireActive(actor);
        if (user.getRole() == UserRole.MANAGER) return activities.supportFor(store);
        requireSupervisor(actor, store);
        return activities.supportFor(store);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public SupportRequest decide(Long actor, Long id, boolean approve, List<Long> workers) {
        var request = activities.support(id, false)
                .orElseThrow(() -> new BusinessException(ErrorCode.SUPPORT_REQUEST_NOT_FOUND));
        requireSupervisor(actor, request.sourceStoreId());
        if (approve) {
            if (workers.size() != request.headcount() || workers.stream().distinct().count() != workers.size()) {
                throw new BusinessException(ErrorCode.VALIDATION_FAILED);
            }
            for (Long worker : workers.stream().sorted().toList()) {
                if (!Objects.equals(workingTeam(worker), request.sourceStoreId())
                        || !activities.active(worker, true).isEmpty()) throw conflict();
                requireNoFetch(worker);
            }
        } else if (!workers.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED);
        }

        var locked = activities.support(id, true).orElseThrow();
        if (locked.state() != SupportRequest.State.REQUESTED) throw conflict();
        var now = clock.instant();
        if (approve) {
            String destination = requireActiveStore(request.requestingStoreId());
            requireActiveStore(request.sourceStoreId());
            for (Long worker : workers) {
                activities.create(worker, request.sourceStoreId(), actor, id, "매장 지원", destination, State.ASSIGNED, now);
            }
        }
        return activities.decide(id, actor, approve ? SupportRequest.State.APPROVED : SupportRequest.State.REJECTED, now);
    }

    private boolean noGeneralWork(Long worker) {
        return activities.active(worker, true).stream().noneMatch(a -> a.supportRequestId() == null);
    }

    private Long workingTeam(Long worker) {
        var status = current.currentForUpdate(worker);
        if (status.status() != WorkLocationStatus.WORKING) throw new BusinessException(ErrorCode.WORKING_REQUIRED);
        requireActiveStore(status.currentStoreId());
        return status.currentStoreId();
    }

    private void requireNoFetch(Long worker) {
        if (!fetches.findUnfinishedForUpdate(worker).isEmpty() || !fetches.findAwayForUpdate(worker).isEmpty()) {
            throw conflict();
        }
    }

    private FieldActivity findActivity(Long id) {
        return activities.find(id).orElseThrow(() -> new BusinessException(ErrorCode.FIELD_ACTIVITY_NOT_FOUND));
    }

    private String requireActiveStore(Long id) {
        var store = stores.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.STORE_NOT_FOUND));
        if (!store.isActive()) throw new BusinessException(ErrorCode.STORE_INACTIVE);
        return store.getName();
    }

    private void requireSupervisor(Long actor, Long store) {
        if (authorization.requireActive(actor).getRole() != UserRole.MANAGER) {
            authorization.requireStoreAssistantManager(actor, store);
        }
    }

    private static void requireState(FieldActivity activity, State expected) {
        if (activity.state() != expected) throw conflict();
    }

    private static BusinessException conflict() {
        return new BusinessException(ErrorCode.FIELD_ACTIVITY_CONFLICT);
    }
}
