package com.jashop.backend.inventory;

import java.sql.DriverManager;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import com.jashop.backend.auth.session.application.AuthSessionService;
import com.jashop.backend.global.error.BusinessException;
import com.jashop.backend.inventory.api.dto.*;
import com.jashop.backend.inventory.application.StorageLocationService;
import com.jashop.backend.inventory.domain.*;
import com.jashop.backend.inventory.infrastructure.StorageLocationRepository;
import com.jashop.backend.store.domain.Store;
import com.jashop.backend.store.infrastructure.StoreRepository;
import com.jashop.backend.support.JwtTestSupport;
import com.jashop.backend.user.domain.*;
import com.jashop.backend.user.infrastructure.UserRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.mysql.MySQLContainer;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Import(StorageLocationApiTests.TimeConfig.class)
@Testcontainers
class StorageLocationApiTests extends JwtTestSupport {
    @Container @ServiceConnection
    static final MySQLContainer mysql = new MySQLContainer("mysql:8.4");
    static final Instant NOW = Instant.parse("2026-11-20T02:00:00.123456Z");
    static final String BASE = "/api/v1/storage-locations";
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired StorageLocationRepository locations;
    @Autowired StoreRepository stores;
    @Autowired UserRepository users;
    @Autowired StorageLocationService service;
    @Autowired AuthSessionService sessions;
    @Autowired PlatformTransactionManager transactions;
    Long manager, staff, assistant, otherStaff, pending, rejected, inactive, store, otherStore;

    @BeforeEach
    void prepare() {
        locations.deleteAll();
        jdbc.update("UPDATE auth_sessions SET replaced_by_id=NULL");
        jdbc.update("DELETE FROM auth_sessions");
        jdbc.update("UPDATE users SET approved_by=NULL");
        users.deleteAll(); stores.deleteAll();
        store = stores.saveAndFlush(Store.create("STORAGE", "매장", NOW)).getId();
        otherStore = stores.saveAndFlush(Store.create("OTHER", "타 매장", NOW)).getId();
        manager = users.saveAndFlush(User.createInitialManager("manager@example.com", "hash", "총괄", NOW)).getId();
        staff = employee("staff", UserRole.STAFF, store);
        assistant = employee("assistant", UserRole.ASSISTANT_MANAGER, store);
        otherStaff = employee("other", UserRole.STAFF, otherStore);
        pending = users.saveAndFlush(User.createPending("pending@example.com", "hash", "대기", NOW)).getId();
        rejected = users.saveAndFlush(User.createPending("rejected@example.com", "hash", "거절", NOW)).getId();
        inactive = employee("inactive", UserRole.STAFF, store);
        jdbc.update("UPDATE users SET status='REJECTED' WHERE id=?", rejected);
        jdbc.update("UPDATE users SET status='INACTIVE' WHERE id=?", inactive);
    }

