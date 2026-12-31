package top.aameow.erpnext.business;

import java.nio.file.*;
import java.util.*;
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
import top.aameow.erpnext.business.ProjectDeliveryController.Entry;
import static org.junit.jupiter.api.Assertions.*;

class ProjectDeliveryTest {
    @Test @EnabledIfEnvironmentVariable(named="ERP_TEST_PG_PORT", matches="[0-9]+")
    void registerAndEdit(@TempDir Path files) throws Exception {
        String url="jdbc:postgresql://127.0.0.1:"+System.getenv("ERP_TEST_PG_PORT")+"/postgres";
        try(var ds=new SingleConnectionDataSource(url,System.getProperty("user.name"),"",true)){
            var db=new JdbcTemplate(ds);
            String schema="delivery_"+UUID.randomUUID().toString().replace("-","");
            db.execute("CREATE SCHEMA "+schema);
            try {
                db.execute("SET search_path TO "+schema);
                db.execute(Files.readString(Path.of("../../erp-next/db/schema.sql")));
                db.execute(Files.readString(Path.of("../../erp-next/db/upgrade-project-delivery.sql")));
                db.execute("INSERT INTO erp_identity(username,password_hash,display_name) VALUES('fixture','unused','登记人')");
                db.execute("INSERT INTO erp_project(project_no,name,service_type) VALUES('P','测试','fire_inspection'),('M','维保','maintenance')");
                var user=new TestingAuthenticationToken(new CurrentUser(1,"test","测试",null,"",List.of()),null,
                    "partner:read","file:upload","file:read","report:photo:read","report:photo:write");
                var api=new ProjectDeliveryController(db,new PrivateFileStorage(files.toString()));
                var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
                var draft=new Entry(null,null,"报告","P","");
                var photo=new MockMultipartFile("report","photo.jpg","image/jpeg",new byte[]{-1,-40,-1,0,1,2,3,4});
                var bad=new MockMultipartFile("signature","test.txt","text/plain",new byte[]{1});
                assertThrows(ResponseStatusException.class,()->api.list(2,user));
                assertEquals(400,assertThrows(ResponseStatusException.class,()->tx.execute(s->
                    api.save(1,draft,Collections.nCopies(19,photo),List.of(photo),List.of(photo),user))).getStatusCode().value());
                assertEquals(400,assertThrows(ResponseStatusException.class,()->tx.execute(s->
                    api.save(1,draft,List.of(bad),null,null,user))).getStatusCode().value());
                assertThrows(ResponseStatusException.class,()->tx.execute(s->api.save(1,draft,List.of(photo),List.of(bad),user)));
                assertTrue(api.list(1,user).isEmpty());
                assertEquals("planned",db.queryForObject("SELECT status FROM erp_project WHERE id=1",String.class));
                var business=new BusinessController(db);
                db.execute("INSERT INTO erp_partner(name) VALUES('中间人')");
                assertThrows(ResponseStatusException.class,()->tx.execute(s->business.updateProject(1,Map.of("areaSqm","-1"),user)));
                var project=tx.execute(s->business.updateProject(1,Map.of("areaSqm","123.45","partnerId","1"),user));
                assertEquals("123.45",project.get("area_sqm").toString());
                assertEquals(1L,project.get("partner_id"));
                assertEquals(1,business.projects("","","","maintenance","unregistered","1",user).size());
                assertEquals(0,db.queryForObject("SELECT count(*) FROM erp_file_object",Integer.class));
                try(var paths=Files.list(files)){ assertEquals(0,paths.count()); }
                long id=tx.execute(s->api.save(1,draft,List.of(photo),List.of(photo),user)).get("id");
                assertEquals("completed",db.queryForObject("SELECT status FROM erp_project WHERE id=1",String.class));
                assertEquals(100,db.queryForObject("SELECT progress FROM erp_project WHERE id=1",Integer.class));
                assertEquals("planned",db.queryForObject("SELECT status FROM erp_project WHERE id=2",String.class));
                assertEquals(db.queryForObject("SELECT (CURRENT_TIMESTAMP AT TIME ZONE 'Asia/Shanghai')::date",java.sql.Date.class),api.list(1,user).get(0).get("registered_on"));
                db.update("UPDATE erp_project_delivery SET registered_on='2025-01-01' WHERE id=?",id);
                var edited=new Entry(id,1,"报告","P","补充");
                tx.execute(s->api.save(1,edited,null,null,user));
                assertThrows(ResponseStatusException.class,()->tx.execute(s->api.save(1,edited,null,null,user)));
                var row=api.list(1,user).get(0);
                assertEquals("2025-01-01",row.get("registered_on").toString());
                assertEquals(2,((List<?>)row.get("photos")).size());
                db.execute("""
                    ALTER TABLE erp_project_delivery_photo DROP CONSTRAINT erp_project_delivery_photo_pkey,
                      DROP CONSTRAINT ck_project_delivery_photo_kind;
                    DROP INDEX idx_project_delivery_photo_file;
                    ALTER TABLE erp_project_delivery_photo ADD CONSTRAINT legacy_file_pk PRIMARY KEY(file_id),
                      ADD CHECK(kind IN ('report','signature'));
                    """);
                String v2=Files.readString(Path.of("../../erp-next/db/upgrade-project-delivery-v2.sql"));
                db.execute(v2);
                db.execute(v2);
                assertEquals("PRIMARY KEY (delivery_id, file_id)",db.queryForObject("""
                    SELECT pg_get_constraintdef(oid) FROM pg_constraint
                    WHERE conrelid='erp_project_delivery_photo'::regclass AND contype='p'
                    """,String.class));
                assertTrue(db.queryForObject("SELECT to_regclass('idx_project_delivery_photo_file') IS NOT NULL",Boolean.class));
                assertEquals(List.of("report","signature"),db.queryForList("select kind from erp_project_delivery_photo order by file_id",String.class));
                tx.executeWithoutResult(s->api.save(1,new Entry(id,2,"报告","P",""),Collections.nCopies(20,photo),null,null,user));
                assertEquals(20,db.queryForObject("SELECT count(*) FROM erp_project_delivery_photo WHERE kind='delivery'",Integer.class));
                assertEquals(1L,business.projects("","completed","","maintenance","registered","1",user).get(0).get("delivery_count"));
                assertTrue(business.projects("","","","maintenance","unregistered","1",user).isEmpty());
                assertTrue(business.projects("","","","maintenance","registered","none",user).isEmpty());
                tx.execute(s->business.updateProject(1,Map.of("partnerId","","areaSqm",""),user));
                assertNull(business.projects("","","","maintenance","registered","none",user).get(0).get("area_sqm"));
                db.execute("ALTER TABLE erp_project DROP COLUMN partner_id, DROP COLUMN area_sqm");
                db.execute("UPDATE erp_project SET status='planned',progress=0 WHERE id=1");
                String upgrade=Files.readString(Path.of("../../erp-next/db/upgrade-technical-projects.sql"));
                db.execute(upgrade);
                assertEquals("completed",db.queryForObject("SELECT status FROM erp_project WHERE id=1",String.class));
                db.execute("UPDATE erp_project SET status='in_progress' WHERE id=1");
                db.execute(upgrade);
                assertEquals("in_progress",db.queryForObject("SELECT status FROM erp_project WHERE id=1",String.class));
            } finally {db.execute("DROP SCHEMA "+schema+" CASCADE");}
        }
    }
}
