package top.aameow.erpnext.business;

import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.auth.CurrentUser;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="ERP_TEST_PG_PORT",matches="[0-9]+")
class ContractNumberingTest {
    private final String schema="numbering_"+UUID.randomUUID().toString().replace("-","");
    private final String prefix="ZJJC-"+Year.now(ZoneId.of("Asia/Shanghai"))+"-";
    private final UsernamePasswordAuthenticationToken auth=new UsernamePasswordAuthenticationToken(
        new CurrentUser(1,"fixture","测试",null,"",List.of()),null,List.of());
    private SingleConnectionDataSource ds;
    private JdbcTemplate db;
    private BusinessController business;
    private ContractNumberController numbers;

    @BeforeEach void setup() throws Exception {
        String url="jdbc:postgresql://127.0.0.1:"+System.getenv("ERP_TEST_PG_PORT")+"/postgres";
        ds=new SingleConnectionDataSource(url,System.getProperty("user.name"),"",true);
        db=new JdbcTemplate(ds);
        db.execute("CREATE SCHEMA "+schema);
        db.execute("SET search_path TO "+schema);
        db.execute(Files.readString(Path.of("../../erp-next/db/schema.sql")));
        db.execute("INSERT INTO erp_identity(username,password_hash,display_name) VALUES('fixture','unused','测试')");
        db.execute("BEGIN");
        business=new BusinessController(db);
        numbers=new ContractNumberController(db);
    }

    @AfterEach void cleanup() {
        try {
            db.execute("ROLLBACK");
            db.execute("DROP SCHEMA IF EXISTS "+schema+" CASCADE");
        } finally { ds.destroy(); }
    }

    private long create(String no) {
        return (Long)business.createContract(Map.of("manualContractNo",no,"serviceType","fire_inspection","title","合同"+no),auth).get("id");
    }

    private BusinessNumberPool.Reservation reserve() {
        return BusinessNumberPool.reserve(db,"fire_inspection","contract",1);
    }

    private void conflict(Runnable action) {
        assertEquals(409,assertThrows(ResponseStatusException.class,action::run).getStatusCode().value());
    }

    @Test void filtersAndLinkedProjects() {
        long id=create("A");
        create("B"); create("C"); create("D");
        db.update("UPDATE erp_contract SET blank_batch=gen_random_uuid() WHERE contract_no='C'");
        db.update("UPDATE erp_contract SET cancelled_at=now() WHERE contract_no='D'");
        db.update("INSERT INTO erp_file_object(storage_key,sha256,byte_size,original_name,uploaded_by) VALUES('test','abc',100,'signed.pdf',1)");
        db.update("INSERT INTO erp_contract_file(contract_id,file_id,file_type,created_by) SELECT id,1,'contract',1 FROM erp_contract WHERE contract_no='B'");
        db.update("INSERT INTO erp_project(project_no,name,contract_id) VALUES('EXTRA','追加',?)",id);
        assertEquals(4,business.contracts("","","","").size());
        Map.of("missing","A","present","B","pending_blank","C","cancelled","D").forEach((filter,no)->{
            var rows=business.contracts("","","",filter);
            assertEquals(1,rows.size());
            assertEquals(no,rows.get(0).get("contract_no"));
            assertEquals(1L,business.contractsPage("","","",filter,1,20).get("total"));
        });
        var row=business.contracts("","","","missing").get(0);
        assertEquals(2,row.get("project_count"));
        assertTrue(row.get("project_nos").toString().endsWith(" / EXTRA"));
        assertEquals(400,assertThrows(ResponseStatusException.class,()->business.contracts("","","","bad")).getStatusCode().value());
    }

    @Test void manualAndRecycled() {
        long id=create(" "+prefix.toLowerCase(Locale.ROOT)+"038 ");
        assertEquals("manual_create",numbers.numberLogs(id).get(0).get("action"));
        assertEquals(38,db.queryForObject("SELECT last_number FROM erp_number_pool WHERE number_format='new'",Integer.class));
        assertEquals(true,BusinessNumberPool.checkAvailability(db,prefix+"038","contract",id).get("available"));
        conflict(()->create(prefix+"038"));
        var next=reserve();
        assertEquals(39,next.sequence());
        conflict(()->create(next.number()));
        assertTrue(BusinessNumberPool.release(db,next.id().toString(),1));
        create(next.number());
        assertEquals(40,reserve().sequence());
    }

    @Test void changeAndSwap() {
        long a=create(prefix+"041"), b=create(prefix+"042");
        conflict(()->numbers.changeNumber(a,Map.of("newContractNo",prefix+"042"),auth));
        numbers.changeNumber(a,Map.of("newContractNo",prefix+"051","reason","修正"),auth);
        assertEquals("change",numbers.numberLogs(a).get(0).get("action"));
        assertEquals(41,reserve().sequence());
        assertEquals(52,reserve().sequence());
        numbers.swapNumber(b,Map.of("targetContractId",a),auth);
        for(long id:List.of(a,b)){
            var detail=business.contract(id);
            assertEquals(prefix+(id==a?"042":"051"),detail.get("contract_no"));
            assertEquals(id,db.queryForObject("SELECT contract_id FROM erp_number_reservation WHERE reservation_no=? AND status='consumed'",Long.class,detail.get("contract_no")));
            assertEquals("swap",numbers.numberLogs(id).get(0).get("action"));
            assertEquals(3-(id==a?0:1),((List<?>)detail.get("numberLogs")).size());
        }
        db.update("UPDATE erp_contract SET cancelled_at=now() WHERE id=?",b);
        conflict(()->numbers.swapNumber(a,Map.of("targetContractId",b),auth));
    }

    @Test void manualProjects() {
        business.createProject(Map.of("name","单项","manualProjectNo","custom/01"),auth);
        conflict(()->business.createProject(Map.of("name","重复","manualProjectNo","CUSTOM/01"),auth));
        business.createProject(Map.of("name","多项","serviceTypes",List.of("fire_inspection","other"),
            "manualProjectNos",Map.of("fire_inspection","ZJXF202605JC071","other","EXTRA")),auth);
        assertEquals(71,db.queryForObject("SELECT last_number FROM erp_number_pool WHERE number_year=2026 AND number_format='legacy'",Integer.class));
        assertEquals("project",BusinessNumberPool.checkAvailability(db,"extra","project",null).get("conflictType"));
    }

    @Test void importedYearAndExpiry() {
        BusinessNumberPool.releaseDeleted(db,"other","ZJXF201912JC007",true,1);
        assertEquals(2019,db.queryForObject("SELECT number_year FROM erp_number_reservation",Integer.class));
        var held=reserve();
        db.update("UPDATE erp_number_reservation SET expires_at=now()-interval '1 second' WHERE reservation_id=?",held.id());
        assertEquals(true,BusinessNumberPool.checkAvailability(db,held.number(),"contract",null).get("available"));
        create(held.number());
        assertEquals(2,reserve().sequence());
    }

    @Test void upgradeTwice() throws Exception {
        db.execute("COMMIT");
        db.execute("DROP TABLE erp_contract_number_log");
        String sql=Files.readString(Path.of("../../erp-next/db/upgrade-contract-numbering.sql"));
        db.execute(sql);
        db.execute(sql);
        assertEquals(1,db.queryForObject("SELECT count(*) FROM pg_indexes WHERE schemaname=current_schema() AND indexname='idx_contract_number_log_contract'",Integer.class));
    }
}
