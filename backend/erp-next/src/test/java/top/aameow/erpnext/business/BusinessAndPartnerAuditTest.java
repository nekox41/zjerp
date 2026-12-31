package top.aameow.erpnext.business;

import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.function.Executable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.auth.CurrentUser;
import static org.junit.jupiter.api.Assertions.*;

class BusinessAndPartnerAuditTest {
    private final UsernamePasswordAuthenticationToken user=new UsernamePasswordAuthenticationToken(
        new CurrentUser(1,"fixture","测试",null,"",List.of()),null,List.of());
    private final BusinessController business=new BusinessController(null);
    private final PartnerMaintenanceController partners=new PartnerMaintenanceController(null);

    private void status(int code,Executable action){
        assertEquals(code,assertThrows(ResponseStatusException.class,action).getStatusCode().value());
    }

    @Test void uploadAndPartnerPermissionsPrecedeQueries(){
        status(403,()->business.createContract(Map.of("fileIds",List.of(3)),user));
        status(403,()->business.updateContract(1,Map.of("fileId",3),user));
        status(403,()->business.createContract(Map.of("partnerId",3),user));
        status(403,()->partners.addContractFile(1,Map.of("fileId",3),user));
        status(403,()->partners.renewMaintenance(1,Map.of("fileIds",List.of(3)),user));
    }

    @Test void invalidIdsDoNotReachJdbc(){
        for(Object raw:List.of("1,2",List.of(0),List.of(-1),List.of("9223372036854775808"),Arrays.asList(1,null))){
            status(400,()->business.createContract(Map.of("existingProjectIds",raw),user));
            status(400,()->partners.addMaintenanceVisit(1,Map.of("employeeIds",raw,"visitDate","2024-01-01"),user));
            status(400,()->business.updateContract(1,Map.of("fileIds",raw),user));
        }
    }

    @Test void invalidAmountsAndShares(){
        for(String value:List.of("-1","1e2147483647","abc","0.001","10000000000000000")){
            status(400,()->partners.renewMaintenance(1,Map.of("amount",value),user));
            status(400,()->partners.linkPartner(1,Map.of("partnerId",1,"sharePercent",value),user));
        }
        status(400,()->partners.linkPartner(1,Map.of("partnerId",1,"sharePercent","100.01"),user));
    }

    @Test void invalidTextAndDates(){
        for(String name:List.of("\u3000","a\0b","\0abc"))
            status(400,()->partners.createPartner(Map.of("name",name)));
        status(400,()->business.customers("a\0",""));
        status(400,()->business.contracts("","\0",""));
        status(400,()->ContractProjectCreation.requireType(null));
        for(String date:List.of("2025-02-29","0000-01-01","+10000-01-01"))
            status(400,()->partners.addMaintenanceVisit(1,Map.of("visitDate",date),user));
    }

    @Nested @EnabledIfEnvironmentVariable(named="ERP_TEST_PG_PORT",matches="[0-9]+")
    class Postgres {
        SingleConnectionDataSource source;
        JdbcTemplate db;
        PartnerMaintenanceController controller;
        @BeforeEach void open(){
            source=new SingleConnectionDataSource("jdbc:postgresql://127.0.0.1:"+System.getenv("ERP_TEST_PG_PORT")+
                "/postgres",System.getProperty("user.name"),"",true);
            db=new JdbcTemplate(source);
            controller=new PartnerMaintenanceController(db);
            db.execute("CREATE TEMP TABLE erp_project(id bigint,service_type text,customer_id bigint,contract_id bigint)");
            db.execute("INSERT INTO erp_project VALUES(1,'maintenance',8,null),(2,'other',9,null)");
        }
        @AfterEach void close(){source.close();}

        @Test void literalSearchAndPageLimits(){
            db.execute("CREATE TEMP TABLE erp_partner(id bigint,name text,contact text,region text)");
            db.execute("CREATE TEMP TABLE erp_contract_partner(partner_id bigint)");
            db.update("INSERT INTO erp_partner VALUES(1,?,null,null),(2,'abc',null,null)","a%_\\b");
            for(String q:List.of("%","_","\\","\u3000%_\\\u3000","#1")){
                var page=controller.partnersPage(q,Integer.MAX_VALUE,1);
                assertEquals(1L,page.get("total"));
                assertEquals(1L,page.get("page"));
                assertEquals(1L,controller.partners(q).get(0).get("id"));
            }
            assertEquals(2L,controller.partnersPage("\u3000",1,100).get("total"));
            status(400,()->controller.partnersPage("",1,101));
            status(400,()->controller.partnersPage("",0,1));
        }

        @Test void milestoneDateAndSortAreTyped(){
            db.execute("CREATE TEMP TABLE erp_project_milestone(id bigserial,project_id bigint,title text,description text,due_on date,sort_order int)");
            var api=new BusinessController(db);
            api.addMilestone(1,Map.of("title","验收","dueOn","2024-02-29"),user);
            var row=api.updateMilestone(1,Map.of("dueOn","2024-03-01","sortOrder","5"),user);
            assertEquals("2024-03-01",row.get("due_on").toString());
            assertEquals(5,row.get("sort_order"));
            status(400,()->api.updateMilestone(1,Map.of("dueOn","2024-02-30"),user));
            status(400,()->api.updateMilestone(1,Map.of("sortOrder","2147483648"),user));
        }

        @Test void visitsDeduplicateStaffAndRollbackOnMissingEmployee(){
            db.execute("CREATE TEMP TABLE erp_employee(id bigint)");
            db.execute("INSERT INTO erp_employee VALUES(1)");
            db.execute("CREATE TEMP TABLE erp_maintenance_visit(id bigserial,project_id bigint,contract_id bigint,visit_date date,notes text,created_by bigint)");
            db.execute("CREATE TEMP TABLE erp_maintenance_visit_staff(visit_id bigint,employee_id bigint,PRIMARY KEY(visit_id,employee_id))");
            var tx=new TransactionTemplate(new DataSourceTransactionManager(source));
            var visit=tx.execute(s->controller.addMaintenanceVisit(1,Map.of("visitDate","2024-02-29","employeeIds",List.of(1,"1")),user));
            assertEquals("2024-02-29",visit.get("visit_date").toString());
            status(404,()->tx.execute(s->controller.addMaintenanceVisit(1,Map.of("visitDate","2024-03-01","employeeIds",List.of(1,2)),user)));
            status(404,()->controller.addMaintenanceVisit(2,Map.of("visitDate","2024-03-01"),user));
            assertEquals(1,db.queryForObject("SELECT count(*) FROM erp_maintenance_visit",Integer.class));
            assertEquals(1,db.queryForObject("SELECT count(*) FROM erp_maintenance_visit_staff",Integer.class));
        }

        @Test void foreignCustomerAndUnlinkedContractAreRejected(){
            db.execute("CREATE TEMP TABLE erp_contract(id bigint,customer_id bigint,service_type text,cancelled_at timestamp,blank_batch text,blank_returned_at timestamp)");
            db.execute("INSERT INTO erp_contract VALUES(1,9,'maintenance',null,null,null)");
            db.execute("CREATE TEMP TABLE erp_contract_project(contract_id bigint,project_id bigint)");
            db.execute("CREATE TEMP TABLE erp_contract_service(contract_id bigint,service_type text)");
            status(400,()->controller.linkProject(1,Map.of("projectId",1),user));
            status(404,()->controller.addMaintenanceVisit(1,Map.of("visitDate","2024-01-01","contractId",1),user));
        }
    }
}
