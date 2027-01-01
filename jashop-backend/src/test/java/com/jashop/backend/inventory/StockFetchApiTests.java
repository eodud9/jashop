package com.jashop.backend.inventory;

import java.sql.DriverManager;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import com.jashop.backend.auth.session.application.AuthSessionService;
import com.jashop.backend.catalog.domain.*;
import com.jashop.backend.catalog.infrastructure.*;
import com.jashop.backend.global.error.*;
import com.jashop.backend.inventory.api.dto.*;
import com.jashop.backend.inventory.application.*;
import com.jashop.backend.inventory.domain.*;
import com.jashop.backend.inventory.infrastructure.*;
import com.jashop.backend.store.domain.Store;
import com.jashop.backend.store.infrastructure.StoreRepository;
import com.jashop.backend.support.JwtTestSupport;
import com.jashop.backend.user.domain.*;
import com.jashop.backend.user.infrastructure.UserRepository;
import com.jashop.backend.workforce.api.dto.*;
import com.jashop.backend.workforce.application.*;
import com.jashop.backend.workforce.domain.*;
import com.jashop.backend.workforce.infrastructure.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.*;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.mysql.MySQLContainer;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Import(StockFetchApiTests.TimeConfig.class)
@Testcontainers
class StockFetchApiTests extends JwtTestSupport {
    @Container @ServiceConnection static final MySQLContainer mysql=new MySQLContainer("mysql:8.4");
    static final Instant NOW=Instant.parse("2026-12-10T09:30:00.123456Z");
    static final String BASE="/api/v1/stock-fetch-requests";
    @Autowired MockMvc mvc;
    @Autowired StockFetchService fetch;
    @Autowired com.jashop.backend.staffing.application.FieldOperationsService fieldOperations;
    @Autowired StockVerificationService verification;
    @Autowired StockFetchRequestRepository requests;
    @Autowired StockVerificationRepository verifications;
    @MockitoSpyBean StockRecordRepository records;
    @Autowired StorageLocationRepository locations;
    @Autowired ProductRepository products;
    @Autowired ProductVariantRepository variants;
    @Autowired UserRepository users;
    @Autowired StoreRepository stores;
    @Autowired AttendanceRepository attendances;
    @Autowired WorkScheduleRepository schedules;
    @Autowired AttendanceService attendance;
    @Autowired AttendanceManagementService management;
    @Autowired AuthSessionService sessions;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    Long manager,requester,picker,colleague,outsider,assistant,store,otherStore,variant,product,shared,internal;
    Map<Long,Long> attendanceIds;

    @BeforeEach void prepare() {
        jdbc.update("DELETE FROM field_activities");
        jdbc.update("DELETE FROM support_requests");
        verifications.deleteAll(); requests.deleteAll(); records.deleteAll();
        jdbc.update("DELETE FROM attendance_checkout_requests");
        attendances.deleteAll(); schedules.deleteAll(); variants.deleteAll(); products.deleteAll(); locations.deleteAll();
        jdbc.update("UPDATE auth_sessions SET replaced_by_id=NULL"); jdbc.update("DELETE FROM auth_sessions");
        jdbc.update("UPDATE users SET approved_by=NULL"); users.deleteAll(); stores.deleteAll();
        store=stores.saveAndFlush(Store.create("FETCH","요청매장",NOW)).getId();
        otherStore=stores.saveAndFlush(Store.create("OTHER","다른매장",NOW)).getId();
        manager=users.saveAndFlush(User.createInitialManager("manager@example.com","hash","총괄",NOW)).getId();
        attendanceIds=new HashMap<>();
        requester=employee("requester",store,UserRole.STAFF);
        picker=employee("picker",store,UserRole.STAFF);
        colleague=employee("colleague",store,UserRole.STAFF);
        outsider=employee("outsider",otherStore,UserRole.STAFF);
        assistant=employee("assistant",store,UserRole.ASSISTANT_MANAGER);
        product=products.saveAndFlush(Product.create("유니폼",null,null,NOW)).getId();
        variant=variants.saveAndFlush(ProductVariant.create(product,"UNIFORM","L",null,NOW)).getId();
        shared=locations.saveAndFlush(StorageLocation.create("143",StorageLocationType.SHARED_EXTERNAL,null,NOW)).getId();
        internal=locations.saveAndFlush(StorageLocation.create("내부창고",StorageLocationType.INTERNAL,store,NOW)).getId();
    }

    private static final String OPERATIONS = "/api/v1/operations";

