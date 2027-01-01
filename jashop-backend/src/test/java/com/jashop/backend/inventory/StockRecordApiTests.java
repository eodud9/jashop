package com.jashop.backend.inventory;

import java.sql.DriverManager;
import java.time.*;
import java.util.*;
import com.jashop.backend.auth.session.application.AuthSessionService;
import com.jashop.backend.catalog.domain.*;
import com.jashop.backend.catalog.infrastructure.*;
import com.jashop.backend.inventory.domain.*;
import com.jashop.backend.inventory.infrastructure.*;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.*;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.mysql.MySQLContainer;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Import(StockRecordApiTests.TimeConfig.class)
@Testcontainers
class StockRecordApiTests extends JwtTestSupport {
    @Container @ServiceConnection
    static final MySQLContainer mysql = new MySQLContainer("mysql:8.4");
    static final Instant NOW = Instant.parse("2026-12-10T02:00:00.123456Z");
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired StockRecordRepository records;
    @Autowired StorageLocationRepository locations;
    @Autowired ProductRepository products;
    @Autowired ProductVariantRepository variants;
    @Autowired StoreRepository stores;
    @Autowired UserRepository users;
    @Autowired AuthSessionService sessions;
    Long manager, staff, other, store, otherStore, product, variant;

    @BeforeEach
    void prepare() {
        records.deleteAll(); locations.deleteAll(); variants.deleteAll(); products.deleteAll();
        jdbc.update("UPDATE auth_sessions SET replaced_by_id=NULL");
        jdbc.update("DELETE FROM auth_sessions");
        jdbc.update("UPDATE users SET approved_by=NULL");
        users.deleteAll(); stores.deleteAll();
        store = stores.saveAndFlush(Store.create("STOCK", "매장", NOW)).getId();
        otherStore = stores.saveAndFlush(Store.create("OTHER", "다른 매장", NOW)).getId();
        manager = users.saveAndFlush(User.createInitialManager("manager@example.com", "hash", "총괄", NOW)).getId();
        staff = employee("staff", store);
        other = employee("other", otherStore);
        product = products.saveAndFlush(Product.create("유니폼", null, null, NOW)).getId();
        variant = variants.saveAndFlush(ProductVariant.create(product, "UNIFORM-L", "L", null, NOW)).getId();
    }

    @Test
    void missingRecordsReturnAllActiveLocationsAsUnknownWithoutInsertingRows() throws Exception {
        Long internal = location("매장창고", store, true);
        Long shared = location("143", null, true);
        call(staff, variant).andExpect(status().isOk())
                .andExpect(jsonPath("$.productVariantId").value(variant))
                .andExpect(jsonPath("$.locations.length()").value(2))
                .andExpect(jsonPath("$.locations[0].storageLocationId").value(internal))
                .andExpect(jsonPath("$.locations[0].storeId").value(store))
                .andExpect(jsonPath("$.locations[0].lastVerifiedQuantity").isEmpty())
                .andExpect(jsonPath("$.locations[0].lastVerifiedAt").isEmpty())
                .andExpect(jsonPath("$.locations[0].lastVerifiedBy").isEmpty())
                .andExpect(jsonPath("$.locations[1].storageLocationId").value(shared))
                .andExpect(jsonPath("$.locations[1].type").value("SHARED_EXTERNAL"))
                .andExpect(jsonPath("$.locations[1].storeId").isEmpty());
        assertThat(records.count()).isZero();
    }

