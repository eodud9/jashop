package com.jashop.backend.staffing.application;

import com.jashop.backend.global.error.BusinessException;
import com.jashop.backend.global.error.ErrorCode;
import com.jashop.backend.staffing.domain.CurrentWorkStatus;
import com.jashop.backend.staffing.infrastructure.FieldOperationsRepository;
import com.jashop.backend.staffing.domain.WorkLocationStatus;
import com.jashop.backend.user.application.UserAuthorizationService;
import com.jashop.backend.workforce.infrastructure.AttendanceRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import com.jashop.backend.user.infrastructure.UserRepository;

/** 내부 공통 조회 서비스. 업무 명령의 자격 검사는 후속 명령의 User 잠금 규약에 참여해야 한다. */
@Service
@Transactional(readOnly = true)
public class CurrentWorkStatusService {
    private final AttendanceRepository attendances;
    private final UserAuthorizationService authorization;
    private final UserRepository users;

    private final FieldOperationsRepository operations;

    public CurrentWorkStatusService(AttendanceRepository attendances, UserAuthorizationService authorization, UserRepository users,
            FieldOperationsRepository operations) {
        this.attendances = attendances;
        this.authorization = authorization;
        this.users = users;
        this.operations = operations;
    }

    public CurrentWorkStatus current(Long userId) {
        authorization.requireActive(userId);
        // 출퇴근과 일정 매장을 한 쿼리로 읽는다. 소속 매장이나 예정 시각으로 근무를 추정하지 않는다.
        return resolve(userId, attendances.findActiveStoreIds(userId), false);
    }

    /** 명령 트랜잭션의 User 잠금에 참여하고 RR 스냅샷 대신 최신 잠금 읽기를 사용한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public CurrentWorkStatus currentForUpdate(Long userId) {
        if (userId == null) throw new BusinessException(ErrorCode.UNAUTHENTICATED);
        users.findByIdForUpdate(userId).orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHENTICATED));
        authorization.requireActive(userId);
        return resolve(userId, attendances.findActiveStoreIdsForUpdate(userId), true);
    }

    private CurrentWorkStatus resolve(Long userId, java.util.List<Long> stores, boolean lock) {
        if (stores.size() > 1) throw new BusinessException(ErrorCode.ATTENDANCE_INVALID_STATE);
        if (stores.isEmpty()) return new CurrentWorkStatus(userId, WorkLocationStatus.OFF_DUTY, null);
        return operations.active(userId, lock).stream().filter(a -> a.supportRequestId() != null).findFirst()
                .map(a -> switch (a.state()) {
                    case OUTBOUND -> new CurrentWorkStatus(userId, WorkLocationStatus.MOVING, null);
                    case ARRIVED -> new CurrentWorkStatus(userId, WorkLocationStatus.WORKING, a.destinationStoreId());
                    case RETURNING -> new CurrentWorkStatus(userId, WorkLocationStatus.RETURNING, null);
                    default -> new CurrentWorkStatus(userId, WorkLocationStatus.WORKING, stores.getFirst());
                }).orElseGet(() -> new CurrentWorkStatus(userId, WorkLocationStatus.WORKING, stores.getFirst()));
    }
}