    @Test void departingForStockAndReturningWithZeroUpdatesOnsitePresence() throws Exception {
        long id = fetch.create(requester, new CreateStockFetchRequest(variant, shared, 5)).id();
        fetch.accept(picker, id);
        var member = "$.members[?(@.userId == " + picker + ")]";
        call(get(OPERATIONS + "/board"), requester).andExpect(status().isOk())
                .andExpect(jsonPath(member + ".state").value(org.hamcrest.Matchers.contains("FETCH_ASSIGNED")));
        call(post(BASE + "/" + id + "/depart"), picker).andExpect(status().isOk());
        call(get(OPERATIONS + "/board"), requester).andExpect(status().isOk())
                .andExpect(jsonPath(member + ".state").value(org.hamcrest.Matchers.contains("FETCH_OUTBOUND")));
        fetch.pickup(picker, id, new PickupStockFetchRequest(0, 0, null));
        assertThatThrownBy(() -> attendance.checkOut(picker, attendanceIds.get(picker), "blocked"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("미완료");
        call(post(BASE + "/" + id + "/return"), picker).andExpect(status().isOk());
        call(get(OPERATIONS + "/board"), requester).andExpect(status().isOk())
                .andExpect(jsonPath(member + ".state").value(org.hamcrest.Matchers.contains("ONSITE")));
    }

    @Test void genericFieldWorkKeepsPersonVisibleUntilActualReturnAndBlocksCheckout() throws Exception {
        call(post(OPERATIONS + "/tasks").contentType("application/json")
                .content(toJson(Map.of("title", "택배 발송", "destination", "우체국"))), picker).andExpect(status().isCreated());
        long activity = jdbc.queryForObject("SELECT id FROM field_activities", Long.class);
        var member = "$.members[?(@.userId == " + picker + ")]";
        call(get(OPERATIONS + "/board"), requester).andExpect(status().isOk())
                .andExpect(jsonPath(member + ".title").value(org.hamcrest.Matchers.contains("택배 발송")));
        call(get(OPERATIONS + "/board"), outsider).andExpect(status().isOk()).andExpect(jsonPath(member).isEmpty());
        move(activity, "FINISH", picker).andExpect(status().isOk());
        assertThatThrownBy(() -> attendance.checkOut(picker, attendanceIds.get(picker), "return-first"))
                .isInstanceOf(BusinessException.class);
        move(activity, "RETURN", picker).andExpect(status().isOk());
        call(get(OPERATIONS + "/board"), requester).andExpect(status().isOk())
                .andExpect(jsonPath(member + ".state").value(org.hamcrest.Matchers.contains("ONSITE")));
    }

    @Test void supportShowsOriginOnlyTheAssignmentWhileDestinationSeesLocalWork() throws Exception {
        long destinationAssistant = employee("destination-assistant", otherStore, UserRole.ASSISTANT_MANAGER);
        call(post(OPERATIONS + "/support-requests").contentType("application/json")
                .content(toJson(Map.of("requestingStoreId", otherStore, "sourceStoreId", store, "headcount", 1))),
                destinationAssistant).andExpect(status().isCreated());
        long support = jdbc.queryForObject("SELECT id FROM support_requests", Long.class);
        call(post(OPERATIONS + "/support-requests/" + support + "/decision").contentType("application/json")
                .content(toJson(Map.of("approve", true, "workerIds", List.of(picker)))), assistant).andExpect(status().isOk());
        long activity = jdbc.queryForObject("SELECT id FROM field_activities", Long.class);
        move(activity, "START", picker).andExpect(status().isOk());
        var member = "$.members[?(@.userId == " + picker + ")]";
        call(get(OPERATIONS + "/board"), requester).andExpect(status().isOk())
                .andExpect(jsonPath(member + ".state").value(org.hamcrest.Matchers.contains("SUPPORT_OUTBOUND")));
        move(activity, "ARRIVE", picker).andExpect(status().isOk());
        call(get(OPERATIONS + "/board"), outsider).andExpect(status().isOk())
                .andExpect(jsonPath(member + ".onsiteStoreId").value(org.hamcrest.Matchers.contains(otherStore.intValue())));
        call(post(OPERATIONS + "/tasks").contentType("application/json")
                .content(toJson(Map.of("title", "진열대 정리", "destination", "카페 공간"))), picker).andExpect(status().isCreated());
        call(get(OPERATIONS + "/board"), requester).andExpect(status().isOk())
                .andExpect(jsonPath(member + ".state").value(org.hamcrest.Matchers.contains("SUPPORT_AWAY")))
                .andExpect(jsonPath(member + ".title").value(org.hamcrest.Matchers.contains("다른 매장 지원 중")))
                .andExpect(jsonPath(member + ".activityId").value(org.hamcrest.Matchers.contains(org.hamcrest.Matchers.nullValue())));
        call(get(OPERATIONS + "/board"), outsider).andExpect(status().isOk())
                .andExpect(jsonPath(member + ".title").value(org.hamcrest.Matchers.contains("진열대 정리")));
        move(activity, "FINISH", destinationAssistant).andExpect(status().isConflict());
        long local = jdbc.queryForObject("SELECT id FROM field_activities WHERE support_request_id IS NULL", Long.class);
        move(local, "FINISH", picker).andExpect(status().isOk());
        move(local, "RETURN", picker).andExpect(status().isOk());
        move(activity, "FINISH", destinationAssistant).andExpect(status().isOk());
        move(activity, "RETURN", picker).andExpect(status().isOk());
        call(get(OPERATIONS + "/board"), requester).andExpect(status().isOk())
                .andExpect(jsonPath(member + ".onsiteStoreId").value(org.hamcrest.Matchers.contains(store.intValue())));
    }

    @Test void supportDepartureAndStockAcceptanceCannotBothWin() throws Exception {
        long destinationAssistant = employee("support-supervisor", otherStore, UserRole.ASSISTANT_MANAGER);
        var support = fieldOperations.requestSupport(destinationAssistant, otherStore, store, 1);
        fieldOperations.decide(assistant, support.id(), true, List.of(picker));
        long activity = jdbc.queryForObject("SELECT id FROM field_activities", Long.class);
        var request = create(3);
        var gate = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var departing = pool.submit(() -> {
                gate.await();
                return attempt(() -> fieldOperations.transition(picker, activity,
                        com.jashop.backend.staffing.application.FieldOperationsService.Action.START));
            });
            var accepting = pool.submit(() -> {
                gate.await();
                return attempt(() -> fetch.accept(picker, request.id()));
            });
            gate.countDown();
            var departureResult = departing.get(15, TimeUnit.SECONDS);
            var acceptanceResult = accepting.get(15, TimeUnit.SECONDS);
            if ("OK".equals(departureResult)) {
                assertThat(acceptanceResult).isEqualTo("WORKING_REQUIRED");
            } else {
                assertThat(departureResult).isEqualTo("FIELD_ACTIVITY_CONFLICT");
                assertThat(acceptanceResult).isEqualTo("OK");
            }
        }
    }

    @Test void stockReleaseRequiresSupervisorAndKeepsVerificationHistory() throws Exception {
        var request = create(3);
        fetch.accept(picker, request.id());
        fetch.depart(picker, request.id());
        fetch.pickup(picker, request.id(), new PickupStockFetchRequest(2, 7, null));
        String release = BASE + "/" + request.id() + "/release";
        var body = toJson(Map.of("reason", "담당자 교대 확인"));
        call(post(release).contentType("application/json").content(body), outsider).andExpect(status().isForbidden());
        call(post(release).contentType("application/json").content(body), assistant)
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        assertThat(jdbc.queryForObject("SELECT released_by FROM stock_fetch_requests WHERE id = ?", Long.class, request.id()))
                .isEqualTo(assistant);
        assertThat(verifications.count()).isEqualTo(1);
        assertError(() -> fetch.complete(picker, request.id()), ErrorCode.STOCK_FETCH_INVALID_STATE);
        var member = "$.members[?(@.userId == " + picker + ")]";
        call(get(OPERATIONS + "/board"), requester).andExpect(status().isOk())
                .andExpect(jsonPath(member + ".state").value(org.hamcrest.Matchers.contains("FETCH_RELEASED_AWAY")));
        call(post(BASE + "/" + request.id() + "/return"), picker).andExpect(status().isOk());
        call(get(OPERATIONS + "/board"), requester).andExpect(status().isOk())
                .andExpect(jsonPath(member + ".state").value(org.hamcrest.Matchers.contains("ONSITE")));
    }

    private String toJson(Object body) {
        return tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(body);
    }

    private ResultActions move(long activity, String action, long actor) throws Exception {
        return call(post(OPERATIONS + "/activities/" + activity + "/transition").contentType("application/json")
                .content(toJson(Map.of("action", action))), actor);
    }

    @Test void realBearerFlowStoresRequestedAndActualSeparatelyAndAssigneeCompletes() throws Exception {
        var result=call(post(BASE).contentType("application/json").content(createBody(shared,5)),requester)
                .andExpect(status().isCreated()).andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.requestedBy").value(requester)).andExpect(jsonPath("$.destinationStoreId").value(store))
                .andExpect(jsonPath("$.status").value("REQUESTED")).andExpect(jsonPath("$.actualQuantity").isEmpty());
        long id=jdbc.queryForObject("SELECT id FROM stock_fetch_requests",Long.class);
        call(post(BASE+"/"+id+"/accept"),picker).andExpect(status().isOk()).andExpect(jsonPath("$.assignedTo").value(picker));
        call(post(BASE+"/"+id+"/pickup").contentType("application/json").content("{\"actualQuantity\":3,\"remainingQuantity\":7,\"note\":\"남은 수량 확인\"}"),picker)
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("IN_TRANSIT"))
                .andExpect(jsonPath("$.requestedQuantity").value(5)).andExpect(jsonPath("$.actualQuantity").value(3));
        call(post(BASE+"/"+id+"/complete"),requester).andExpect(status().isForbidden());
        call(post(BASE+"/"+id+"/complete"),colleague).andExpect(status().isForbidden());
        call(post(BASE+"/"+id+"/complete"),manager).andExpect(status().isForbidden());
        call(post(BASE+"/"+id+"/complete"),picker).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"));
        call(get("/api/v1/product-variants/"+variant+"/stock-records"),requester)
                .andExpect(jsonPath("$.locations[0].lastVerifiedQuantity").value(7))
                .andExpect(jsonPath("$.locations[0].lastVerifiedBy").value(picker))
                .andExpect(jsonPath("$.locations[0].lastVerifiedAt").value(NOW.toString()));
        assertThat(verifications.count()).isEqualTo(1);
        // 전달 완료는 내부 창고 수량을 자동 가산하거나 공용 창고 수량을 다시 차감하지 않는다.
        assertThat(records.count()).isEqualTo(1);
        attendance.checkOut(picker,attendanceIds.get(picker),"after-complete");
        assertThat(fetch.complete(picker,id).completedAt()).isEqualTo(NOW);
    }

