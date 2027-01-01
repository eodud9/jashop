package com.jashop.backend.workforce.infrastructure;

import com.jashop.backend.user.domain.UserRole;
import com.jashop.backend.workforce.api.dto.ScheduleRosterEntry;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ScheduleRosterRepository {
    private final JdbcTemplate jdbc;

    public ScheduleRosterRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<ScheduleRosterEntry> findActiveRoster(LocalDate day) {
        return jdbc.query("""
                SELECT u.id, u.name, u.role, u.home_store_id, home.name AS home_name, home.active AS home_active,
                       ws.id AS schedule_id, ws.store_id AS scheduled_store_id, assigned.name AS assigned_name
                FROM users u
                LEFT JOIN stores home ON home.id = u.home_store_id
                LEFT JOIN work_schedules ws ON ws.user_id = u.id AND ws.active_work_date = ?
                LEFT JOIN stores assigned ON assigned.id = ws.store_id
                WHERE u.status = 'ACTIVE'
                ORDER BY home.name, u.name, u.id
                """, (row, index) -> new ScheduleRosterEntry(row.getLong("id"), row.getString("name"),
                UserRole.valueOf(row.getString("role")), row.getObject("home_store_id", Long.class),
                row.getString("home_name"), row.getBoolean("home_active"), row.getObject("schedule_id", Long.class),
                row.getObject("scheduled_store_id", Long.class), row.getString("assigned_name")), day);
    }
}
