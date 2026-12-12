package top.aameow.erpnext.business;

import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.auth.CurrentUser;
import static org.junit.jupiter.api.Assertions.*;

class ProjectNumberTest {
    @Test void formats() {
        for (String type : List.of("fire_inspection","fire_assessment","fire_evaluation","other")) {
            assertEquals("legacy",BusinessNumberPool.defaultFormat(type,"project"));
            assertEquals("new",BusinessNumberPool.defaultFormat(type,"contract"));
            assertThrows(ResponseStatusException.class,()->BusinessNumberPool.reserve(null,type,"project","new",1));
        }
        assertEquals("new",BusinessNumberPool.defaultFormat("maintenance","project"));
        assertEquals("new",BusinessNumberPool.defaultFormat("maintenance","maintenance_renewal"));
    }

    @Test @EnabledIfEnvironmentVariable(named="ERP_TEST_PG_PORT", matches="[0-9]+")
    void projectAndContractPools() throws Exception {
        String url="jdbc:postgresql://127.0.0.1:"+System.getenv("ERP_TEST_PG_PORT")+"/postgres";
        String sql=Files.readString(Path.of("../../erp-next/db/schema.sql"));
        try(var ds=new SingleConnectionDataSource(url,System.getProperty("user.name"),"",true)){
            var db=new JdbcTemplate(ds);
            new TransactionTemplate(new DataSourceTransactionManager(ds)).executeWithoutResult(tx->{
                tx.setRollbackOnly();
                String schema="number_test_"+UUID.randomUUID().toString().replace("-","");
                db.execute("CREATE SCHEMA "+schema);
                db.execute("SET LOCAL search_path TO "+schema);
                db.execute(sql);
                db.execute("INSERT INTO erp_identity(username,password_hash,display_name) VALUES('fixture','unused','测试')");
                var actor=new TestingAuthenticationToken(new CurrentUser(1,"test","测试",null,"",List.of()),null,"project:write","contract:write");
                var numbers=new BusinessNumberReservationController(db);
                var business=new BusinessController(db);
                var today=LocalDate.now(ZoneId.of("Asia/Shanghai"));
                String month=today.format(DateTimeFormatter.ofPattern("yyyyMM"));
                var types=Map.of("fire_inspection","JC","fire_assessment","PD","fire_evaluation","PG","other","QT");
                for(var entry:types.entrySet()){
                    String type=entry.getKey(), prefix="ZJXF"+month+entry.getValue();
                    var request=Map.<String,Object>of("serviceType",type,"purpose","project");
                    var first=numbers.reserve(request,actor);
                    assertEquals("legacy",first.get("numberFormat"));
                    numbers.release(first.get("id").toString(),actor);
                    var manual=numbers.reserve(request,actor);
                    assertEquals(first.get("number"),manual.get("number"));
                    var project=business.createProject(Map.of("name","测试","serviceType",type,"numberReservationId",manual.get("id")),actor);
                    assertEquals(prefix+"001",project.get("project_no"));
                    var reserved=numbers.reserve(Map.of("serviceType",type,"purpose","contract"),actor);
                    var contract=business.createContract(Map.of("title","测试","serviceType",type,"numberReservationId",reserved.get("id")),actor);
                    assertEquals(("other".equals(type)?"ZJFW":"ZJ"+entry.getValue())+"-"+today.getYear()+"-001",contract.get("contract_no"));
                    assertEquals(prefix+"002",db.queryForObject("SELECT project_no FROM erp_project WHERE contract_id=?",String.class,contract.get("id")));
                }
                var old=numbers.reserve(Map.of("serviceType","other","purpose","contract"),actor);
                db.update("UPDATE erp_number_reservation SET purpose='project' WHERE reservation_id=?::uuid",old.get("id"));
                assertEquals(409,assertThrows(ResponseStatusException.class,()->business.createProject(
                    Map.of("name","旧预留","serviceType","other","numberReservationId",old.get("id")),actor)).getStatusCode().value());
                assertEquals("ZJWB-"+today.getYear()+"-001",BusinessNumberPool.reserve(db,"maintenance","project",1).number());
            });
        }
    }
}