    @Test void unfinishedAssignmentBlocksEmployeeAndOperationalClosureUntilCompletion() {
        var request=create(5); fetch.accept(picker,request.id());
        assertError(() -> attendance.checkOut(picker,attendanceIds.get(picker),"blocked"),ErrorCode.STOCK_FETCH_UNFINISHED);
        assertError(() -> management.approve(assistant,attendanceIds.get(picker),approval()),ErrorCode.STOCK_FETCH_UNFINISHED);
        fetch.pickup(picker,request.id(),new PickupStockFetchRequest(2,0,null));
        assertError(() -> attendance.checkOut(picker,attendanceIds.get(picker),"blocked"),ErrorCode.STOCK_FETCH_UNFINISHED);
        assertError(() -> management.approve(assistant,attendanceIds.get(picker),approval()),ErrorCode.STOCK_FETCH_UNFINISHED);
        fetch.complete(picker,request.id());
        management.approve(assistant,attendanceIds.get(picker),approval());
        assertThat(attendances.findById(attendanceIds.get(picker)).orElseThrow().getCheckOutAt()).isNull();
        assertThat(attendances.findById(attendanceIds.get(picker)).orElseThrow().isClosed()).isTrue();
    }

    @Test void zeroActualEndsAsUnavailableAndReleasesWorkClosure() {
        var request=create(3); fetch.accept(picker,request.id());
        var result=fetch.pickup(picker,request.id(),new PickupStockFetchRequest(0,0,"없음"));
        assertThat(result.status()).isEqualTo(StockFetchStatus.UNAVAILABLE);
        assertThat(result.departedAt()).isNull(); assertThat(result.completedAt()).isEqualTo(NOW);
        assertThat(jdbc.queryForObject("SELECT last_verified_quantity FROM stock_records",Integer.class)).isZero();
        attendance.checkOut(picker,attendanceIds.get(picker),"unavailable");
        assertThat(fetch.pickup(picker,request.id(),new PickupStockFetchRequest(0,0,"없음")).status()).isEqualTo(StockFetchStatus.UNAVAILABLE);
        assertThat(verifications.count()).isEqualTo(1);
    }

