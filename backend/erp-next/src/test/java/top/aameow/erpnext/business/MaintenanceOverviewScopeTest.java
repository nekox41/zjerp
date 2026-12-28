package top.aameow.erpnext.business;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

class MaintenanceOverviewScopeTest {
 @Test @EnabledIfEnvironmentVariable(named="ERP_TEST_PG_PORT",matches="[0-9]+")
 void eachDrilldownMatchesTheSameDateAndCurrentCardInTheOverview() throws Exception {
  String url="jdbc:postgresql://127.0.0.1:"+System.getenv("ERP_TEST_PG_PORT")+"/postgres";
  try(var ds=new SingleConnectionDataSource(url,System.getProperty("user.name"),"",true)){
   var db=new JdbcTemplate(ds);String schema="overview_"+UUID.randomUUID().toString().replace("-","");
   db.execute("CREATE SCHEMA "+schema);
   try{
    db.execute("SET search_path TO "+schema);db.execute(Files.readString(Path.of("../../erp-next/db/schema.sql")));
    var today=MaintenanceOverviewScope.today();
    var from=today.minusDays(30);var end=today.plusDays(30);
    db.execute("INSERT INTO erp_identity(username,password_hash,display_name) VALUES('fixture','unused','测试')");
    db.execute("INSERT INTO erp_contract(contract_no,title,service_type) VALUES('C1','维保','maintenance')");
    // The first three are active, including the inclusive start AND end dates; #3 is renewed.
    project(db,1,today,end,"planned");project(db,2,from,today,"in_progress");project(db,3,from,end,"in_progress");
    project(db,4,from,today.minusDays(1),"in_progress");project(db,5,today.plusDays(1),end,"planned");
    project(db,6,from,end,"cancelled");project(db,7,from,end,"completed");project(db,8,from,null,"planned");
    card(db,1,1,today,end,false);card(db,2,2,from,today,true);card(db,3,3,from.minusYears(1),end.minusYears(1),true);
    card(db,4,4,from,today.minusDays(1),false);
    var controller=new MaintenanceProjectController(db);var overview=new BusinessController(db);
    var reader=new TestingAuthenticationToken("fixture","unused","workspace:read","maintenance:read");
    var stats=overview.overview(reader);
    for(var pair:Map.of("active","activeMaintenanceProjects","active_pending_mail","pendingMailMaintenanceProjects","active_missing","missingCardMaintenanceProjects","active_mailed","mailedMaintenanceProjects").entrySet()){
     var rows=controller.list("",pair.getKey());assertEquals(((Number)stats.get(pair.getValue())).intValue(),rows.size());
     var ids=rows.stream().map(r->((Number)r.get("id")).intValue()).toList();
     assertEquals(switch(pair.getKey()){case "active"->List.of(8,3,2,1);case "active_pending_mail"->List.of(1);case "active_missing"->List.of(8,3);default->List.of(2);},ids);
    }
    var second=controller.listPage("","active_missing",2,1);
    assertEquals(2L,second.get("total"));assertEquals(2L,second.get("page"));
    assertEquals(3L,((Map<?,?>)((List<?>)second.get("items")).get(0)).get("id"));
    assertThrows(ResponseStatusException.class,()->controller.listPage("","active",1,101));
    assertEquals(3,controller.list("","generated").size());assertEquals(8,controller.list("","all").size());
    assertThrows(ResponseStatusException.class,()->controller.list("","not_a_filter"));
    assertFalse(overview.overview(new TestingAuthenticationToken("fixture","unused","workspace:read")).containsKey("pendingMailMaintenanceProjects"));
   } finally {db.execute("DROP SCHEMA "+schema+" CASCADE");}
  }
 }
 private void project(JdbcTemplate db,int id,LocalDate from,LocalDate end,String status){
  db.update("INSERT INTO erp_project(id,project_no,name,service_type,planned_start,planned_end,status) VALUES(?,?,?,'maintenance',?,?,?)",id,"P"+id,"项目"+id,from,end,status);
  db.update("INSERT INTO erp_contract_project(contract_id,project_id) VALUES(1,?)",id);
 }
 private void card(JdbcTemplate db,int id,int project,LocalDate from,LocalDate end,boolean sent){
  db.update("INSERT INTO erp_file_object(id,storage_key,sha256,byte_size,original_name) VALUES(?,?,repeat('0',64),1,'fixture.pdf')",id,"fixture-"+id);
  db.update("INSERT INTO erp_maintenance_card(project_id,contract_id,file_id,code,project_name,company,leader,phone,systems,starts_on,ends_on,sent,created_by) VALUES(?,1,?,?,'测试','测试','测试','','',?,?,?,1)",project,id,"C"+id,from,end,sent);
 }
}
