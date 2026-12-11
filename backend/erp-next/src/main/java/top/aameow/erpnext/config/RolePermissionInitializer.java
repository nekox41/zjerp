package top.aameow.erpnext.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ensures role permissions in erp_role_permission stay synchronized on startup
 * for both fresh and existing databases:
 * - admin: all permissions
 * - manager & employee: identical permissions, all except identity:* (system management)
 */
@Component
@Order(25)
public class RolePermissionInitializer implements ApplicationRunner {
    private final JdbcTemplate jdbc;

    public RolePermissionInitializer(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        Boolean ready = jdbc.queryForObject(
            "SELECT to_regclass('public.erp_role') IS NOT NULL " +
            "AND to_regclass('public.erp_permission') IS NOT NULL " +
            "AND to_regclass('public.erp_role_permission') IS NOT NULL",
            Boolean.class
        );
        if (!Boolean.TRUE.equals(ready)) {
            return;
        }

        jdbc.update("""
            INSERT INTO erp_role_permission (role_id, permission_id)
            SELECT r.id, p.id
            FROM erp_role r
            CROSS JOIN erp_permission p
            WHERE r.code = 'admin'
            ON CONFLICT (role_id, permission_id) DO NOTHING
            """);

        jdbc.update("""
            DELETE FROM erp_role_permission rp
            USING erp_role r, erp_permission p
            WHERE rp.role_id = r.id
              AND rp.permission_id = p.id
              AND r.code IN ('manager', 'employee')
              AND p.code LIKE 'identity:%'
            """);

        jdbc.update("""
            INSERT INTO erp_role_permission (role_id, permission_id)
            SELECT r.id, p.id
            FROM erp_role r
            CROSS JOIN erp_permission p
            WHERE r.code IN ('manager', 'employee')
              AND p.code NOT LIKE 'identity:%'
            ON CONFLICT (role_id, permission_id) DO NOTHING
            """);
    }
}
