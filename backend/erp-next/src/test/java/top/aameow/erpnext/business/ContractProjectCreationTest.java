package top.aameow.erpnext.business;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ContractProjectCreationTest {
    @Test @EnabledIfEnvironmentVariable(named="ERP_TEST_PG_PORT", matches="[0-9]+")
    void usesContractTitleWithoutServiceSuffix() throws Exception {
        String url="jdbc:postgresql://127.0.0.1:"+System.getenv("ERP_TEST_PG_PORT")+"/postgres";
        try(var ds=new SingleConnectionDataSource(url,System.getProperty("user.name"),"",true)){
            var db=new JdbcTemplate(ds);
            db.execute("BEGIN");
            try {
                db.execute("CREATE SCHEMA naming_test");
                db.execute("SET LOCAL search_path TO naming_test");
                db.execute(Files.readString(Path.of("../../erp-next/db/schema.sql")));
                db.execute("INSERT INTO erp_identity(username,password_hash,display_name) VALUES('fixture','unused','测试')");
                db.execute("INSERT INTO erp_contract(contract_no,title,service_type) VALUES('C1','酒店（东区）','comprehensive')");
                db.execute("INSERT INTO erp_contract_service(contract_id,service_type) VALUES(1,'maintenance'),(1,'fire_inspection')");
                assertEquals(2,ContractProjectCreation.createForContract(db,1,1).size());
                ContractProjectCreation.createForContract(db,1,1);
                assertEquals(List.of("酒店（东区）","酒店（东区）"),db.queryForList("SELECT name FROM erp_project",String.class));
            } finally {db.execute("ROLLBACK");}
        }
    }
}