    @Test void onlyCurrentDestinationStoreEmployeesCanCreateAcceptAndReadStoreWork() throws Exception {
        var request=create(3);
        assertError(() -> fetch.accept(outsider,request.id()),ErrorCode.STORE_ACCESS_DENIED);
        assertError(() -> fetch.get(outsider,request.id()),ErrorCode.STORE_ACCESS_DENIED);
        assertError(() -> fetch.list(outsider,store,0,20),ErrorCode.STORE_ACCESS_DENIED);
        attendance.checkOut(requester,attendanceIds.get(requester),"off-duty");
        assertError(() -> create(1),ErrorCode.WORKING_REQUIRED);
        assertThat(fetch.get(requester,request.id()).requestedBy()).isEqualTo(requester);
        assertThat(fetch.mine(requester,0,20).totalElements()).isEqualTo(1);
        assertThat(fetch.list(manager,store,0,20).totalElements()).isEqualTo(1);
        assertThat(fetch.list(assistant,store,0,20).totalElements()).isEqualTo(1);
        assertError(() -> fetch.list(manager,store,-1,20),ErrorCode.VALIDATION_FAILED);
        mvc.perform(get(BASE).param("storeId",store.toString())).andExpect(status().isUnauthorized());
    }

    @Test void rejectsInternalLocationAndUnavailableMastersForNewRequests() {
        assertError(() -> fetch.create(requester,new CreateStockFetchRequest(variant,internal,1)),ErrorCode.STOCK_FETCH_SHARED_ONLY);
        jdbc.update("UPDATE storage_locations SET active=false WHERE id=?",shared);
        assertError(() -> create(1),ErrorCode.STORAGE_LOCATION_NOT_FOUND);
        jdbc.update("UPDATE storage_locations SET active=true WHERE id=?",shared);
        jdbc.update("UPDATE products SET active=false WHERE id=?",product);
        assertError(() -> create(1),ErrorCode.PRODUCT_VARIANT_NOT_FOUND);
        assertThat(requests.count()).isZero();
    }

