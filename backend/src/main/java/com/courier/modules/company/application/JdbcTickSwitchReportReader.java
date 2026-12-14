package com.courier.modules.company.application;

import com.courier.shared.domain.TimeOrderedUuid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Plain SQL: the report table is written by migrations only and has no entity. */
@Component
@RequiredArgsConstructor
public class JdbcTickSwitchReportReader implements TickSwitchReportReader {

    private static final String SQL = """
            SELECT NULLIF(TRIM(CONCAT_WS(' ', u.first_name, u.last_name)), '') AS full_name,
                   u.email, r.role_name, b.branch_name,
                   COALESCE(m.title, t.menu_code) AS menu_title, t.action, t.module, t.stored_value
            FROM tick_switch_report t
            LEFT JOIN users u ON u.id = t.user_id
            LEFT JOIN company_roles r ON r.id = t.role_id
            LEFT JOIN branches b ON b.id = u.branch_id
            LEFT JOIN menu_items m ON m.code = t.menu_code AND m.deleted = FALSE
            WHERE t.company_id = ?
            ORDER BY t.module, r.role_name, full_name, u.email, menu_title, t.action
            """;

    private final JdbcTemplate jdbc;

    @Override
    @Transactional(readOnly = true)
    public List<Row> rowsOf(UUID companyId) {
        return jdbc.query(SQL, (rs, i) -> {
            String role = rs.getString("role_name");
            String name = rs.getString("full_name");
            String user = role != null ? null : (name != null ? name : rs.getString("email"));
            return new Row(user, role, rs.getString("branch_name"), rs.getString("menu_title"),
                    rs.getString("action"), rs.getString("module"), rs.getBoolean("stored_value"));
        }, (Object) TimeOrderedUuid.toBytes(companyId));
    }
}
