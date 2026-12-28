package top.aameow.erpnext.business;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.auth.CurrentUser;
import top.aameow.erpnext.migration.LegacySqlParser;
import top.aameow.erpnext.migration.LegacySqlRemapper;

class PartnerMergeDeleteTest {
    @Configuration @EnableMethodSecurity @EnableTransactionManagement
    static class Config {
        @Bean LegacySqlRemapper remapper(JdbcTemplate jdbc){return new LegacySqlRemapper(jdbc,null,null);}
        @Bean JdbcTemplate jdbc(DriverManagerDataSource source){return new JdbcTemplate(source);}
        @Bean DataSourceTransactionManager transactionManager(DriverManagerDataSource source){return new DataSourceTransactionManager(source);}
        @Bean PartnerMaintenanceController controller(JdbcTemplate jdbc){return new PartnerMaintenanceController(jdbc);}
    }
    private static Authentication login(String... perms){
        var user = new CurrentUser(1,"fixture","测试",null,"",List.of());
        var auth = new UsernamePasswordAuthenticationToken(user,null,
            Arrays.stream(perms).map(SimpleGrantedAuthority::new).toList());
        SecurityContextHolder.getContext().setAuthentication(auth);
        return auth;
    }
    @Test @EnabledIfEnvironmentVariable(named="ERP_TEST_PG_PORT",matches="[0-9]+")
    void transfersWithoutLosingHistoryAndProtectsReferencedRecords() throws Exception {
        String url="jdbc:postgresql://127.0.0.1:"+System.getenv("ERP_TEST_PG_PORT")+"/postgres";
        String schema="partner_test_"+UUID.randomUUID().toString().replace("-","");
        var admin=new JdbcTemplate(new DriverManagerDataSource(url,System.getProperty("user.name"),""));
        admin.execute("CREATE SCHEMA "+schema);
        var source=new DriverManagerDataSource(url+"?currentSchema="+schema,System.getProperty("user.name"),"");
        try(var ctx=new AnnotationConfigApplicationContext()){
            ctx.getBeanFactory().registerSingleton("source",source);
            ctx.register(Config.class);ctx.refresh();
            var db=ctx.getBean(JdbcTemplate.class);
            var controller=ctx.getBean(PartnerMaintenanceController.class);
            db.execute(Files.readString(Path.of("../../erp-next/db/schema.sql")));
            db.execute("INSERT INTO erp_identity(username,password_hash,display_name) VALUES('fixture','unused','测试')");
            db.execute("INSERT INTO erp_partner(name,contact,region) VALUES('来源','源号码','源地区'),('保留',NULL,'目标地区'),('项目引用',NULL,NULL),('无引用',NULL,NULL),('导入档案',NULL,NULL)");
            db.execute("INSERT INTO erp_contract(contract_no,title) VALUES('C1','迁移'),('C2','共有')");
            db.execute("INSERT INTO erp_contract_partner VALUES(1,1,12.34,'保留原分成备注','2026-01-01'),(2,1,2.20,'来源备注',now()),(2,2,3.30,'目标备注',now())");
            db.execute("INSERT INTO erp_project(project_no,name,partner_id) VALUES('P1','独立项目',1),('P2','独立引用',3)");
            db.execute("""
                INSERT INTO erp_legacy_migration_map(source_namespace,source_table,source_key,source_sha256,
                  decision_sha256,target_table,target_id,archive_sha256)
                VALUES('legacy_sql','zj_intermediary','a','a','b','erp_partner',1,'c'),
                      ('legacy_sql','zj_intermediary','b','a','b','erp_partner',2,'c'),
                      ('legacy_sql','zj_intermediary','c','a','b','erp_partner',5,'c')
                """);
            var to=new PartnerMaintenanceController.MergePartner(2L);
            login("partner:read");
            assertThrows(AccessDeniedException.class,()->controller.deletePartner(4));
            var limited=login("partner:write","contract:write");
            assertThrows(AccessDeniedException.class,()->controller.mergePartner(1,to,limited));
            var auth=login("partner:read","partner:write","contract:write","project:write");
            assertEquals(400,assertThrows(ResponseStatusException.class,()->controller.mergePartner(2,to,auth)).getStatusCode().value());
            assertEquals(404,assertThrows(ResponseStatusException.class,()->controller.mergePartner(99,to,auth)).getStatusCode().value());
            var overlap=assertThrows(ResponseStatusException.class,()->controller.mergePartner(1,to,auth));
            assertEquals(409,overlap.getStatusCode().value());
            assertTrue(overlap.getReason().contains("C2"));
            var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders
                .standaloneSetup(controller).build();
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/business/partners/1/merge")
                .principal(auth).contentType("application/json").content("{\"targetId\":2}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isConflict())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.detail",
                    org.hamcrest.Matchers.containsString("C2")));
            assertEquals(2,db.queryForObject("SELECT count(*) FROM erp_contract_partner WHERE partner_id=1",Integer.class));
            for(long id:new long[]{1,3,5})assertEquals(409,assertThrows(ResponseStatusException.class,()->controller.deletePartner(id)).getStatusCode().value());
            assertEquals(true,controller.partner(5).get("hasImportLinks"));
            assertEquals(1L,controller.partner(3).get("projectCount"));
            db.update("DELETE FROM erp_contract_partner WHERE partner_id=1 AND contract_id=2");
            db.execute("ALTER TABLE erp_project ADD CONSTRAINT injected_failure CHECK(partner_id<>2)");
            assertThrows(DataIntegrityViolationException.class,()->controller.mergePartner(1,to,auth));
            assertEquals(1L,db.queryForObject("SELECT partner_id FROM erp_contract_partner WHERE contract_id=1",Long.class));
            db.execute("ALTER TABLE erp_project DROP CONSTRAINT injected_failure");
            var result=controller.mergePartner(1,to,auth);
            assertEquals(1,result.get("movedContracts"));assertEquals(1,result.get("movedProjects"));
            assertEquals(0,db.queryForObject("SELECT count(*) FROM erp_partner WHERE id=1",Integer.class));
            assertEquals("源号码",controller.partner(2).get("contact"));assertEquals("目标地区",controller.partner(2).get("region"));
            assertEquals(2L,db.queryForObject("SELECT partner_id FROM erp_project WHERE project_no='P1'",Long.class));
            assertEquals(1,db.queryForObject("SELECT count(*) FROM erp_project_log WHERE actor_identity_id=1 AND project_id=1",Integer.class));
            assertEquals(1,db.queryForObject("SELECT count(*) FROM erp_contract_partner WHERE contract_id=1 AND partner_id=2 AND share_percent=12.34 AND notes='保留原分成备注' AND created_at='2026-01-01'",Integer.class));
            assertEquals(1,db.queryForObject("SELECT count(*) FROM erp_contract_partner WHERE contract_id=2 AND share_percent=3.30 AND notes='目标备注'",Integer.class));
            assertEquals(List.of(2L,2L,5L),db.queryForList("SELECT target_id FROM erp_legacy_migration_map ORDER BY source_key",Long.class));
            assertEquals(404,assertThrows(ResponseStatusException.class,()->controller.mergePartner(1,to,auth)).getStatusCode().value());

            var dump=LegacySqlParser.parse("INSERT INTO `zj_intermediary` (`id`,`name`) VALUES ('a','来源'),('b','保留');"
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            var opts=new LegacySqlRemapper.MigrationOptions(false,false,false,false,false);
            for(int i=0;i<2;i++)ctx.getBean(LegacySqlRemapper.class).execute(dump,opts,1L,"synthetic.sql");
            assertEquals(0,db.queryForObject("SELECT count(*) FROM erp_partner WHERE name='来源'",Integer.class));
            assertEquals(List.of(2L,2L,5L),db.queryForList("SELECT target_id FROM erp_legacy_migration_map WHERE source_table='zj_intermediary' ORDER BY source_key",Long.class));

            // An in-flight contract insertion holds the FK key-share lock; once it commits,
            // a racing delete must see and reject the reference, not silently detach it.
            try(var c=source.getConnection();var st=c.createStatement()){
                c.setAutoCommit(false);
                st.executeUpdate("INSERT INTO erp_contract_partner(contract_id,partner_id,share_percent) VALUES(2,4,1)");
                var executor=Executors.newSingleThreadExecutor();
                try {
                    var attempted=new CountDownLatch(1);
                    var racing=executor.submit(()->{
                        login("partner:write");
                        try{attempted.countDown();return assertThrows(ResponseStatusException.class,()->controller.deletePartner(4)).getStatusCode().value();}
                        finally{SecurityContextHolder.clearContext();}
                    });
                    assertTrue(attempted.await(5,TimeUnit.SECONDS));c.commit();
                    assertEquals(409,racing.get(5,TimeUnit.SECONDS));
                } finally {executor.shutdownNow();}
            }
            db.update("DELETE FROM erp_contract_partner WHERE partner_id=4");
            assertEquals(true,controller.deletePartner(4).get("deleted"));
            assertEquals(404,assertThrows(ResponseStatusException.class,()->controller.deletePartner(4)).getStatusCode().value());

            db.execute("INSERT INTO erp_partner(id,name,contact,region) SELECT n,'同名','电话','地区' FROM generate_series(10,515) n");
            db.execute("INSERT INTO erp_partner(id,name,contact,region) VALUES(600,'单独','505','地区')");
            var same=controller.partners("同名");
            assertEquals(500,same.size());
            assertEquals(509L,same.get(499).get("id"));
            assertEquals(515L,controller.partners(" #515 ").get(0).get("id"));
            assertEquals(600L,controller.partners("505").get(0).get("id"));
            assertEquals(0,controller.partners("#0").size());
            assertEquals(0,controller.partners("#9223372036854775808").size());
            assertEquals(0,controller.partners("#99999").size());
            assertEquals(0,controller.partners("#515 OR 1=1").size());
            login("partner:write");
            assertThrows(AccessDeniedException.class,()->controller.partners("#515"));
        } finally {SecurityContextHolder.clearContext();admin.execute("DROP SCHEMA "+schema+" CASCADE");}
    }
}