    @ParameterizedTest @ValueSource(strings={"{}","{\"actualQuantity\":-1,\"remainingQuantity\":0}","{\"actualQuantity\":1,\"remainingQuantity\":-1}","{\"actualQuantity\":1}","{\"actualQuantity\":1,\"remainingQuantity\":0,\"assignedTo\":1}"})
    void validatesPickupBodyWithoutChangingState(String body) throws Exception {
        var request=create(3); fetch.accept(picker,request.id());
        call(post(BASE+"/"+request.id()+"/pickup").contentType("application/json").content(body),picker).andExpect(status().isBadRequest());
        assertThat(requests.findById(request.id()).orElseThrow().getStatus()).isEqualTo(StockFetchStatus.ACCEPTED);
        assertThat(verifications.count()).isZero();
    }

    @Test void validatesQuantitiesStateAndAssigneeAndDoesNotTrustServerFields() throws Exception {
        var request=create(3);
        assertError(() -> fetch.pickup(picker,request.id(),new PickupStockFetchRequest(1,1,null)),ErrorCode.STOCK_FETCH_NOT_ASSIGNED);
        fetch.accept(picker,request.id());
        assertError(() -> fetch.complete(picker,request.id()),ErrorCode.STOCK_FETCH_INVALID_STATE);
        assertError(() -> fetch.pickup(requester,request.id(),new PickupStockFetchRequest(1,1,null)),ErrorCode.STOCK_FETCH_NOT_ASSIGNED);
        assertError(() -> fetch.pickup(picker,request.id(),new PickupStockFetchRequest(4,0,null)),ErrorCode.VALIDATION_FAILED);
        call(post(BASE).contentType("application/json").content(createBody(shared,1).replace("}",",\"requestedBy\":1}")),requester)
                .andExpect(status().isBadRequest());
        call(post(BASE).contentType("application/json").content(createBody(shared,0)),requester).andExpect(status().isBadRequest());
        assertError(() -> fetch.get(requester,Long.MAX_VALUE),ErrorCode.STOCK_FETCH_NOT_FOUND);
    }

