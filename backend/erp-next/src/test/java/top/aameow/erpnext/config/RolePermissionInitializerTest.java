package top.aameow.erpnext.config;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class RolePermissionInitializerTest {
    @Test
    void skipsWhenRoleTablesAreMissing() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Boolean.class))).thenReturn(false);

        new RolePermissionInitializer(jdbc).run(new DefaultApplicationArguments());

        verify(jdbc, never()).update(anyString());
    }

    @Test
    void syncsAdminAndUnifiedManagerEmployeePermissions() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Boolean.class))).thenReturn(true);

        new RolePermissionInitializer(jdbc).run(new DefaultApplicationArguments());

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc, times(3)).update(sqlCaptor.capture());
        List<String> sqls = sqlCaptor.getAllValues();

        assertTrue(sqls.get(0).contains("r.code = 'admin'"));
        assertTrue(sqls.get(1).contains("DELETE FROM erp_role_permission"));
        assertTrue(sqls.get(1).contains("r.code IN ('manager', 'employee')"));
        assertTrue(sqls.get(1).contains("p.code LIKE 'identity:%'"));
        assertTrue(sqls.get(2).contains("r.code IN ('manager', 'employee')"));
        assertTrue(sqls.get(2).contains("p.code NOT LIKE 'identity:%'"));
        assertEquals(3, sqls.size());
    }
}
