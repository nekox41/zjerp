package top.aameow.erpnext.business;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.files.PrivateFileStorage;
import java.nio.file.*;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class EmployeeArchiveDeleteTest {
    @Test @EnabledIfEnvironmentVariable(named="ERP_TEST_PG_PORT",matches="[0-9]+")
    void onlyDeletesUnlinkedArchiveAndCleansFilesAfterCommit(@TempDir Path root) throws Exception {
        String url="jdbc:postgresql://127.0.0.1:"+System.getenv("ERP_TEST_PG_PORT")+"/postgres";
        try(var source=new SingleConnectionDataSource(url,System.getProperty("user.name"),"",true)){
            var db=new JdbcTemplate(source);
            var tx=new TransactionTemplate(new DataSourceTransactionManager(source));
            var controller=new EmployeeArchiveController(db,new PrivateFileStorage(root.toString()),null);
            db.execute("CREATE TEMP TABLE erp_employee(id bigint primary key,full_name text)");
            db.execute("INSERT INTO erp_employee VALUES(1,'同名'),(2,'同名')");
            db.execute("CREATE TEMP TABLE erp_employee_document(employee_id bigint,storage_key text)");
            for(String table:"customer contract project_issue".split(" "))
                db.execute("CREATE TEMP TABLE erp_"+table+"(owner_employee_id bigint)");
            for(String table:"project_member service_visit_staff maintenance_visit_staff repair_staff maintenance_material".split(" "))
                db.execute("CREATE TEMP TABLE erp_"+table+"(employee_id bigint)");
            db.execute("CREATE TEMP TABLE erp_service_work_package(assignee_employee_id bigint)");
            db.execute("CREATE TEMP TABLE erp_project(manager_employee_id bigint,technical_lead_employee_id bigint REFERENCES erp_employee ON DELETE SET NULL)");
            db.execute("INSERT INTO erp_project VALUES(null,2)");
            String key=UUID.randomUUID().toString();
            Path file=Files.createFile(root.resolve(key));
            db.update("INSERT INTO erp_employee_document VALUES(1,?)",key);
            var conflict=assertThrows(ResponseStatusException.class,()->tx.execute(s->controller.delete(2)));
            assertEquals(409,conflict.getStatusCode().value());
            tx.executeWithoutResult(s->{controller.delete(1);s.setRollbackOnly();});
            assertTrue(Files.exists(file));
            tx.executeWithoutResult(s->controller.delete(1));
            assertFalse(Files.exists(file));
            assertEquals(2L,db.queryForObject("SELECT id FROM erp_employee",Long.class));
            assertEquals(2L,db.queryForObject("SELECT technical_lead_employee_id FROM erp_project",Long.class));
            assertEquals(404,assertThrows(ResponseStatusException.class,()->tx.execute(s->controller.delete(1))).getStatusCode().value());
        }
    }
}