    @Test
    void distinguishesUnknownZeroAndPositiveAndDoesNotMixOtherVariants() throws Exception {
        Long unknown = location("미확인", store, true);
        Long zero = location("빈창고", otherStore, true);
        Long positive = location("외부창고", null, true);
        insert(variant, unknown, null, null, null);
        insert(variant, zero, 0, NOW, staff);
        insert(variant, positive, 12, NOW, other);
        Long another = variants.saveAndFlush(ProductVariant.create(product, "UNIFORM-S", "S", null, NOW)).getId();
        insert(another, zero, 99, NOW, staff);
        call(staff, variant).andExpect(status().isOk())
                .andExpect(jsonPath("$.locations.length()").value(3))
                .andExpect(jsonPath("$.locations[0].lastVerifiedQuantity").isEmpty())
                .andExpect(jsonPath("$.locations[1].lastVerifiedQuantity").value(0))
                .andExpect(jsonPath("$.locations[2].lastVerifiedQuantity").value(12))
                .andExpect(jsonPath("$.locations[2].lastVerifiedAt").value(NOW.toString()))
                .andExpect(jsonPath("$.locations[2].lastVerifiedBy").value(other));
        assertThat(jdbc.queryForObject("SELECT last_verified_at FROM stock_records WHERE product_variant_id=? AND storage_location_id=?",
                LocalDateTime.class, variant, positive)).isEqualTo(LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
    }

    @Test
    void sharedStockIsOneRecordVisibleAcrossStoresWithoutRequiringCheckIn() throws Exception {
        Long shared = location("143", null, true);
        insert(variant, shared, 8, NOW, staff);
        for (Long actor : List.of(staff, other, manager)) {
            call(actor, variant).andExpect(status().isOk())
                    .andExpect(jsonPath("$.locations.length()").value(1))
                    .andExpect(jsonPath("$.locations[0].storageLocationId").value(shared))
                    .andExpect(jsonPath("$.locations[0].lastVerifiedQuantity").value(8));
        }
        assertThat(records.count()).isEqualTo(1);
    }

    @Test
    void hidesInactiveLocationsButUsesLocationActivityIndependentlyOfStoreActivity() throws Exception {
        Long active = location("활성위치", store, true);
        Long inactive = location("비활성위치", null, false);
        insert(variant, inactive, 50, NOW, staff);
        jdbc.update("UPDATE stores SET active=false WHERE id=?", store);
        call(staff, variant).andExpect(status().isOk())
                .andExpect(jsonPath("$.locations.length()").value(1))
                .andExpect(jsonPath("$.locations[0].storageLocationId").value(active));
        assertThat(records.count()).isEqualTo(1);
    }

    @Test
    void noLocationsReturnsEmptyList() throws Exception {
        call(staff, variant).andExpect(status().isOk()).andExpect(jsonPath("$.locations").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"products", "product_variants"})
    void inactiveProductOrVariantIsHiddenEvenFromManager(String table) throws Exception {
        jdbc.update("UPDATE " + table + " SET active=false");
        for (Long actor : List.of(staff, manager)) {
            call(actor, variant).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("PRODUCT_VARIANT_NOT_FOUND"));
        }
    }

