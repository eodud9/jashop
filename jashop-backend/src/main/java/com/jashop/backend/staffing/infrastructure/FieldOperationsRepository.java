package com.jashop.backend.staffing.infrastructure;

import com.jashop.backend.staffing.domain.FieldActivity;
import com.jashop.backend.staffing.domain.FieldActivity.State;
import com.jashop.backend.staffing.domain.SupportRequest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class FieldOperationsRepository {
    private static final String ACTIVITIES = """
            SELECT a.*, r.requesting_store_id AS destination_store_id
            FROM field_activities a LEFT JOIN support_requests r ON a.support_request_id = r.id
            """;
    private final JdbcClient jdbc;

    public FieldOperationsRepository(org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.jdbc = JdbcClient.create(jdbc);
    }

    public List<FieldActivity> active(Long worker, boolean lock) {
        return jdbc.sql(ACTIVITIES + " WHERE a.worker_id = ? AND a.active_slot IS NOT NULL" +
                        (lock ? " FOR UPDATE OF a" : ""))
                .param(worker).query(this::activity).list();
    }

    public Optional<FieldActivity> find(Long id) {
        return jdbc.sql(ACTIVITIES + " WHERE a.id = ?").param(id).query(this::activity).optional();
    }

    public List<FieldActivity> active() {
        return jdbc.sql(ACTIVITIES + " WHERE a.active_slot IS NOT NULL").query(this::activity).list();
    }

    public FieldActivity create(Long worker, Long store, Long creator, Long support, String title, String destination,
            State state, Instant now) {
        var keys = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO field_activities
                (worker_id, team_store_id, created_by, support_request_id, title, destination, state, created_at, changed_at, started_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """).param(worker).param(store).param(creator).param(support).param(title).param(destination)
                .param(state.name()).param(utc(now)).param(utc(now))
                .param(state == State.OUTBOUND ? utc(now) : null).update(keys, "id");
        return find(keys.getKey().longValue()).orElseThrow();
    }

    public FieldActivity transition(Long id, State state, Instant now) {
        jdbc.sql("""
                UPDATE field_activities SET state = ?, changed_at = ?,
                    started_at = CASE WHEN ? = 'OUTBOUND' THEN COALESCE(started_at, ?) ELSE started_at END
                WHERE id = ?
                """).param(state.name()).param(utc(now)).param(state.name()).param(utc(now))
                .param(id).update();
        return find(id).orElseThrow();
    }

    public SupportRequest createSupport(Long requester, Long to, Long from, int count, Instant now) {
        var keys = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO support_requests (requested_by, requesting_store_id, source_store_id, headcount, created_at)
                VALUES (?, ?, ?, ?, ?)
                """).param(requester).param(to).param(from).param(count).param(utc(now)).update(keys, "id");
        return support(keys.getKey().longValue(), false).orElseThrow();
    }

    public Optional<SupportRequest> support(Long id, boolean lock) {
        return jdbc.sql("SELECT * FROM support_requests WHERE id = ?" + (lock ? " FOR UPDATE" : ""))
                .param(id).query(this::supportRow).optional();
    }

    public List<SupportRequest> supportFor(Long store) {
        var query = store == null
                ? jdbc.sql("SELECT * FROM support_requests ORDER BY id DESC LIMIT 100")
                : jdbc.sql("""
                        SELECT * FROM support_requests WHERE requesting_store_id = ? OR source_store_id = ?
                        ORDER BY id DESC LIMIT 100
                        """).param(store).param(store);
        return query.query(this::supportRow).list();
    }

    public SupportRequest decide(Long id, Long actor, SupportRequest.State state, Instant time) {
        jdbc.sql("UPDATE support_requests SET state = ?, decided_at = ?, decided_by = ? WHERE id = ?")
                .param(state.name()).param(utc(time)).param(actor).param(id).update();
        return support(id, false).orElseThrow();
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        return row.getObject(column, LocalDateTime.class).toInstant(ZoneOffset.UTC);
    }

    private FieldActivity activity(ResultSet rs, int row) throws SQLException {
        var started = rs.getObject("started_at", LocalDateTime.class);
        return new FieldActivity(rs.getLong("id"), rs.getLong("worker_id"), rs.getLong("team_store_id"),
                rs.getObject("support_request_id", Long.class), rs.getObject("destination_store_id", Long.class),
                rs.getString("title"), rs.getString("destination"), State.valueOf(rs.getString("state")),
                started == null ? null : started.toInstant(ZoneOffset.UTC), instant(rs, "changed_at"));
    }

    private SupportRequest supportRow(ResultSet rs, int row) throws SQLException {
        return new SupportRequest(rs.getLong("id"), rs.getLong("requesting_store_id"), rs.getLong("source_store_id"),
                rs.getInt("headcount"), SupportRequest.State.valueOf(rs.getString("state")),
                instant(rs, "created_at"));
    }
}
