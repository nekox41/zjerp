package top.aameow.erpnext.business;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import static org.junit.jupiter.api.Assertions.*;
import org.springframework.web.server.ResponseStatusException;

class ContractRemovalTest {
    @Test @EnabledIfEnvironmentVariable(named="ERP_TEST_PG_PORT", matches="[0-9]+")
    void requiresTwoStagesAndRecyclesOnlyDeletedNumbers() throws Exception {
        String url="jdbc:postgresql://127.0.0.1:"+System.getenv("ERP_TEST_PG_PORT")+"/postgres";
        try(var ds=new SingleConnectionDataSource(url,System.getProperty("user.name"),"",true)){
            var db=new JdbcTemplate(ds);
            db.execute("BEGIN");
            try {
                db.execute("CREATE SCHEMA removal_test");
                db.execute("SET LOCAL search_path TO removal_test");
                db.execute(Files.readString(Path.of("../../erp-next/db/schema.sql")));
                db.execute("INSERT INTO erp_identity(username,password_hash,display_name) VALUES('fixture','unused','测试')");
                db.execute(Files.readString(Path.of("../../erp-next/db/upgrade-blank-maintenance.sql")));
                db.execute("INSERT INTO erp_partner(name) VALUES('张功品')");
                db.execute("INSERT INTO erp_employee(full_name,employee_type,certificate_no) VALUES('甲','engineer','00123'),('乙','engineer','00987')");
                var user=new top.aameow.erpnext.auth.CurrentUser(1,"fixture","测试",null,"",List.of());
                var auth=new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(user,null,
                    List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("file:upload")));
                var controller=new BlankMaintenanceController(db);
                db.execute(Files.readString(Path.of("../../erp-next/db/upgrade-contract-cancellation.sql")));
                var batch=controller.create(new BlankMaintenanceController.Batch(1,1,1,2),auth);
                String first=db.queryForObject("SELECT contract_no FROM erp_contract",String.class);
                var removal=new ContractRemovalController(db);
                var business=new BusinessController(db);
                assertThrows(ResponseStatusException.class,()->removal.delete(1,auth));
                db.execute("INSERT INTO erp_file_object(storage_key,sha256,byte_size,original_name,uploaded_by) VALUES('test','abc',100,'signed.pdf',1)");
                db.execute("INSERT INTO erp_contract_file(contract_id,file_id,file_type,created_by) VALUES(1,1,'contract',1)");
                removal.cancel(1);
                assertEquals(1,db.queryForObject("SELECT count(*) FROM erp_contract_file",Integer.class));
                assertThrows(ResponseStatusException.class,()->controller.download((java.util.UUID)batch.get("batch")));
                assertThrows(ResponseStatusException.class,()->business.updateContract(1,java.util.Map.of("title","误改"),auth));
                assertThrows(ResponseStatusException.class,()->business.ensureContractProjects(1,auth));
                assertNotEquals(first,BusinessNumberPool.reserve(db,"maintenance","contract",1).number());
                removal.delete(1,auth);
                assertEquals(0,db.queryForObject("SELECT count(*) FROM erp_contract_file",Integer.class));
                assertEquals(1,db.queryForObject("SELECT count(*) FROM erp_file_object",Integer.class));
                var reservation=BusinessNumberPool.reserve(db,"maintenance","contract",1);
                assertEquals(first,reservation.number());
                db.update("INSERT INTO erp_contract(contract_no,title,service_type,status) VALUES(?,'维保测试','maintenance','active')",first);
                db.update("INSERT INTO erp_contract_service(contract_id,service_type) VALUES(2,'maintenance')");
                long project=ContractProjectCreation.createForContract(db,2,1).get(0);
                BusinessNumberPool.consume(db,reservation.id().toString(),1,2L,project);
                assertThrows(ResponseStatusException.class,()->removal.cancel(2));
                assertThrows(ResponseStatusException.class,()->removal.delete(2,auth));
                db.execute("INSERT INTO erp_contract(contract_no,title) VALUES('C3','共享')");
                db.update("INSERT INTO erp_contract_project(contract_id,project_id,relation_type) VALUES(3,?,'service')",project);
                assertThrows(ResponseStatusException.class,()->removal.deleteProject(2,project,auth));
                db.execute("DELETE FROM erp_contract_project WHERE contract_id=3");
                removal.deleteProject(2,project,auth);
                assertEquals("consumed",db.queryForObject("SELECT status FROM erp_number_reservation WHERE reservation_id=?",String.class,reservation.id()));
                assertEquals(0,db.queryForObject("SELECT count(*) FROM erp_project",Integer.class));
                removal.cancel(2);
                removal.delete(2,auth);
                assertEquals(first,BusinessNumberPool.reserve(db,"maintenance","contract",1).number());
                assertEquals("C3",db.queryForObject("SELECT contract_no FROM erp_contract",String.class));
                String imported="ZJJC-"+java.time.Year.now(java.time.ZoneId.of("Asia/Shanghai"))+"-023";
                db.update("INSERT INTO erp_contract(contract_no,title,service_type) VALUES(?,'导入合同','fire_inspection')",imported);
                removal.cancel(4);
                removal.delete(4,auth);
                assertEquals(imported,BusinessNumberPool.reserve(db,"fire_inspection","contract",1).number());
            } finally {db.execute("ROLLBACK");}
        }
    }
}