    @Test
    void validatesIdsAndRequiresRealBearerAndHasNoWriteEndpoint() throws Exception {
        mvc.perform(get(path(variant))).andExpect(status().isUnauthorized());
        mvc.perform(get(path(variant)).param("userId", staff.toString())).andExpect(status().isUnauthorized());
        call(staff, 0L).andExpect(status().isBadRequest());
        call(staff, -1L).andExpect(status().isBadRequest());
        call(staff, Long.MAX_VALUE).andExpect(status().isNotFound());
        String token = sessions.open(manager).response().accessToken();
        mvc.perform(patch(path(variant)).header("Authorization", "Bearer " + token)
                .contentType("application/json").content("{\"lastVerifiedQuantity\":10}"))
                .andExpect(status().isMethodNotAllowed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "REJECTED", "INACTIVE"})
    void rejectsNonActiveUsersWithOtherwiseValidSession(String state) throws Exception {
        String token = sessions.open(staff).response().accessToken();
        jdbc.update("UPDATE users SET status=? WHERE id=?", state, staff);
        mvc.perform(get(path(variant)).header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCOUNT_" + state));
    }

    @Test
    void databaseEnforcesUniqueScopeVerificationTupleQuantityAndForeignKeys() {
        Long shared = location("143", null, true);
        insert(variant, shared, null, null, null);
        assertThatThrownBy(() -> insert(variant, shared, 1, NOW, staff)).isInstanceOf(DataIntegrityViolationException.class);
        records.deleteAll();
        assertThatThrownBy(() -> insert(variant, shared, -1, NOW, staff)).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ck_stock_records_quantity");
        assertThatThrownBy(() -> insert(variant, shared, 1, null, staff)).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ck_stock_records_verification");
        assertThatThrownBy(() -> insert(variant, shared, null, NOW, staff)).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ck_stock_records_verification");
        assertThatThrownBy(() -> insert(variant, shared, 1, NOW, null)).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ck_stock_records_verification");
        assertThatThrownBy(() -> insert(Long.MAX_VALUE, shared, 1, NOW, staff)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insert(variant, Long.MAX_VALUE, 1, NOW, staff)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insert(variant, shared, 1, NOW, Long.MAX_VALUE)).isInstanceOf(DataIntegrityViolationException.class);
        insert(variant, shared, 0, NOW, staff);
        assertThatThrownBy(() -> jdbc.update("UPDATE stock_records SET version=-1")).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ck_stock_records_version");
    }

    @Test
    void v11UpgradeAndReexecutionPreserveExistingMastersAndStockData() throws Exception {
        String schema = "stock_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        try (var c = DriverManager.getConnection(mysql.getJdbcUrl(), "root", mysql.getPassword()); var sql = c.createStatement()) {
            sql.execute("CREATE DATABASE " + schema + " CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        }
        String url = mysql.getJdbcUrl().replace("/" + mysql.getDatabaseName(), "/" + schema);
        Flyway.configure().dataSource(url, "root", mysql.getPassword()).locations("classpath:db/migration").target("11").load().migrate();
        try (var c = DriverManager.getConnection(url, "root", mysql.getPassword()); var sql = c.createStatement()) {
            sql.executeUpdate("INSERT INTO products(id,name,created_at,updated_at) VALUES (1,'기존상품',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))");
            sql.executeUpdate("INSERT INTO product_variants(id,product_id,sku,created_at,updated_at) VALUES (1,1,'OLD',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))");
            sql.executeUpdate("UPDATE storage_locations SET name='변경된 공용창고' WHERE id=1");
        }
        var flyway = Flyway.configure().dataSource(url, "root", mysql.getPassword()).locations("classpath:db/migration").load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(3);
        try (var c = DriverManager.getConnection(url, "root", mysql.getPassword()); var sql = c.createStatement()) {
            sql.executeUpdate("INSERT INTO stock_records(product_variant_id,storage_location_id,updated_at) VALUES (1,1,UTC_TIMESTAMP(6))");
            assertThat(flyway.migrate().migrationsExecuted).isZero();
            flyway.validate();
            try (var rows = sql.executeQuery("SELECT (SELECT COUNT(*) FROM products WHERE name='기존상품'),(SELECT COUNT(*) FROM product_variants WHERE sku='OLD'),(SELECT COUNT(*) FROM storage_locations WHERE name='변경된 공용창고'),(SELECT COUNT(*) FROM stock_records)")) {
                assertThat(rows.next()).isTrue();
                for (int i = 1; i <= 4; i++) assertThat(rows.getInt(i)).isEqualTo(1);
            }
        }
    }

    private Long employee(String name, Long home) {
        var user = User.createPending(name + "@example.com", "hash", name, NOW);
        user.approve(UserRole.STAFF, home, manager, NOW);
        return users.saveAndFlush(user).getId();
    }
    private Long location(String name, Long home, boolean active) {
        var location = StorageLocation.create(name, home == null ? StorageLocationType.SHARED_EXTERNAL : StorageLocationType.INTERNAL, home, NOW);
        location.change(name, active, NOW);
        return locations.saveAndFlush(location).getId();
    }
    private void insert(Long option, Long location, Integer quantity, Instant verifiedAt, Long verifiedBy) {
        jdbc.update("INSERT INTO stock_records(product_variant_id,storage_location_id,last_verified_quantity,last_verified_at,last_verified_by,updated_at) VALUES (?,?,?,?,?,?)",
                option, location, quantity, verifiedAt == null ? null : LocalDateTime.ofInstant(verifiedAt, ZoneOffset.UTC),
                verifiedBy, LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
    }
    private String path(Long id) { return "/api/v1/product-variants/" + id + "/stock-records"; }
    private ResultActions call(Long actor, Long option) throws Exception {
        return mvc.perform(get(path(option)).header("Authorization", "Bearer " + sessions.open(actor).response().accessToken()));
    }
    @TestConfiguration(proxyBeanMethods = false)
    static class TimeConfig { @Bean @Primary Clock stockClock() { return Clock.fixed(NOW, ZoneOffset.UTC); } }
}
