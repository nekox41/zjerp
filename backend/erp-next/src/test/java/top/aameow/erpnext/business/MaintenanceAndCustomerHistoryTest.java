package top.aameow.erpnext.business;

import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.auth.CurrentUser;
import top.aameow.erpnext.files.PrivateFileStorage;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="ERP_TEST_PG_PORT",matches="[0-9]+")
class MaintenanceAndCustomerHistoryTest {
    private SingleConnectionDataSource ds;
    private JdbcTemplate db;
    private CustomerHistoryController history;
    private MaintenanceProjectController projects;
    private MaintenanceDocumentController docs;
    private final TestingAuthenticationToken actor=new TestingAuthenticationToken(
        new CurrentUser(1,"fixture","测试",null,"",List.of()),null,"customer:read","maintenance:read","repair:read","project:read");

    @BeforeEach void setup(@TempDir Path files) throws Exception {
        String url="jdbc:postgresql://127.0.0.1:"+System.getenv("ERP_TEST_PG_PORT")+"/postgres";
        ds=new SingleConnectionDataSource(url,System.getProperty("user.name"),"",true);
        db=new JdbcTemplate(ds);
        String schema="history_"+UUID.randomUUID().toString().replace("-","");
        db.execute("BEGIN");
        db.execute("CREATE SCHEMA "+schema);
        db.execute("SET LOCAL search_path TO "+schema);
        db.execute(Files.readString(Path.of("../../erp-next/db/schema.sql")));
        db.execute("""
            INSERT INTO erp_identity(username,password_hash,display_name) VALUES('fixture','unused','测试');
            INSERT INTO erp_customer(name) VALUES('甲'),('乙');
            INSERT INTO erp_employee(full_name,employee_type) VALUES('张工','engineer'),('李工','operator');
            INSERT INTO erp_project(project_no,name,service_type,customer_id) VALUES
                ('A','一','maintenance',1),('B','二','maintenance',1),('C','三','maintenance',2);
            INSERT INTO erp_contract(contract_no,title,service_type,customer_id) VALUES
                ('A','甲合同','maintenance',1),('B','乙合同','maintenance',2);
            INSERT INTO erp_contract_project(contract_id,project_id) VALUES(1,1),(1,2);
            """);
        history=new CustomerHistoryController(db);
        projects=new MaintenanceProjectController(db);
        docs=new MaintenanceDocumentController(db,new PrivateFileStorage(files.toString()),new MaintenanceCardRenderer());
    }

    @AfterEach void cleanup(){
        if(ds!=null)try{db.execute("ROLLBACK");}finally{ds.destroy();}
    }

    private void error(int code,Executable action){
        var ex=assertThrows(ResponseStatusException.class,action);
        assertEquals(code,ex.getStatusCode().value(),ex.getReason());
    }

    @Test void historyPermissionsPaginationAndNullableStaff(){
        error(403,()->history.history(999,"contracts",10,0,actor));
        error(404,()->history.history(999,"projects",10,0,actor));
        error(400,()->history.history(1,"projects",201,0,actor));
        error(400,()->history.history(1,"unknown",10,0,actor));
        assertEquals(true,history.history(1,"projects",1,0,actor).get("hasMore"));
        assertEquals(false,history.history(1,"projects",1,1,actor).get("hasMore"));
        db.execute("INSERT INTO erp_maintenance_visit(project_id,contract_id,visit_date,created_by) VALUES(1,2,CURRENT_DATE,1),(3,2,CURRENT_DATE,1)");
        var rows=(List<?>)history.history(1,"maintenance",10,0,actor).get("rows");
        assertEquals(1,rows.size());
        var row=(Map<?,?>)rows.get(0);
        assertNull(row.get("staff_names"));
        assertNull(row.get("contract_no"));
    }

    @Test void repairStaffAndOwnership(){
        var request=new CustomerHistoryController.RepairRequest(1L,"2026-01-01","维修","更换配件",null,List.of(1L,1L));
        error(404,()->history.createRepair(2,request,actor));
        assertEquals(List.of(1L),history.createRepair(1,request,actor).get("employeeIds"));
        error(404,()->history.detail(2,1));
        assertEquals(1,((List<?>)history.history(1,"repairs",10,0,actor).get("rows")).size());
    }

    @Test void projectFieldsAndDates(){
        error(400,()->projects.create(Map.of("name","项目","contractId","abc"),actor));
        error(400,()->projects.update(1,Map.of("customerId",0),actor));
        error(400,()->projects.update(1,Map.of("name","甲".repeat(241)),actor));
        error(400,()->projects.update(1,Map.of("managerEmployeeId",2),actor));
        error(400,()->projects.update(1,Map.of("plannedStart","2026-03-01","plannedEnd","2026-02-01"),actor));
        assertEquals("张工",projects.update(1,Map.of("managerEmployeeId",1),actor).get("manager_name"));
        assertEquals("一",projects.get(1).get("name"));
    }

    @Test void contractRouteRequiresMaintenanceProject(){
        db.execute("UPDATE erp_project SET service_type='fire_inspection' WHERE id=1");
        error(404,()->docs.documents(1,1));
        error(404,()->projects.get(1));
    }

    @Test void sharedAttachmentIsRemovedOnlyAfterLastArchive(){
        db.execute("INSERT INTO erp_file_object(storage_key,sha256,byte_size,original_name) VALUES('fixture',repeat('a',64),1,'a.pdf')");
        db.execute("INSERT INTO erp_maintenance_material(name,file_id,created_by) VALUES('附件',1,1)");
        error(400,()->docs.archiveForProject(1,Map.of("materialId",-1),actor));
        error(404,()->docs.archive(1,2,Map.of("materialId",1),actor));
        var form=Map.<String,Object>of("materialId",1);
        assertEquals(1L,docs.archiveForProject(1,form,actor).get("contract_id"));
        error(409,()->docs.archive(1,1,form,actor));
        docs.archive(2,1,form,actor);
        error(409,()->docs.deleteMaterial(1));
        error(404,()->docs.removeProjectMaterial(2,1));
        docs.removeProjectMaterial(1,1);
        String count="SELECT count(*) FROM erp_contract_file WHERE contract_id=1 AND file_id=1";
        assertEquals(1,db.queryForObject(count,Integer.class));
        docs.removeContractMaterial(2,1,2);
        assertEquals(0,db.queryForObject(count,Integer.class));
    }
}
