package top.aameow.erpnext.business;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import java.nio.file.*;
import java.util.function.BiFunction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.web.server.ResponseStatusException;

class DirectoryPaginationTest {
    @Configuration @EnableMethodSecurity @EnableTransactionManagement
    static class Config {
        @Bean JdbcTemplate jdbc(DriverManagerDataSource ds){return new JdbcTemplate(ds);}
        @Bean DataSourceTransactionManager transactionManager(DriverManagerDataSource ds){return new DataSourceTransactionManager(ds);}
        @Bean BusinessController business(JdbcTemplate db){return new BusinessController(db);}
        @Bean PartnerMaintenanceController partners(JdbcTemplate db){return new PartnerMaintenanceController(db);}
        @Bean EmployeeArchiveController employees(JdbcTemplate db){return new EmployeeArchiveController(db,null,null);}
    }
    @Test @EnabledIfEnvironmentVariable(named="ERP_TEST_PG_PORT",matches="[0-9]+")
    void fiveDirectoriesHaveAccurateTotalsAndNoMissingOrRepeatedRows() throws Exception {
        String url="jdbc:postgresql://127.0.0.1:"+System.getenv("ERP_TEST_PG_PORT")+"/postgres", user=System.getProperty("user.name");
        String schema="page_test_"+UUID.randomUUID().toString().replace("-","");
        var admin=new JdbcTemplate(new DriverManagerDataSource(url,user,""));
        admin.execute("CREATE SCHEMA "+schema);
        try(var ctx=new AnnotationConfigApplicationContext()){
            ctx.getBeanFactory().registerSingleton("ds",new DriverManagerDataSource(url+"?currentSchema="+schema,user,""));
            ctx.register(Config.class);ctx.refresh();
            var db=ctx.getBean(JdbcTemplate.class);db.execute(Files.readString(Path.of("../../erp-next/db/schema.sql")));
            db.execute("INSERT INTO erp_partner(name) SELECT '同名' FROM generate_series(1,501)");
            db.execute("INSERT INTO erp_employee(full_name,employee_type) SELECT '员工'||i,CASE WHEN i=1 THEN 'engineer' ELSE 'operator' END FROM generate_series(1,501)i");
            db.execute("INSERT INTO erp_customer(name) SELECT '甲方'||i FROM generate_series(1,501)i");
            db.execute("INSERT INTO erp_contract(contract_no,title) SELECT 'C'||i,'合同'||i FROM generate_series(1,501)i");
            db.execute("INSERT INTO erp_contract_service(contract_id,service_type) SELECT id,CASE WHEN id=1 THEN 'fire_inspection' ELSE 'maintenance' END FROM erp_contract");
            db.execute("INSERT INTO erp_project(project_no,name,service_type) SELECT 'P'||i,'项目'||i,CASE WHEN i=1 THEN 'fire_inspection' ELSE 'other' END FROM generate_series(1,501)i");
            var b=ctx.getBean(BusinessController.class);var p=ctx.getBean(PartnerMaintenanceController.class);var e=ctx.getBean(EmployeeArchiveController.class);
            var response=new MockHttpServletResponse();
            var auth=new UsernamePasswordAuthenticationToken("fixture",null,List.of("project:read","employee:read","customer:read","contract:read","partner:read").stream().map(SimpleGrantedAuthority::new).toList());
            SecurityContextHolder.getContext().setAuthentication(auth);
            List<BiFunction<Integer,Integer,Map<String,Object>>> pages=List.of(
                (n,s)->b.customersPage("","",n,s),(n,s)->b.contractsPage("","","",n,s),(n,s)->p.partnersPage("",n,s),
                (n,s)->e.listPage("","",response,n,s),(n,s)->b.projectsPage("","","","","","","","",auth,n,s));
            for(var fetch:pages){
                for(int size:List.of(20,50,100)){
                    var ids=new HashSet<Object>();
                    int last=(501+size-1)/size;
                    for(int n=1;n<=last;n++){
                        var result=fetch.apply(n,size);
                        assertEquals(501L,result.get("total"));assertEquals((long)n,result.get("page"));
                        for(Object item:(List<?>)result.get("items"))assertTrue(ids.add(((Map<?,?>)item).get("id")));
                    }
                    assertEquals(501,ids.size());
                    assertEquals((long)last,fetch.apply(Integer.MAX_VALUE,size).get("page"));
                }
                for(var bad:List.of(new int[]{0,20},new int[]{1,0},new int[]{1,101}))assertThrows(ResponseStatusException.class,()->fetch.apply(bad[0],bad[1]));
            }
            assertEquals(1L,b.contractsPage("","","fire_inspection",99,20).get("total"));
            assertEquals(1L,e.listPage("","engineer",response,1,20).get("total"));assertEquals("private, no-store",response.getHeader("Cache-Control"));
            assertEquals(1L,b.projectsPage("","","fire_inspection","","","","","none",auth,1,20).get("total"));
            assertEquals(1L,b.customersPage("甲方501","active",1,20).get("total"));
            assertEquals(1L,p.partnersPage("#501",1,20).get("total"));assertEquals(0L,p.partnersPage("501",1,20).get("total"));assertEquals(0L,p.partnersPage("#9999999999999999999999",1,20).get("total"));
            for(var legacy:List.of(b.customers("",""),b.contracts("","",""),b.projects("","","","","","","","",auth),e.list("","",response),p.partners("")))assertEquals(500,legacy.size());
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("reader",null,List.of()));
            for(var fetch:pages)assertThrows(AccessDeniedException.class,()->fetch.apply(1,20));
        }finally{SecurityContextHolder.clearContext();admin.execute("DROP SCHEMA "+schema+" CASCADE");}
    }
}