    @Test
    void createsInternalLocationWithNormalizedNameImmutableScopeAndUtc() throws Exception {
        call(post(BASE).contentType(APPLICATION_JSON).content("{\"name\":\" 내부창고 \",\"type\":\"INTERNAL\",\"storeId\":" + store + "}"), manager)
                .andExpect(status().isCreated()).andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.name").value("내부창고")).andExpect(jsonPath("$.type").value("INTERNAL"))
                .andExpect(jsonPath("$.storeId").value(store)).andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.createdAt").value(NOW.toString())).andExpect(jsonPath("$.updatedAt").value(NOW.toString()));
        assertThat(jdbc.queryForObject("SELECT created_at FROM storage_locations", LocalDateTime.class)).isEqualTo(LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
    }

    @Test
    void sharedLocationHasNoOwnerAndIsOneRecordVisibleAcrossStores() throws Exception {
        call(post(BASE).contentType(APPLICATION_JSON).content(sharedBody("외부창고")), manager)
                .andExpect(status().isCreated()).andExpect(jsonPath("$.storeId").isEmpty());
        Long id = locations.findAll().getFirst().getId();
        for (Long actor : List.of(staff, otherStaff, assistant)) {
            call(get(BASE + "/" + id), actor).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));
        }
        assertThat(locations.count()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"name\":\"창고\"}", "{\"name\":\" \",\"type\":\"SHARED_EXTERNAL\"}",
            "{\"name\":\"창고\",\"type\":null}", "{\"name\":\"창고\",\"type\":\"UNKNOWN\"}",
            "{\"name\":\"창고\",\"type\":\"INTERNAL\"}", "{\"name\":\"창고\",\"type\":\"INTERNAL\",\"storeId\":0}",
            "{\"name\":\"창고\",\"type\":\"SHARED_EXTERNAL\",\"storeId\":1}",
            "{\"name\":\"창고\",\"type\":\"SHARED_EXTERNAL\",\"parentId\":1}",
            "{\"name\":\"창고\",\"type\":\"SHARED_EXTERNAL\",\"active\":false}"})
    void invalidCreationIsRejectedWithoutData(String body) throws Exception {
        call(post(BASE).contentType(APPLICATION_JSON).content(body), manager).andExpect(status().isBadRequest());
        assertThat(locations.count()).isZero();
    }

    @Test
    void longNameAndDirectServiceInvalidScopeAreRejected() throws Exception {
        call(post(BASE).contentType(APPLICATION_JSON).content(sharedBody("가".repeat(121))), manager).andExpect(status().isBadRequest());
        assertThatThrownBy(() -> service.create(manager, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.create(manager, new CreateStorageLocationRequest("창고", StorageLocationType.INTERNAL, null)))
                .isInstanceOf(BusinessException.class);
        assertThat(locations.count()).isZero();
    }

    @Test
    void requiresExistingActiveStoreForInternalCreation() throws Exception {
        call(post(BASE).contentType(APPLICATION_JSON).content(internalBody("창고", 999999L)), manager)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("STORE_NOT_FOUND"));
        deactivateStore(store);
        call(post(BASE).contentType(APPLICATION_JSON).content(internalBody("창고", store)), manager)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STORAGE_LOCATION_STORE_INACTIVE"));
        assertThat(service.create(manager, new CreateStorageLocationRequest("외부창고", StorageLocationType.SHARED_EXTERNAL, null)).active()).isTrue();
    }

    @Test
    void onlyManagerCanWriteAndAllActiveEmployeesCanReadOtherStoreLocations() throws Exception {
        var first = internal("창고", store);
        for (Long actor : List.of(staff, assistant, otherStaff)) {
            call(get(BASE), actor).andExpect(status().isOk());
            call(get(BASE + "/" + first.id()), actor).andExpect(status().isOk());
            call(post(BASE).contentType(APPLICATION_JSON).content(sharedBody("143")), actor).andExpect(status().isForbidden());
            call(update(first.id(), "변경", false), actor).andExpect(status().isForbidden());
            call(get(BASE).param("includeInactive", "true"), actor).andExpect(status().isForbidden());
            call(get(BASE + "/" + first.id()).param("includeInactive", "true"), actor).andExpect(status().isForbidden());
        }
        mvc.perform(get(BASE)).andExpect(status().isUnauthorized());
        mvc.perform(post(BASE).contentType(APPLICATION_JSON).content(sharedBody("143"))).andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsNonActiveAccountsEvenWithValidJwt() throws Exception {
        for (Long actor : List.of(pending, rejected, inactive)) {
            // 세션 발급 서비스도 비활성 계정을 거부하므로 테스트에서만 유효 계열을 먼저 만든다.
            String original = jdbc.queryForObject("SELECT status FROM users WHERE id=?", String.class, actor);
            Long originalHome = jdbc.queryForObject("SELECT home_store_id FROM users WHERE id=?", Long.class, actor);
            jdbc.update("UPDATE users SET status='ACTIVE',home_store_id=? WHERE id=?", store, actor);
            String token = sessions.open(actor).response().accessToken();
            jdbc.update("UPDATE users SET status=?,home_store_id=? WHERE id=?", original, originalHome, actor);
            mvc.perform(get(BASE).header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
        }
    }

    @Test
    void filtersTypeStoreAndActiveWithStableIdPagesAndNoAutomaticSharedExpansion() throws Exception {
        var first = internal("매장창고", store);
        internal("타매장창고", otherStore);
        var shared = shared("외부창고");
        service.update(manager, shared.id(), new UpdateStorageLocationRequest("외부창고", false));
        call(get(BASE), staff).andExpect(jsonPath("$.totalElements").value(2));
        call(get(BASE).param("storeId", store.toString()), otherStaff)
                .andExpect(jsonPath("$.totalElements").value(1)).andExpect(jsonPath("$.content[0].id").value(first.id()));
        call(get(BASE).param("type", "SHARED_EXTERNAL"), staff).andExpect(jsonPath("$.totalElements").value(0));
        call(get(BASE).param("type", "SHARED_EXTERNAL").param("includeInactive", "true"), manager)
                .andExpect(jsonPath("$.totalElements").value(1));
        call(get(BASE).param("includeInactive", "true").param("page", "1").param("size", "1"), manager)
                .andExpect(jsonPath("$.content.length()").value(1)).andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(3));
        assertThat(service.list(manager, null, null, true, 0, 100).content().stream().map(StorageLocationResponse::id).toList()).isSorted();
        call(get(BASE).param("type", "SHARED_EXTERNAL").param("storeId", store.toString()), staff)
                .andExpect(jsonPath("$.totalElements").value(0));
        call(get(BASE).param("storeId", "999999"), staff).andExpect(jsonPath("$.totalElements").value(0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"page=-1", "size=0", "size=101", "page=2147483647&size=100", "storeId=0", "type=UNKNOWN", "includeInactive=invalid"})
    void invalidFiltersAndPagesAreRejected(String query) throws Exception {
        call(get(BASE + "?" + query), staff).andExpect(status().isBadRequest());
    }

    @Test
    void updateDeactivatesHidesAndReactivatesWithoutChangingIdentityOrScope() throws Exception {
        var first = internal("창고", store);
        call(update(first.id(), " 새 창고 ", false), manager)
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("새 창고"))
                .andExpect(jsonPath("$.active").value(false)).andExpect(jsonPath("$.storeId").value(store))
                .andExpect(jsonPath("$.createdAt").value(NOW.toString()));
        call(get(BASE + "/" + first.id()), staff).andExpect(status().isNotFound());
        call(get(BASE + "/" + first.id()), manager).andExpect(status().isNotFound());
        call(get(BASE + "/" + first.id()).param("includeInactive", "true"), manager).andExpect(status().isOk());
        call(update(first.id(), "복구", true), manager).andExpect(status().isOk()).andExpect(jsonPath("$.active").value(true));
        call(get(BASE + "/" + first.id()), staff).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"name\":\"변경\"}", "{\"name\":\"변경\",\"active\":null}",
            "{\"name\":\" \",\"active\":true}", "{\"name\":\"변경\",\"active\":true,\"storeId\":2}",
            "{\"name\":\"변경\",\"active\":true,\"type\":\"SHARED_EXTERNAL\"}",
            "{\"name\":\"변경\",\"active\":true,\"parentId\":1}"})
    void updateRejectsImmutableFieldsUnknownFieldsAndMissingValues(String body) throws Exception {
        var first = internal("원본", store);
        call(patch(BASE + "/" + first.id()).contentType(APPLICATION_JSON).content(body), manager).andExpect(status().isBadRequest());
        assertThat(locations.findById(first.id()).orElseThrow().getName()).isEqualTo("원본");
    }

    @Test
    void scopedDuplicateNamesIncludingInactiveOnesConflictButOtherStoreCanReuseName() throws Exception {
        var first = internal("창고", store);
        service.update(manager, first.id(), new UpdateStorageLocationRequest("창고", false));
        call(post(BASE).contentType(APPLICATION_JSON).content(internalBody(" 창고 ", store)), manager)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DUPLICATE_STORAGE_LOCATION"));
        internal("창고", otherStore); shared("창고");
        call(post(BASE).contentType(APPLICATION_JSON).content(sharedBody("창고")), manager).andExpect(status().isConflict());
        assertThat(locations.count()).isEqualTo(3);
    }

    @Test
    void duplicateRenameRollsBackAllRequestedChanges() throws Exception {
        var first = shared("외부창고"); shared("143");
        call(update(first.id(), "143", false), manager).andExpect(status().isConflict());
        var reloaded = locations.findById(first.id()).orElseThrow();
        assertThat(reloaded.getName()).isEqualTo("외부창고"); assertThat(reloaded.isActive()).isTrue();
        call(update(first.id(), "외부창고", true), manager).andExpect(status().isOk());
    }

    @Test
    void inactiveStoreAllowsDeactivationButRejectsKeepingOrMakingLocationActive() throws Exception {
        var first = internal("창고", store); deactivateStore(store);
        call(update(first.id(), "정리", false), manager).andExpect(status().isOk());
        call(update(first.id(), "복구", true), manager).andExpect(status().isConflict());
        assertThat(locations.findById(first.id()).orElseThrow().isActive()).isFalse();
    }

    @Test
    void missingAndNonpositiveIdsHaveConsistentErrorsAndNoDeleteApi() throws Exception {
        call(get(BASE + "/999999"), staff).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("STORAGE_LOCATION_NOT_FOUND"));
        call(update(999999L, "변경", false), manager).andExpect(status().isNotFound());
        call(get(BASE + "/0"), staff).andExpect(status().isBadRequest());
        call(delete(BASE + "/1"), manager).andExpect(status().isMethodNotAllowed());
    }

    @Test
    void concurrentSharedCreationHasOneWinner() throws Exception {
        var gate = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<String> task = () -> { gate.await(); return attempt(() -> shared("143")); };
            var a = pool.submit(task); var b = pool.submit(task); gate.countDown();
            assertThat(List.of(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS))).containsExactlyInAnyOrder("OK", "DUPLICATE_STORAGE_LOCATION");
        }
        assertThat(locations.count()).isEqualTo(1);
    }

    @Test
    void internalCreationWaitsForStoreLockAndSeesDeactivation() throws Exception {
        verifyStoreLockThenConflict(() -> internal("대기", store));
        assertThat(locations.count()).isZero();
    }

    @Test
    void internalActivationWaitsForStoreLockAndSeesDeactivation() throws Exception {
        var first = internal("창고", store);
        service.update(manager, first.id(), new UpdateStorageLocationRequest("창고", false));
        verifyStoreLockThenConflict(() -> service.update(manager, first.id(), new UpdateStorageLocationRequest("창고", true)));
        assertThat(locations.findById(first.id()).orElseThrow().isActive()).isFalse();
    }

    @Test
    void sharedUpdateWaitsForLocationRowLock() throws Exception {
        var first = shared("143"); var locked = new CountDownLatch(1); var release = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var holder = pool.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                locations.findByIdForUpdate(first.id()).orElseThrow().change("먼저 수정", false, NOW);
                locked.countDown(); await(release);
            }));
            assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
            var waiter = pool.submit(() -> service.update(manager, first.id(), new UpdateStorageLocationRequest("나중 수정", true)));
            try { assertThatThrownBy(() -> waiter.get(200, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class); }
            finally { release.countDown(); }
            holder.get(10, TimeUnit.SECONDS); assertThat(waiter.get(10, TimeUnit.SECONDS).name()).isEqualTo("나중 수정");
        } finally { release.countDown(); }
        assertThat(locations.findById(first.id()).orElseThrow().getName()).isEqualTo("나중 수정");
    }

    @Test
    void databaseRejectsInvalidScopeForeignKeysAndDuplicateSharedNullScope() {
        for (String values : List.of("'INTERNAL',NULL", "'SHARED_EXTERNAL'," + store, "'UNKNOWN',NULL", "'INTERNAL',999999")) {
            assertThatThrownBy(() -> jdbc.update("INSERT INTO storage_locations(name,type,store_id,created_at,updated_at) VALUES ('잘못된 위치'," + values + ",UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))"))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
        }
        shared("143");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO storage_locations(name,type,created_at,updated_at) VALUES ('143','SHARED_EXTERNAL',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))"))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    void v10UpgradeSeedsExactlyTwoCommonLocationsAndReexecutionPreservesExistingDataAndEdits() throws Exception {
        String schema = "location_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        try (var c = DriverManager.getConnection(mysql.getJdbcUrl(), "root", mysql.getPassword()); var sql = c.createStatement()) {
            sql.execute("CREATE DATABASE " + schema + " CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        }
        String url = mysql.getJdbcUrl().replace("/" + mysql.getDatabaseName(), "/" + schema);
        Flyway.configure().dataSource(url, "root", mysql.getPassword()).locations("classpath:db/migration").target("10").load().migrate();
        try (var c = DriverManager.getConnection(url, "root", mysql.getPassword()); var sql = c.createStatement()) {
            sql.executeUpdate("INSERT INTO stores(id,code,name,created_at,updated_at) VALUES (1,'PRESERVE','기존매장',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))");
            sql.executeUpdate("INSERT INTO products(id,name,created_at,updated_at) VALUES (1,'부채',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))");
            sql.executeUpdate("INSERT INTO product_variants(product_id,sku,created_at,updated_at) VALUES (1,'FAN',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))");
        }
        var flyway = Flyway.configure().dataSource(url, "root", mysql.getPassword()).locations("classpath:db/migration").load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
        try (var c = DriverManager.getConnection(url, "root", mysql.getPassword()); var sql = c.createStatement()) {
            try (var rows = sql.executeQuery("SELECT name,type,store_id FROM storage_locations ORDER BY id")) {
                assertThat(rows.next()).isTrue(); assertThat(rows.getString(1)).isEqualTo("외부창고");
                assertThat(rows.getString(2)).isEqualTo("SHARED_EXTERNAL"); assertThat(rows.getObject(3)).isNull();
                assertThat(rows.next()).isTrue(); assertThat(rows.getString(1)).isEqualTo("143"); assertThat(rows.next()).isFalse();
            }
            sql.executeUpdate("UPDATE storage_locations SET name='외부창고 변경',active=false WHERE name='외부창고'");
            assertThat(flyway.migrate().migrationsExecuted).isZero(); flyway.validate();
            try (var rows = sql.executeQuery("SELECT (SELECT COUNT(*) FROM stores WHERE code='PRESERVE'),(SELECT COUNT(*) FROM product_variants WHERE sku='FAN'),(SELECT COUNT(*) FROM storage_locations WHERE name='외부창고 변경' AND active=false),(SELECT COUNT(*) FROM storage_locations)")) {
                assertThat(rows.next()).isTrue(); assertThat(rows.getInt(1)).isEqualTo(1); assertThat(rows.getInt(2)).isEqualTo(1);
                assertThat(rows.getInt(3)).isEqualTo(1); assertThat(rows.getInt(4)).isEqualTo(2);
            }
        }
    }

    private void verifyStoreLockThenConflict(Runnable command) throws Exception {
        var locked = new CountDownLatch(1); var release = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var holder = pool.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                stores.findByIdForUpdate(store).orElseThrow().deactivate(NOW); locked.countDown(); await(release);
            }));
            assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
            var waiter = pool.submit(() -> attempt(command));
            try { assertThatThrownBy(() -> waiter.get(200, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class); }
            finally { release.countDown(); }
            holder.get(10, TimeUnit.SECONDS); assertThat(waiter.get(10, TimeUnit.SECONDS)).isEqualTo("STORAGE_LOCATION_STORE_INACTIVE");
        } finally { release.countDown(); }
    }
    private void deactivateStore(Long id) { new TransactionTemplate(transactions).executeWithoutResult(tx -> stores.findByIdForUpdate(id).orElseThrow().deactivate(NOW)); }
    private Long employee(String name, UserRole role, Long home) {
        var user = User.createPending(name + "@example.com", "hash", name, NOW); user.approve(role, home, manager, NOW);
        return users.saveAndFlush(user).getId();
    }
    private StorageLocationResponse internal(String name, Long home) { return service.create(manager, new CreateStorageLocationRequest(name, StorageLocationType.INTERNAL, home)); }
    private StorageLocationResponse shared(String name) { return service.create(manager, new CreateStorageLocationRequest(name, StorageLocationType.SHARED_EXTERNAL, null)); }
    private String sharedBody(String name) { return "{\"name\":\"" + name + "\",\"type\":\"SHARED_EXTERNAL\"}"; }
    private String internalBody(String name, Long home) { return "{\"name\":\"" + name + "\",\"type\":\"INTERNAL\",\"storeId\":" + home + "}"; }
    private MockHttpServletRequestBuilder update(Long id, String name, boolean active) {
        return patch(BASE + "/" + id).contentType(APPLICATION_JSON).content("{\"name\":\"" + name + "\",\"active\":" + active + "}");
    }
    private ResultActions call(MockHttpServletRequestBuilder request, Long actor) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + sessions.open(actor).response().accessToken()));
    }
    private String attempt(Runnable task) { try { task.run(); return "OK"; } catch (BusinessException error) { return error.getErrorCode().name(); } }
    private static void await(CountDownLatch latch) {
        try { if (!latch.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("잠금 해제 대기 초과"); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
    }
    @TestConfiguration(proxyBeanMethods = false)
    static class TimeConfig { @Bean @Primary Clock locationClock() { return Clock.fixed(NOW, ZoneOffset.UTC); } }
}
