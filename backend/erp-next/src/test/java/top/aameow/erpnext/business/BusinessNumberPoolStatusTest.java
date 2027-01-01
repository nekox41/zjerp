package top.aameow.erpnext.business;

import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.security.web.access.ExceptionTranslationFilter;
import org.springframework.security.web.authentication.Http403ForbiddenEntryPoint;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.auth.CurrentUser;
import static org.junit.jupiter.api.Assertions.*;
import static top.aameow.erpnext.business.BusinessNumberPoolStatusController.Occupation;

class BusinessNumberPoolStatusTest {
    @EnableMethodSecurity
    static class Security {}

    private final UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
        new CurrentUser(1,"fixture","测试",null,"",List.of()),null,List.of(new SimpleGrantedAuthority("other")));

    @Test void deniesBothEndpointsWithoutPermissions() throws Exception {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.register(Security.class);
            context.registerBean(BusinessNumberPoolStatusController.class,
                () -> new BusinessNumberPoolStatusController(new JdbcTemplate()));
            context.refresh();
            SecurityContextHolder.getContext().setAuthentication(auth);
            var controller = context.getBean(BusinessNumberPoolStatusController.class);
            var mvc = MockMvcBuilders.standaloneSetup(controller)
                .addFilters(new ExceptionTranslationFilter(new Http403ForbiddenEntryPoint())).build();
            mvc.perform(get("/api/business/number-pool/status").principal(auth))
                .andExpect(status().isForbidden());
            mvc.perform(post("/api/business/number-pool/offline-occupy").principal(auth)
                .contentType("application/json").content("{\"number\":\"A\",\"purpose\":\"contract\"}"))
                .andExpect(status().isForbidden());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named="ERP_TEST_PG_PORT",matches="[0-9]+")
    void offlineStatusAndConflicts() throws Exception {
        String url = "jdbc:postgresql://127.0.0.1:"+System.getenv("ERP_TEST_PG_PORT")+"/postgres";
        var ds = new SingleConnectionDataSource(url,System.getProperty("user.name"),"",true);
        var db = new JdbcTemplate(ds);
        String schema = "pool_"+UUID.randomUUID().toString().replace("-","");
        try {
            db.execute("BEGIN");
            db.execute("CREATE SCHEMA "+schema);
            db.execute("SET LOCAL search_path TO "+schema);
            db.execute(Files.readString(Path.of("../../erp-next/db/schema.sql")));
            db.execute("INSERT INTO erp_identity(username,password_hash,display_name) VALUES('fixture','unused','测试')");
            var controller = new BusinessNumberPoolStatusController(db);
            var request = new Occupation(" zjwb-2026-088 ","contract","纸质合同");
            assertEquals(88,controller.occupy(request,auth).get("last_number"));
            var status = controller.status();
            var pool = (Map<?,?>)((List<?>)status.get("pools")).get(0);
            assertEquals("ZJWB-2026-089",pool.get("next_preview"));
            var record = (Map<?,?>)((List<?>)status.get("reservations")).get(0);
            assertEquals("offline_occupied",record.get("status"));
            assertEquals("纸质合同",record.get("note"));
            assertEquals(409,assertThrows(ResponseStatusException.class,
                () -> controller.occupy(request,auth)).getStatusCode().value());
            assertEquals(88,controller.occupy(new Occupation("ZJWB-2026-012","project",""),auth).get("last_number"));
            assertNull(controller.occupy(new Occupation("PAPER-A","project",""),auth).get("last_number"));
            var active = BusinessNumberPool.reserve(db,"fire_inspection","contract",1);
            assertEquals(409,assertThrows(ResponseStatusException.class,
                () -> controller.occupy(new Occupation(active.number(),"project",""),auth)).getStatusCode().value());
        } finally {
            try { db.execute("ROLLBACK"); } finally { ds.destroy(); }
        }
    }
}
