package top.aameow.erpnext.business;

import java.nio.file.*;
import java.util.*;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.auth.CurrentUser;
import top.aameow.erpnext.files.PrivateFileStorage;
import static org.junit.jupiter.api.Assertions.*;

class CardLifecycleTest {
    // ERP_TEST_PG_PORT selects only a disposable loopback PostgreSQL, never the application datasource.
    @Test @EnabledIfEnvironmentVariable(named="ERP_TEST_PG_PORT", matches="[0-9]+")
    void archiveAndReplace(@TempDir Path files) throws Exception {
        var url="jdbc:postgresql://127.0.0.1:"+System.getenv("ERP_TEST_PG_PORT")+"/postgres";
        try(var ds=new SingleConnectionDataSource(url,System.getProperty("user.name"),"",true)){
            var db=new JdbcTemplate(ds);
            String schema="test_card_"+UUID.randomUUID().toString().replace("-","");
            db.execute("CREATE SCHEMA "+schema);
            try{
                db.execute("SET search_path TO "+schema);
                Path sql=Path.of("../../erp-next/db");
                db.execute(Files.readString(sql.resolve("schema.sql")));
                String upgrade=Files.readString(sql.resolve("upgrade-v2.2.3.sql"));
                db.execute(upgrade);
                db.execute(upgrade);
                db.execute("INSERT INTO erp_identity(username,password_hash,display_name) VALUES('fixture','unused','测试')");
                db.execute("INSERT INTO erp_project(project_no,name,service_type,planned_start,planned_end) VALUES('P','测试','maintenance','2026-01-01','2026-12-31')");
                db.execute("INSERT INTO erp_contract(contract_no,title,service_type) VALUES('A','甲','maintenance'),('B','乙','maintenance')");
                var actor=new TestingAuthenticationToken(new CurrentUser(1,"test","测试",null,"",List.of()),null);
                var docs=new MaintenanceDocumentController(db,new PrivateFileStorage(files.toString()),new MaintenanceCardRenderer());
                var projects=new MaintenanceProjectController(db);
                var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
                tx.executeWithoutResult(status->{
                    try{
                        Map<String,Object> form=new HashMap<>(Map.of("phone","0371-12345678转123","systems","消火栓","contractId",1));
                        assertThrows(ResponseStatusException.class,()->docs.createProjectCard(1,form,actor));
                        db.execute("INSERT INTO erp_contract_project(contract_id,project_id) VALUES(1,1),(2,1)");
                        form.put("contractId",3);
                        assertThrows(ResponseStatusException.class,()->docs.createProjectCard(1,form,actor));
                        form.put("contractId",1);
                        var card=docs.createProjectCard(1,form,actor);
                        assertEquals(1L,card.get("contract_id"));
                        var first=card.get("file_id");
                        docs.status(1,Map.of("printed",true,"sent",true,"fileId",first),actor);
                        assertEquals(1,projects.list("","mailed").size());
                        form.put("fileId",first);
                        form.put("cardId",1);
                        form.put("code","");
                        var pdf=docs.projectPreview(1,form).getBody();
                        try(var doc=Loader.loadPDF(pdf)){
                            assertTrue(new PDFTextStripper().getText(doc).contains(card.get("code").toString()));
                        }
                        var next=docs.updateCard(1,form,actor);
                        assertEquals(card.get("code"),next.get("code"));
                        assertEquals(false,next.get("printed"));
                        assertEquals(false,next.get("sent"));
                        assertEquals(0,projects.list("","mailed").size());
                        assertThrows(ResponseStatusException.class,()->docs.status(1,Map.of("sent",true,"fileId",first),actor));
                        assertTrue(db.queryForObject("SELECT sent AND printed FROM erp_card_registration_history",Boolean.class));
                        var file=new MockMultipartFile("file","test.pdf","application/pdf",pdf);
                        var manual=docs.uploadProjectCard(1,file,2L,null,null,null,"",null,"13800000000",actor);
                        long id=(Long)manual.get("id"),version=(Long)manual.get("file_id");
                        docs.status(id,Map.of("fileId",version,"sent",true),actor);
                        var meta=docs.updateCard(id,Map.of("fileId",version,"phone","0371-12345678","code","M"),actor);
                        assertEquals(true,meta.get("sent"));
                        assertEquals(version,meta.get("file_id"));
                        assertEquals(1,projects.list("","mailed").size());
                        var replacement=docs.uploadProjectCard(1,file,2L,id,version,"","","","13800000000",actor);
                        assertEquals(false,replacement.get("sent"));
                        assertEquals("M",replacement.get("code"));
                        assertEquals(2,((List<?>)docs.projectDocuments(1).get("history")).size());
                        assertEquals(1,((List<?>)docs.documents(1,2).get("history")).size());
                        db.execute("UPDATE erp_project SET planned_end='2027-01-01'");
                        assertEquals(1,projects.list("","not_generated").size());
                    } catch(Exception e){throw new RuntimeException(e);}
                });
            }finally{db.execute("DROP SCHEMA "+schema+" CASCADE");}
        }
    }
}
