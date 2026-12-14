package top.aameow.erpnext.business;

import java.nio.file.*;
import java.time.LocalDate;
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
    void registerAndMail(@TempDir Path files) throws Exception {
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
                    "file:upload","file:read","report:photo:read","report:photo:write");
                var api=new ProjectDeliveryController(db,new PrivateFileStorage(files.toString()));
                var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
                var day=LocalDate.of(2025,1,1);
                var draft=new Entry(null,null,"报告","P",day,null,"张三、李四","","");
                var photo=new MockMultipartFile("report","photo.jpg","image/jpeg",new byte[]{-1,-40,-1,0,1,2,3,4});
                var bad=new MockMultipartFile("signature","test.txt","text/plain",new byte[]{1});
                assertThrows(ResponseStatusException.class,()->api.list(2,user));
                assertThrows(ResponseStatusException.class,()->tx.execute(s->api.save(1,draft,List.of(photo),List.of(bad),user)));
                assertTrue(api.list(1,user).isEmpty());
                assertEquals(0,db.queryForObject("SELECT count(*) FROM erp_file_object",Integer.class));
                try(var paths=Files.list(files)){ assertEquals(0,paths.count()); }
                long id=tx.execute(s->api.save(1,draft,List.of(photo),List.of(photo),user)).get("id");
                var mailed=new Entry(id,1,"报告","P",day,day,"张三、李四","单号","");
                tx.execute(s->api.save(1,mailed,null,null,user));
                assertThrows(ResponseStatusException.class,()->tx.execute(s->api.save(1,mailed,null,null,user)));
                assertThrows(ResponseStatusException.class,()->api.save(1,new Entry(null,null,"报告","P",null,day,"","",""),null,null,user));
                var row=api.list(1,user).get(0);
                assertEquals("张三、李四",row.get("signers"));
                assertEquals(2,((List<?>)row.get("photos")).size());
                assertEquals(List.of("report","signature"),db.queryForList("select kind from erp_project_delivery_photo order by file_id",String.class));
                assertEquals(1L,new BusinessController(db).projects("","","","maintenance").get(0).get("delivery_mailed"));
            } finally {db.execute("DROP SCHEMA "+schema+" CASCADE");}
        }
    }
}