    @Test void manualVerificationPreservesHistoryAndUpdatesQuantityTimeAndAuthenticatedVerifier() throws Exception {
        String body="{\"productVariantId\":"+variant+",\"storageLocationId\":"+shared+",\"verifiedQuantity\":12}";
        call(post("/api/v1/stock-verifications").contentType("application/json").content(body),picker)
                .andExpect(status().isCreated()).andExpect(jsonPath("$.verifiedBy").value(picker))
                .andExpect(jsonPath("$.verifiedAt").value(NOW.toString()));
        verification.verify(colleague,new CreateStockVerificationRequest(variant,shared,0,"직접 확인"));
        verification.verify(picker,new CreateStockVerificationRequest(variant,internal,5,null));
        assertThat(verifications.count()).isEqualTo(3); assertThat(records.count()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT last_verified_quantity FROM stock_records WHERE storage_location_id=?",Integer.class,shared)).isZero();
        assertThat(jdbc.queryForObject("SELECT last_verified_by FROM stock_records WHERE storage_location_id=?",Long.class,shared)).isEqualTo(colleague);
        assertThat(jdbc.queryForObject("SELECT last_verified_at FROM stock_records WHERE storage_location_id=?",LocalDateTime.class,shared))
                .isEqualTo(LocalDateTime.ofInstant(NOW,ZoneOffset.UTC));
        assertError(() -> verification.verify(outsider,new CreateStockVerificationRequest(variant,internal,1,null)),ErrorCode.STORE_ACCESS_DENIED);
        call(post("/api/v1/stock-verifications").contentType("application/json").content(body.replace("}",",\"verifiedBy\":1}")),picker)
                .andExpect(status().isBadRequest());
    }

    @ParameterizedTest @ValueSource(strings={"PENDING","REJECTED","INACTIVE"})
    void rejectsChangedAccountStatusWithValidAccessToken(String state) throws Exception {
        String token=sessions.open(picker).response().accessToken();
        jdbc.update("UPDATE users SET status=? WHERE id=?",state,picker);
        mvc.perform(post(BASE).header("Authorization","Bearer "+token).contentType("application/json").content(createBody(shared,1)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCOUNT_"+state));
        mvc.perform(post("/api/v1/stock-verifications").header("Authorization","Bearer "+token).contentType("application/json")
                .content("{\"productVariantId\":"+variant+",\"storageLocationId\":"+shared+",\"verifiedQuantity\":1}"))
                .andExpect(status().isForbidden());
    }

    @Test void failedDirectVerificationPreservesPreviousLatestAndHistory() {
        verification.verify(picker,new CreateStockVerificationRequest(variant,shared,7,null));
        doThrow(new DataIntegrityViolationException("test failure")).when(records).saveAndFlush(any(StockRecord.class));
        assertThatThrownBy(() -> verification.verify(colleague,new CreateStockVerificationRequest(variant,shared,3,null)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(verifications.count()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT last_verified_quantity FROM stock_records",Integer.class)).isEqualTo(7);
        assertThat(jdbc.queryForObject("SELECT last_verified_by FROM stock_records",Long.class)).isEqualTo(picker);
    }

    @Test void simultaneousCompleteRetriesPreserveOneCompletion() throws Exception {
        var request=create(3);fetch.accept(picker,request.id());
        fetch.pickup(picker,request.id(),new PickupStockFetchRequest(2,5,null));
        var gate=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            Callable<StockFetchResponse> action=() -> {gate.await();return fetch.complete(picker,request.id());};
            var a=pool.submit(action);var b=pool.submit(action);gate.countDown();
            assertThat(a.get(15,TimeUnit.SECONDS).completedAt()).isEqualTo(b.get(15,TimeUnit.SECONDS).completedAt());
        }
        assertThat(verifications.count()).isEqualTo(1);
    }

    @Test void concurrentAcceptHasExactlyOneAssignee() throws Exception {
        var request=create(3); var gate=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var first=pool.submit(() -> { gate.await();return attempt(() -> fetch.accept(picker,request.id())); });
            var second=pool.submit(() -> { gate.await();return attempt(() -> fetch.accept(colleague,request.id())); });
            gate.countDown();
            assertThat(List.of(first.get(15,TimeUnit.SECONDS),second.get(15,TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("OK","STOCK_FETCH_INVALID_STATE");
        }
    }

    @Test void concurrentPickupAndCompletionRetriesCreateOneHistoryAndDoNotOverwriteNewerManualCount() throws Exception {
        var request=create(3);fetch.accept(picker,request.id());var gate=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            Callable<StockFetchResponse> task=() -> {gate.await();return fetch.pickup(picker,request.id(),new PickupStockFetchRequest(2,7,null));};
            var a=pool.submit(task);var b=pool.submit(task);gate.countDown();
            a.get(15,TimeUnit.SECONDS);b.get(15,TimeUnit.SECONDS);
        }
        verification.verify(colleague,new CreateStockVerificationRequest(variant,shared,4,null));
        fetch.pickup(picker,request.id(),new PickupStockFetchRequest(2,7,null));
        fetch.complete(picker,request.id());fetch.complete(picker,request.id());
        assertThat(verifications.count()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT last_verified_quantity FROM stock_records",Integer.class)).isEqualTo(4);
        assertError(() -> fetch.pickup(picker,request.id(),new PickupStockFetchRequest(1,7,null)),ErrorCode.STOCK_FETCH_INVALID_STATE);
    }

    @Test void concurrentFirstVerificationsCreateOneLatestRecordAndTwoImmutableHistories() throws Exception {
        var gate=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var a=pool.submit(() -> {gate.await();return verification.verify(picker,new CreateStockVerificationRequest(variant,shared,7,null));});
            var b=pool.submit(() -> {gate.await();return verification.verify(outsider,new CreateStockVerificationRequest(variant,shared,4,null));});
            gate.countDown();a.get(15,TimeUnit.SECONDS);b.get(15,TimeUnit.SECONDS);
        }
        assertThat(records.count()).isEqualTo(1);assertThat(verifications.count()).isEqualTo(2);
        var latest=verifications.findAll().stream().max(Comparator.comparing(StockVerification::getId)).orElseThrow();
        assertThat(jdbc.queryForObject("SELECT last_verified_quantity FROM stock_records",Integer.class)).isEqualTo(latest.getVerifiedQuantity());
        assertThat(jdbc.queryForObject("SELECT last_verified_by FROM stock_records",Long.class)).isEqualTo(latest.getVerifiedBy());
    }

    @Test void failureUpdatingLatestStockRollsBackRequestAndVerification() {
        var request=create(3);fetch.accept(picker,request.id());
        doThrow(new DataIntegrityViolationException("test stock failure")).when(records).saveAndFlush(any(StockRecord.class));
        assertThatThrownBy(() -> fetch.pickup(picker,request.id(),new PickupStockFetchRequest(2,7,null))).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(verifications.count()).isZero(); assertThat(records.count()).isZero();
        assertThat(requests.findById(request.id()).orElseThrow().getStatus()).isEqualTo(StockFetchStatus.ACCEPTED);
    }

    @Test void checkoutCommittedDuringUserLockWaitPreventsAcceptance() throws Exception {
        var request=create(2); var locked=new CountDownLatch(1);var release=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var holder=pool.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                users.findByIdForUpdate(picker).orElseThrow();locked.countDown();await(release);
                attendance.checkOut(picker,attendanceIds.get(picker),"race-checkout");
            }));
            assertThat(locked.await(5,TimeUnit.SECONDS)).isTrue();
            var waiter=pool.submit(() -> attempt(() -> fetch.accept(picker,request.id())));
            try {assertThatThrownBy(() -> waiter.get(200,TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);}
            finally {release.countDown();}
            holder.get(15,TimeUnit.SECONDS);assertThat(waiter.get(15,TimeUnit.SECONDS)).isEqualTo("WORKING_REQUIRED");
        } finally {release.countDown();}
        assertThat(requests.findById(request.id()).orElseThrow().getStatus()).isEqualTo(StockFetchStatus.REQUESTED);
    }

    @Test void acceptanceCommittedDuringUserLockWaitBlocksCheckout() throws Exception {
        var request=create(2);var locked=new CountDownLatch(1);var release=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var holder=pool.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                fetch.accept(picker,request.id());locked.countDown();await(release);
            }));
            assertThat(locked.await(5,TimeUnit.SECONDS)).isTrue();
            var waiter=pool.submit(() -> attempt(() -> attendance.checkOut(picker,attendanceIds.get(picker),"race-accept")));
            try {assertThatThrownBy(() -> waiter.get(200,TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);}
            finally {release.countDown();}
            holder.get(15,TimeUnit.SECONDS);assertThat(waiter.get(15,TimeUnit.SECONDS)).isEqualTo("STOCK_FETCH_UNFINISHED");
        } finally {release.countDown();}
        assertThat(attendances.findById(attendanceIds.get(picker)).orElseThrow().isClosed()).isFalse();
    }

