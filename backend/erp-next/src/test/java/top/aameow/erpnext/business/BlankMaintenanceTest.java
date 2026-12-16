package top.aameow.erpnext.business;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import static org.junit.jupiter.api.Assertions.assertEquals;

class BlankMaintenanceTest {
    @Test @EnabledIfEnvironmentVariable(named="ERP_TEST_PG_PORT", matches="[0-9]+")
    void returnsOnlySeventhContract() throws Exception {
        String url="jdbc:postgresql://127.0.0.1:"+System.getenv("ERP_TEST_PG_PORT")+"/postgres";
        try(var ds=new SingleConnectionDataSource(url,System.getProperty("user.name"),"",true)){
            var db=new JdbcTemplate(ds);
            db.execute("BEGIN");
            try {
                db.execute("CREATE SCHEMA blank_test");
                db.execute("SET LOCAL search_path TO blank_test");
                db.execute(Files.readString(Path.of("../../erp-next/db/schema.sql")));
                db.execute("INSERT INTO erp_identity(username,password_hash,display_name) VALUES('fixture','unused','测试')");
                db.execute(Files.readString(Path.of("../../erp-next/db/upgrade-blank-maintenance.sql")));
                db.execute("INSERT INTO erp_partner(name) VALUES('张功品')");
                db.execute("INSERT INTO erp_employee(full_name,employee_type,certificate_no) VALUES('甲','engineer','00123'),('乙','engineer','00987')");
                var user=new top.aameow.erpnext.auth.CurrentUser(1,"fixture","测试",null,"",List.of());
                var auth=new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(user,null,
                    List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("file:upload")));
                var controller=new BlankMaintenanceController(db);
                var result=controller.create(new BlankMaintenanceController.Batch(10,1,1,2),auth);
                var batch=(java.util.UUID)result.get("batch");
                assertEquals(10,db.queryForObject("SELECT count(distinct contract_no) FROM erp_contract",Integer.class));
                assertEquals(0,db.queryForObject("SELECT count(*) FROM erp_project",Integer.class));
                var row=db.queryForMap("SELECT * FROM erp_contract WHERE id=7");
                try(var doc=new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(BlankMaintenanceController.render(row)))){
                    while(!doc.getNextEntry().getName().equals("word/document.xml")){}
                    String xml=new String(doc.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
                    for(String value:List.of(row.get("contract_no").toString(),"00123","00987"))assertEquals(true,xml.contains(value));
                    assertEquals(false,xml.contains("{{"));
                }
                db.execute("INSERT INTO erp_customer(name) VALUES('妇幼保健院')");
                db.execute("INSERT INTO erp_file_object(storage_key,sha256,byte_size,original_name,uploaded_by) VALUES('test','abc',100,'signed.pdf',1)");
                var business=new BusinessController(db);
                business.updateContract(7,java.util.Map.of("title","妇幼保健院维护保养","customerId","1","amount","100.00","returnBlank",true,"fileIds",List.of(1)),auth);
                assertEquals(1,db.queryForObject("SELECT count(*) FROM erp_contract_file WHERE contract_id=7 AND file_id=1",Integer.class));
                assertEquals(10,db.queryForObject("SELECT count(*) FROM erp_contract_partner WHERE partner_id=1",Integer.class));
                assertEquals(row.get("contract_no"),db.queryForObject("SELECT contract_no FROM erp_contract WHERE id=7",String.class));
                assertEquals(1,db.queryForObject("SELECT count(*) FROM erp_project WHERE contract_id=7 AND manager_employee_id=1 AND technical_lead_employee_id=2",Integer.class));
                try(var zip=new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(controller.download(batch)))){
                    int count=0;
                    for(var entry=zip.getNextEntry();entry!=null;entry=zip.getNextEntry()){
                        assertEquals(false,entry.getName().equals(row.get("contract_no")+".docx"));
                        count++;
                    }
                    assertEquals(9,count);
                }
            } finally {db.execute("ROLLBACK");}
        }
    }
}
