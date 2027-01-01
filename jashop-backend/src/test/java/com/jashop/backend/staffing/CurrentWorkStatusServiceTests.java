package com.jashop.backend.staffing;

import java.time.*;
import com.jashop.backend.global.error.BusinessException;
import com.jashop.backend.global.error.ErrorCode;
import com.jashop.backend.staffing.application.CurrentWorkStatusService;
import com.jashop.backend.staffing.domain.*;
import com.jashop.backend.store.domain.Store;
import com.jashop.backend.store.infrastructure.StoreRepository;
import com.jashop.backend.support.JwtTestSupport;
import com.jashop.backend.user.domain.*;
import com.jashop.backend.user.infrastructure.UserRepository;
import com.jashop.backend.workforce.api.dto.*;
import com.jashop.backend.workforce.application.*;
import com.jashop.backend.workforce.domain.*;
import com.jashop.backend.workforce.infrastructure.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.mysql.MySQLContainer;

import static org.assertj.core.api.Assertions.*;

@SpringBootTest
@Import(CurrentWorkStatusServiceTests.TimeConfig.class)
@Testcontainers
class CurrentWorkStatusServiceTests extends JwtTestSupport {
    @Container @ServiceConnection
    static final MySQLContainer mysql = new MySQLContainer("mysql:8.4");
    static final Instant NOW = Instant.parse("2026-12-10T09:00:00.123456Z");
    @Autowired CurrentWorkStatusService current;
    @Autowired AttendanceService attendanceService;
    @Autowired AttendanceManagementService management;
    @Autowired AttendanceRepository attendances;
    @Autowired WorkScheduleRepository schedules;
    @Autowired StoreRepository stores;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    Long manager, staff, assistant, home, workStore;

    @BeforeEach
    void prepare() {
        jdbc.update("DELETE FROM attendance_checkout_requests");
        attendances.deleteAll(); schedules.deleteAll();
        jdbc.update("UPDATE users SET approved_by=NULL");
        users.deleteAll(); stores.deleteAll();
        home = stores.saveAndFlush(Store.create("HOME", "소속매장", NOW)).getId();
        workStore = stores.saveAndFlush(Store.create("WORK", "근무매장", NOW)).getId();
        manager = users.saveAndFlush(User.createInitialManager("manager@example.com", "hash", "총괄", NOW)).getId();
        staff = employee("staff", UserRole.STAFF, home);
        assistant = employee("assistant", UserRole.ASSISTANT_MANAGER, workStore);
    }

    @Test
    void noCheckInMeansOffDutyEvenWithScheduledWork() {
        assertOffDuty();
        schedule(NOW.minusSeconds(3600));
        assertOffDuty();
    }

    @Test
    void usesActualScheduleStoreRatherThanHomeStore() {
        var schedule = schedule(NOW.minusSeconds(3600));
        attendanceService.checkIn(staff, new CheckInRequest(schedule.getId()));
        assertThat(current.current(staff)).isEqualTo(new CurrentWorkStatus(staff, WorkLocationStatus.WORKING, workStore));
    }

    @Test
    void employeeCheckoutMakesUserOffDuty() {
        var schedule = schedule(NOW.minusSeconds(3600));
        var attendance = attendanceService.checkIn(staff, new CheckInRequest(schedule.getId()));
        attendanceService.checkOut(staff, attendance.id(), "status-test");
        assertOffDuty();
    }

    @Test
    void operationalClosureMakesUserOffDutyWithoutFabricatingEmployeeCheckout() {
        var schedule = schedule(NOW.minusSeconds(3600));
        var attendance = attendances.saveAndFlush(Attendance.checkIn(schedule, NOW.minusSeconds(3600)));
        management.approve(assistant, attendance.getId(), new ApproveAttendanceRequest(OffsetDateTime.parse("2026-12-10T18:00:00+09:00")));
        assertThat(attendances.findById(attendance.getId()).orElseThrow().getCheckOutAt()).isNull();
        assertOffDuty();
    }

    @Test
    void unclosedPreviousDayAttendanceAndInactiveStoreDoNotSilentlyEndWork() {
        var schedule = schedule(NOW.minusSeconds(86400));
        attendances.saveAndFlush(Attendance.checkIn(schedule, NOW.minusSeconds(86400)));
        jdbc.update("UPDATE stores SET active=false WHERE id=?", workStore);
        assertThat(current.current(staff).status()).isEqualTo(WorkLocationStatus.WORKING);
        assertThat(current.current(staff).currentStoreId()).isEqualTo(workStore);
    }

    @Test
    void multipleUnclosedAttendancesAreReportedAsInvalidInsteadOfChoosingOne() {
        for (Instant date : new Instant[] {NOW.minusSeconds(86400), NOW}) {
            var schedule = schedule(date);
            // API는 중복 출근을 차단한다. 손상된 데이터에 대한 판정 방어를 검증한다.
            attendances.saveAndFlush(Attendance.checkIn(schedule, date));
        }
        assertError(staff, ErrorCode.ATTENDANCE_INVALID_STATE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "REJECTED", "INACTIVE"})
    void rejectsNonActiveUsers(String state) {
        jdbc.update("UPDATE users SET status=? WHERE id=?", state, staff);
        assertError(staff, ErrorCode.valueOf("ACCOUNT_" + state));
    }

    @Test
    void missingOrUnauthenticatedUserCannotBeTreatedAsOffDuty() {
        assertError(null, ErrorCode.UNAUTHENTICATED);
        assertError(Long.MAX_VALUE, ErrorCode.UNAUTHENTICATED);
    }

    private void assertOffDuty() {
        assertThat(current.current(staff)).isEqualTo(new CurrentWorkStatus(staff, WorkLocationStatus.OFF_DUTY, null));
    }
    private void assertError(Long id, ErrorCode code) {
        assertThatThrownBy(() -> current.current(id)).isInstanceOfSatisfying(BusinessException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(code));
    }
    private WorkSchedule schedule(Instant start) {
        return schedules.saveAndFlush(WorkSchedule.create(staff, workStore, start, null, manager, NOW));
    }
    private Long employee(String name, UserRole role, Long homeStore) {
        var user = User.createPending(name + "@example.com", "hash", name, NOW);
        user.approve(role, homeStore, manager, NOW);
        return users.saveAndFlush(user).getId();
    }
    @TestConfiguration(proxyBeanMethods = false)
    static class TimeConfig { @Bean @Primary Clock statusClock() { return Clock.fixed(NOW, ZoneOffset.UTC); } }
}
