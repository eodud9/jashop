package com.jashop.backend.staffing.application;

import com.jashop.backend.global.error.BusinessException;
import com.jashop.backend.global.error.ErrorCode;
import com.jashop.backend.staffing.domain.FieldActivity;
import com.jashop.backend.staffing.domain.FieldActivity.State;
import com.jashop.backend.staffing.infrastructure.FieldOperationsRepository;
import com.jashop.backend.store.domain.Store;
import com.jashop.backend.store.infrastructure.StoreRepository;
import com.jashop.backend.user.application.UserAuthorizationService;
import com.jashop.backend.user.domain.UserRole;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StaffBoardService {
    private final JdbcTemplate jdbc;
    private final FieldOperationsRepository activities;
    private final StoreRepository stores;
    private final UserAuthorizationService authorization;

    public StaffBoardService(JdbcTemplate jdbc, FieldOperationsRepository activities, StoreRepository stores,
            UserAuthorizationService authorization) {
        this.jdbc = jdbc;
        this.activities = activities;
        this.stores = stores;
        this.authorization = authorization;
    }

    public record Board(Long viewerTeamId, List<Location> stores, List<Member> members) {}
    public record Location(Long id, String name, long onsiteCount) {}
    public record Member(Long userId, String name, Long teamStoreId, Long onsiteStoreId, String state,
            String title, String destination, Instant changedAt, Long activityId, Long stockFetchId) {}
    private record Shift(Long user, String name, Long store, Instant checkIn) {}
    private record Fetch(Long id, String title, String destination, String state, Instant changed) {}

    @Transactional(readOnly = true)
    public Board board(Long actor) {
        var user = authorization.requireActive(actor);
        List<Shift> shifts = jdbc.query("""
                SELECT s.user_id, u.name, s.store_id, a.check_in_at
                FROM attendances a JOIN work_schedules s ON s.id = a.work_schedule_id
                JOIN users u ON u.id = s.user_id WHERE a.closed_at IS NULL AND u.status = 'ACTIVE'
                ORDER BY u.name, u.id
                """, (rs, row) -> new Shift(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getObject(4, LocalDateTime.class).toInstant(ZoneOffset.UTC)));
        var open = activities.active().stream().collect(Collectors.groupingBy(FieldActivity::workerId));
        if (shifts.stream().map(Shift::user).distinct().count() != shifts.size()) {
            throw new BusinessException(ErrorCode.ATTENDANCE_INVALID_STATE);
        }
        Map<Long, Fetch> fetches = activeFetches();
        Shift viewer = shifts.stream().filter(s -> s.user().equals(actor)).findFirst().orElse(null);
        Long scope = user.getRole() == UserRole.ASSISTANT_MANAGER ? user.getHomeStoreId()
                : viewer == null ? null : team(viewer, support(open.getOrDefault(actor, List.of())));
        boolean all = user.getRole() == UserRole.MANAGER;
        var members = new ArrayList<Member>();
        for (Shift shift : shifts) {
            var personActivities = open.getOrDefault(shift.user(), List.of());
            var support = support(personActivities);
            var team = team(shift, support);
            boolean own = shift.user().equals(actor);
            if (!all && !own && (scope == null || (!scope.equals(shift.store()) && !scope.equals(team)))) continue;
            boolean redacted = !all && !own && !Objects.equals(scope, team) && support != null;
            var general = personActivities.stream().filter(a -> a.supportRequestId() == null).findFirst().orElse(null);
            members.add(member(shift, team, support, general, fetches.get(shift.user()), redacted, own || all
                    || (user.getRole() == UserRole.ASSISTANT_MANAGER && Objects.equals(scope, team))));
        }

        var locations = stores.findAll().stream().filter(Store::isActive)
                .filter(s -> all || Objects.equals(s.getId(), scope))
                .sorted(java.util.Comparator.comparing(Store::getId))
                .map(s -> new Location(s.getId(), s.getName(), members.stream()
                        .filter(m -> s.getId().equals(m.onsiteStoreId())).count())).toList();
        return new Board(scope, locations, members);
    }

    private Member member(Shift shift, Long team, FieldActivity support, FieldActivity general, Fetch fetch,
            boolean redacted, boolean showActions) {
        if (redacted) {
            return new Member(shift.user(), shift.name(), shift.store(), null, "SUPPORT_AWAY", "다른 매장 지원 중",
                    support.destination(), support.startedAt(), null, null);
        }
        if (support != null && (support.state() == State.OUTBOUND || support.state() == State.RETURNING)) {
            return new Member(shift.user(), shift.name(), team, null, "SUPPORT_" + support.state(),
                    support.title(), support.destination(), support.changedAt(), showActions ? support.id() : null, null);
        }
        if (fetch != null && !"ACCEPTED".equals(fetch.state())) {
            return new Member(shift.user(), shift.name(), team, null, fetch.state(), fetch.title(),
                    fetch.destination(), fetch.changed(), null, showActions ? fetch.id() : null);
        }
        if (general != null) {
            return new Member(shift.user(), shift.name(), team, general.state() == State.ASSIGNED ? team : null,
                    "TASK_" + general.state(), general.title(), general.destination(),
                    general.changedAt(), showActions ? general.id() : null, null);
        }
        if (fetch != null) {
            return new Member(shift.user(), shift.name(), team, team, "FETCH_ASSIGNED", fetch.title(),
                    fetch.destination(), fetch.changed(), null, showActions ? fetch.id() : null);
        }
        if (support != null) {
            return new Member(shift.user(), shift.name(), team, team, "SUPPORT_" + support.state(), support.title(),
                    support.destination(), support.changedAt(), showActions ? support.id() : null, null);
        }
        return new Member(shift.user(), shift.name(), team, team, "ONSITE", null, null, shift.checkIn(), null, null);
    }

    private FieldActivity support(List<FieldActivity> rows) {
        return rows.stream().filter(a -> a.supportRequestId() != null).findFirst().orElse(null);
    }

    private Long team(Shift shift, FieldActivity support) {
        if (support != null && (support.state() == State.ARRIVED || support.state() == State.RETURNING)) return support.destinationStoreId();
        return shift.store();
    }

    private Map<Long, Fetch> activeFetches() {
        var result = new HashMap<Long, Fetch>();
        jdbc.query("""
                SELECT r.id, r.assigned_to, p.name, v.sku, r.requested_quantity, l.name,
                    CASE WHEN r.released_at IS NOT NULL THEN 'FETCH_RELEASED_AWAY'
                         WHEN r.status = 'ACCEPTED' AND r.outbound_at IS NOT NULL THEN 'FETCH_OUTBOUND'
                         WHEN r.status IN ('IN_TRANSIT','UNAVAILABLE') THEN 'FETCH_RETURNING'
                         ELSE r.status END,
                    COALESCE(r.released_at, r.completed_at, r.departed_at, r.outbound_at, r.accepted_at)
                FROM stock_fetch_requests r JOIN product_variants v ON v.id = r.product_variant_id
                JOIN products p ON p.id = v.product_id JOIN storage_locations l ON l.id = r.storage_location_id
                WHERE r.returned_at IS NULL AND (
                    (r.released_at IS NULL AND (r.status IN ('ACCEPTED','IN_TRANSIT')
                        OR (r.status='UNAVAILABLE' AND r.outbound_at IS NOT NULL)))
                    OR (r.released_at IS NOT NULL AND COALESCE(r.outbound_at, r.departed_at) IS NOT NULL))
                ORDER BY (r.status = 'ACCEPTED' AND r.outbound_at IS NULL) ASC, r.id DESC
                """, rs -> {
            long worker = rs.getLong(2);
            var changed = rs.getObject(8, LocalDateTime.class).toInstant(ZoneOffset.UTC);
            result.putIfAbsent(worker, new Fetch(rs.getLong(1),
                    rs.getString(3) + " · " + rs.getString(4) + " · " + rs.getInt(5) + "개 가져오기",
                    rs.getString(6), rs.getString(7), changed));
        });
        return result;
    }
}