    @Test void existingAcceptedWorkCanFinishAfterMasterDeactivationAndHistoryIsRetained() {
        var request=create(2);fetch.accept(picker,request.id());
        jdbc.update("UPDATE products SET active=false WHERE id=?",product);
        jdbc.update("UPDATE storage_locations SET active=false WHERE id=?",shared);
        fetch.pickup(picker,request.id(),new PickupStockFetchRequest(1,0,null));fetch.complete(picker,request.id());
        assertThat(fetch.list(colleague,store,0,20).content().getFirst().status()).isEqualTo(StockFetchStatus.COMPLETED);
        assertThat(verifications.count()).isEqualTo(1);
    }

    @Test void databaseRejectsInvalidQuantityAndStateAndDuplicateFetchVerification() {
        var request=create(2);
        assertThatThrownBy(() -> jdbc.update("UPDATE stock_fetch_requests SET requested_quantity=0 WHERE id=?",request.id())).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE stock_fetch_requests SET status='COMPLETED' WHERE id=?",request.id())).isInstanceOf(DataAccessException.class);
        fetch.accept(picker,request.id());fetch.pickup(picker,request.id(),new PickupStockFetchRequest(1,0,null));
        assertThatThrownBy(() -> jdbc.update("INSERT INTO stock_verifications(stock_fetch_request_id,product_variant_id,storage_location_id,verified_quantity,verified_by,verified_at) SELECT stock_fetch_request_id,product_variant_id,storage_location_id,verified_quantity,verified_by,verified_at FROM stock_verifications"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE stock_verifications SET verified_quantity=-1")).isInstanceOf(DataAccessException.class);
    }

    @Test void v12UpgradeAndReexecutionPreserveExistingStockAndMasters() throws Exception {
        String schema="fetch_upgrade_"+UUID.randomUUID().toString().replace("-","");
        try(var c=DriverManager.getConnection(mysql.getJdbcUrl(),"root",mysql.getPassword());var sql=c.createStatement()) {
            sql.execute("CREATE DATABASE "+schema+" CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        }
        String url=mysql.getJdbcUrl().replace("/"+mysql.getDatabaseName(),"/"+schema);
        Flyway.configure().dataSource(url,"root",mysql.getPassword()).locations("classpath:db/migration").target("12").load().migrate();
        try(var c=DriverManager.getConnection(url,"root",mysql.getPassword());var sql=c.createStatement()) {
            sql.executeUpdate("INSERT INTO products(id,name,created_at,updated_at) VALUES (1,'유지',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))");
            sql.executeUpdate("INSERT INTO product_variants(id,product_id,sku,created_at,updated_at) VALUES (1,1,'KEEP',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))");
            sql.executeUpdate("INSERT INTO stock_records(product_variant_id,storage_location_id,updated_at) VALUES (1,1,UTC_TIMESTAMP(6))");
        }
        var flyway=Flyway.configure().dataSource(url,"root",mysql.getPassword()).locations("classpath:db/migration").load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(2);
        assertThat(flyway.migrate().migrationsExecuted).isZero();flyway.validate();
        try(var c=DriverManager.getConnection(url,"root",mysql.getPassword());var sql=c.createStatement();var rows=sql.executeQuery("SELECT (SELECT COUNT(*) FROM stock_records),(SELECT COUNT(*) FROM product_variants WHERE sku='KEEP')")) {
            assertThat(rows.next()).isTrue();assertThat(rows.getInt(1)).isEqualTo(1);assertThat(rows.getInt(2)).isEqualTo(1);
        }
    }

    private Long employee(String name,Long home,UserRole role) {
        var user=User.createPending(name+"@example.com","hash",name,NOW);user.approve(role,home,manager,NOW);
        Long id=users.saveAndFlush(user).getId();
        var schedule=schedules.saveAndFlush(WorkSchedule.create(id,home,NOW.minusSeconds(7200),null,manager,NOW));
        attendanceIds.put(id,attendances.saveAndFlush(Attendance.checkIn(schedule,NOW.minusSeconds(7200))).getId());
        return id;
    }
    private StockFetchResponse create(int quantity) { return fetch.create(requester,new CreateStockFetchRequest(variant,shared,quantity)); }
    private String createBody(Long location,int quantity) { return "{\"productVariantId\":"+variant+",\"storageLocationId\":"+location+",\"requestedQuantity\":"+quantity+"}"; }
    private ResultActions call(MockHttpServletRequestBuilder request,Long actor) throws Exception {
        return mvc.perform(request.header("Authorization","Bearer "+sessions.open(actor).response().accessToken()));
    }
    private ApproveAttendanceRequest approval() { return new ApproveAttendanceRequest(OffsetDateTime.parse("2026-12-10T18:00:00+09:00")); }
    private String attempt(Runnable action) { try { action.run();return "OK";}catch(BusinessException e){return e.getErrorCode().name();} }
    private void assertError(Runnable action,ErrorCode code) { assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class,e -> assertThat(e.getErrorCode()).isEqualTo(code)); }
    private static void await(CountDownLatch latch) {
        try {if(!latch.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("잠금 대기 초과");}
        catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}
    }
    @TestConfiguration(proxyBeanMethods=false) static class TimeConfig {
        @Bean @Primary Clock fetchClock(){return Clock.fixed(NOW,ZoneOffset.UTC);}
    }
}
