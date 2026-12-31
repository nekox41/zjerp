package top.aameow.erpnext.business;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.function.Executable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.auth.CurrentUser;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="ERP_TEST_PG_PORT",matches="[0-9]+")
class ServiceWorkflowAndReportTest {
    private final String schema="workflow_"+UUID.randomUUID().toString().replace("-","");
    private SingleConnectionDataSource ds;
    private JdbcTemplate db;
    private TransactionTemplate tx;
    private ServiceDeliveryController delivery;
    private ServiceWorkflowController workflow;
    private ServiceReportController reports;
    private final TestingAuthenticationToken author=user(1), reviewer=user(2), issuer=user(3);

    private static TestingAuthenticationToken user(long id){
        return new TestingAuthenticationToken(new CurrentUser(id,"test","测试",null,"",List.of()),null,"report:read");
    }

    @BeforeEach void setup() throws Exception {
        String url="jdbc:postgresql://127.0.0.1:"+System.getenv("ERP_TEST_PG_PORT")+"/postgres";
        ds=new SingleConnectionDataSource(url,System.getProperty("user.name"),"",true);
        db=new JdbcTemplate(ds);
        tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        db.execute("CREATE SCHEMA "+schema);
        db.execute("SET search_path TO "+schema);
        db.execute(Files.readString(Path.of("../../erp-next/db/schema.sql")));
        db.execute("INSERT INTO erp_identity(username,password_hash,display_name) VALUES('a','x','编制'),('b','x','审核'),('c','x','签发')");
        db.execute("INSERT INTO erp_project(project_no,name,service_type) VALUES('P','测试','fire_inspection')");
        db.execute("INSERT INTO erp_employee(full_name,employee_type) VALUES('员工','operator')");
        delivery=new ServiceDeliveryController(db);
        workflow=new ServiceWorkflowController(db,new ObjectMapper(),null,null,null);
        reports=new ServiceReportController(db,new ObjectMapper());
        tx.execute(s->delivery.createWorkPackage(1,Map.of("packageNo","W","title","检测","plannedStart","2026-01-01"),author));
    }

    @AfterEach void cleanup(){
        if(ds!=null)try{db.execute("DROP SCHEMA IF EXISTS "+schema+" CASCADE");}finally{ds.close();}
    }

    private void fails(int status,Executable action){
        var error=assertThrows(ResponseStatusException.class,action);
        assertEquals(status,error.getStatusCode().value());
        assertTrue(error.getReason().matches(".*[一-龥].*"));
    }

    @Test void visitsAndRollback(){
        var body=new HashMap<String,Object>();
        body.put("title","到场");
        body.put("visitDate","2026-02-30");
        body.put("staff",List.of(Map.of("employeeId",1)));
        fails(400,()->tx.execute(s->workflow.createVisit(1,body,author)));
        body.put("visitDate","2026-02-28");
        body.put("staff",List.of(Map.of("employeeId",1),Map.of()));
        fails(400,()->tx.execute(s->workflow.createVisit(1,body,author)));
        assertTrue(workflow.visits(1).isEmpty());
        body.put("staff",List.of(Map.of("employeeId",1)));
        var visit=tx.execute(s->workflow.createVisit(1,body,author));
        assertEquals(1L,workflow.visits(1).get(0).get("staff_count"));
        body.put("visitId",visit.get("id"));
        var batch=tx.execute(s->workflow.createBatch(1,body,author));
        assertEquals("collecting",batch.get("status"));
        fails(400,()->workflow.addPhoto(1,Map.of("fileId","bad"),author));
        db.execute("INSERT INTO erp_file_object(storage_key,sha256,byte_size,original_name,uploaded_by) VALUES('p',repeat('a',64),1,'photo',1)");
        fails(403,()->workflow.addPhoto(1,Map.of("fileId",1),reviewer));
        fails(400,()->workflow.addPhoto(1,Map.of("fileId",1),author));
    }

    @Test void issueAndPackageValidation(){
        fails(400,()->delivery.updateWorkPackage(1,Map.of("progress","abc"),author));
        fails(404,()->delivery.updateWorkPackage(1,Map.of("assigneeEmployeeId",99),author));
        delivery.createIssue(1,Map.of("title","整改","dueOn","2026-05-01"),author);
        fails(400,()->delivery.updateIssue(1,Map.of("severity","unknown"),author));
        fails(400,()->delivery.updateIssue(1,Map.of("ownerEmployeeId","bad"),author));
        delivery.updateIssue(1,Map.of("status","closed","resolution","已处理"),author);
        fails(400,()->delivery.updateIssue(1,Map.of("resolution"," "),author));
        assertEquals("已处理",delivery.issues(1).get(0).get("resolution"));
    }

    @Test void deliveryTransitions(){
        var content=Map.of("summary","检测","conclusion","合格");
        tx.execute(s->reports.create(1,Map.of("title","报告","reportNo","A","content",content),author));
        db.execute("INSERT INTO erp_file_object(storage_key,sha256,byte_size,original_name,uploaded_by) VALUES('doc',repeat('a',64),1,'report.docx',1)");
        db.execute("INSERT INTO erp_service_report_artifact(report_id,version_no,file_id,sha256,created_by) VALUES(1,1,1,repeat('a',64),1)");
        tx.execute(s->reports.submit(1,null,author));
        tx.execute(s->reports.startReview(1,null,reviewer));
        tx.execute(s->reports.approve(1,null,reviewer));
        tx.execute(s->reports.issue(1,null,issuer));
        tx.execute(s->workflow.createDelivery(1,Map.of("recipientName","收件人","recipientAddress","地址"),author));
        fails(409,()->workflow.updateDelivery(1,Map.of("status","delivered"),author));
        tx.execute(s->workflow.updateDelivery(1,Map.of("status","dispatched"),author));
        tx.execute(s->workflow.updateDelivery(1,Map.of("status","delivered"),author));
        fails(409,()->workflow.updateDelivery(1,Map.of("status","cancelled"),author));
        var item=workflow.deliveries(1).get(0);
        assertEquals("delivered",item.get("status"));
        assertEquals(3,((List<?>)item.get("events")).size());
    }

    @Test void reportReviewAndIssue(){
        fails(400,()->reports.create(1,Map.of("title","报告","reportNo","A","content","bad"),author));
        fails(403,()->reports.create(1,Map.of("title","报告","reportNo","A","reportType","inspection","inspectionProfileVersionNo",1),author));
        tx.execute(s->reports.create(1,Map.of("title","报告","reportNo","A"),author));
        fails(400,()->reports.attach(1,Map.of("fileId","bad"),author));
        fails(400,()->reports.submit(1,null,author));
        var update=Map.<String,Object>of("expectedVersionNo",1,"content",Map.of("summary","检测","conclusion","合格"));
        tx.execute(s->reports.update(1,update,author));
        fails(409,()->reports.update(1,update,author));
        tx.execute(s->reports.submit(1,null,author));
        fails(403,()->reports.startReview(1,null,author));
        fails(409,()->reports.issue(1,null,issuer));
        tx.execute(s->reports.startReview(1,null,reviewer));
        fails(403,()->reports.approve(1,null,issuer));
        tx.execute(s->reports.approve(1,null,reviewer));
        fails(403,()->reports.issue(1,null,reviewer));
        tx.execute(s->reports.issue(1,null,issuer));
        assertEquals("issued",reports.get(1).get("status"));
        fails(400,()->workflow.createDelivery(1,Map.of("versionNo","bad"),author));
        fails(409,()->workflow.createDelivery(1,Map.of(),author));
    }
}
