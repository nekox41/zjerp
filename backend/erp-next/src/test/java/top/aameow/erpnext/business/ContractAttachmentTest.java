package top.aameow.erpnext.business;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class ContractAttachmentTest {
    @Test @EnabledIfEnvironmentVariable(named="ERP_TEST_PG_PORT", matches="[0-9]+")
    void onlyContractAttachmentsCanBeListedAndRemoved() {
        String url="jdbc:postgresql://127.0.0.1:"+System.getenv("ERP_TEST_PG_PORT")+"/postgres";
        try(var source=new SingleConnectionDataSource(url,System.getProperty("user.name"),"",true)){
            var db=new JdbcTemplate(source);
            db.execute("CREATE TEMP TABLE erp_contract(id int,cancelled_at timestamptz)");
            db.execute("INSERT INTO erp_contract VALUES(10,null),(11,now())");
            db.execute("CREATE TEMP TABLE erp_contract_file(id int,contract_id int,file_type text,title text)");
            db.execute("""
                INSERT INTO erp_contract_file VALUES
                (1,10,'contract',null),(2,10,'other','补充协议'),
                (3,10,'maintenance_card',null),(4,10,'project_material',null),
                (5,10,'other','旧版维保卡 0013498 附件 · attachment.pdf'),(6,11,'contract',null)
                """);
            var controller=new PartnerMaintenanceController(db);
            String visible="SELECT count(*) FROM erp_contract_file cf WHERE contract_id=10 AND "+
                BusinessController.CONTRACT_ATTACHMENT;
            assertEquals(2,db.queryForObject(visible,Integer.class));
            for(long id:new long[]{3,4,5,6})
                assertThrows(ResponseStatusException.class,()->controller.removeContractFile(10,id));
            assertThrows(ResponseStatusException.class,()->controller.removeContractFile(11,6));
            controller.removeContractFile(10,1);
            assertEquals(1,db.queryForObject(visible,Integer.class));
            assertEquals(5,db.queryForObject("SELECT count(*) FROM erp_contract_file",Integer.class));
        }
    }
}
