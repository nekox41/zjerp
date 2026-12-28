package top.aameow.erpnext.business;
import org.springframework.http.HttpStatus;import org.springframework.jdbc.core.JdbcTemplate;import org.springframework.web.server.ResponseStatusException;import java.util.*;
final class ContractProjectCreation {
 private ContractProjectCreation() {}
 static void requireType(String t){if(!Set.of("maintenance","fire_inspection","fire_assessment","fire_evaluation","other").contains(t))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"项目服务类型无效");}
 private static final String CONTRACT_GRAPH = """
  WITH RECURSIVE related(contract_id,project_id) AS (
    SELECT contract_id,project_id FROM erp_contract_project WHERE contract_id=?
    UNION
    SELECT cp.contract_id,cp.project_id FROM erp_contract_project cp
    JOIN related r ON cp.contract_id=r.contract_id OR cp.project_id=r.project_id
  )
  """;
 private static final String PROJECT_GRAPH = """
  WITH RECURSIVE related(contract_id,project_id) AS (
    SELECT contract_id,project_id FROM erp_contract_project WHERE project_id=?
    UNION
    SELECT cp.contract_id,cp.project_id FROM erp_contract_project cp
    JOIN related r ON cp.contract_id=r.contract_id OR cp.project_id=r.project_id
  )
  """;
 static void syncCustomerForContract(JdbcTemplate j,long contractId,Long customerId){
  j.update(CONTRACT_GRAPH+"UPDATE erp_project SET customer_id=? WHERE id IN (SELECT project_id FROM related)",contractId,customerId);
  j.update(CONTRACT_GRAPH+"UPDATE erp_contract SET customer_id=? WHERE id IN (SELECT contract_id FROM related)",contractId,customerId);
 }
 static void syncCustomerForProject(JdbcTemplate j,long projectId,Long customerId){
  j.update(PROJECT_GRAPH+"UPDATE erp_contract SET customer_id=? WHERE id IN (SELECT contract_id FROM related)",projectId,customerId);
  j.update(PROJECT_GRAPH+"UPDATE erp_project SET customer_id=? WHERE id IN (SELECT project_id FROM related)",projectId,customerId);
 }
 static List<Long> createForContract(JdbcTemplate j,long cid,long actor){
  Map<String,Object> c=j.queryForMap("SELECT * FROM erp_contract WHERE id=? FOR UPDATE",cid);
  if(c.get("cancelled_at")!=null)throw new ResponseStatusException(HttpStatus.CONFLICT,"已注销合同不能创建项目");
  if(c.get("blank_batch")!=null && c.get("blank_returned_at")==null)
   throw new ResponseStatusException(HttpStatus.CONFLICT,"空白合同寄回登记后才能创建项目");
  syncCustomerForContract(j,cid,(Long)c.get("customer_id"));
  List<String> types=j.queryForList("SELECT service_type FROM erp_contract_service WHERE contract_id=? ORDER BY service_type",String.class,cid);
  if(types.isEmpty()&&!"comprehensive".equals(c.get("service_type")))types=List.of(c.get("service_type").toString());
  if(types.isEmpty())throw new ResponseStatusException(HttpStatus.CONFLICT,"合同服务类型资料缺失，无法创建项目");
  LinkedHashSet<Long> ids=new LinkedHashSet<>();
  Long newTechnicalId=null;
  for(String t:types){
   requireType(t);
   List<Long> linked=j.queryForList("SELECT p.id FROM erp_contract_project cp JOIN erp_project p ON p.id=cp.project_id JOIN erp_project_service_number sn ON sn.project_id=p.id WHERE cp.contract_id=? AND sn.service_type=? ORDER BY p.id",Long.class,cid,t);
   if(!linked.isEmpty()){
    if("maintenance".equals(t))j.update("INSERT INTO erp_maintenance_project(project_id,updated_by) VALUES(?,?) ON CONFLICT (project_id) DO NOTHING",linked.get(0),actor);
    ids.add(linked.get(0));continue;
   }
   BusinessNumberPool.Reservation r=BusinessNumberPool.reserve(j,t,"project",BusinessNumberPool.defaultFormat(t,"project"),actor);
   if(!"maintenance".equals(t)&&newTechnicalId!=null){
    ProjectServiceNumbers.add(j,newTechnicalId,cid,actor,r);
    j.update("INSERT INTO erp_project_log(project_id,actor_identity_id,log_type,content) VALUES(?,?,'updated',?)",newTechnicalId,actor,"合同追加"+label(t)+"服务编号 "+r.number());
    continue;
   }
   j.update("INSERT INTO erp_project(project_no,name,contract_id,customer_id,service_type,auto_from_contract,planned_start,planned_end) VALUES(?,?,?,?,?,TRUE,NULL,NULL)",
    r.number(),c.get("title"),cid,c.get("customer_id"),t);
   long pid=j.queryForObject("SELECT lastval()",Long.class);
   if(!"maintenance".equals(t))newTechnicalId=pid;
   if(c.get("blank_batch")!=null)
    j.update("UPDATE erp_project SET manager_employee_id=?,technical_lead_employee_id=? WHERE id=?",
     c.get("blank_manager_id"),c.get("blank_technical_id"),pid);
   if(!"maintenance".equals(t))j.update("""
     UPDATE erp_project SET partner_id=(SELECT min(partner_id) FROM erp_contract_partner
       WHERE contract_id=? HAVING count(*)=1) WHERE id=?
     """,cid,pid);
   j.update("INSERT INTO erp_contract_project(contract_id,project_id,relation_type) VALUES(?,?,'service')",cid,pid);
   j.update("INSERT INTO erp_project_log(project_id,actor_identity_id,log_type,content) VALUES(?,?,'created',?)",pid,actor,"由合同自动创建"+label(t)+"项目");
   if("maintenance".equals(t))j.update("INSERT INTO erp_maintenance_project(project_id,updated_by) VALUES(?,?) ON CONFLICT (project_id) DO NOTHING",pid,actor);
   BusinessNumberPool.consume(j,r.id().toString(),actor,cid,pid);ids.add(pid);
  }
  return List.copyOf(ids);
 }
 static Long createIfUnlinked(JdbcTemplate jdbc,long contractId,long actor){
  List<Long> ids=createForContract(jdbc,contractId,actor);return ids.isEmpty()?null:ids.get(0);
 }
 private static String label(String t){return switch(t){case "maintenance"->"维保";case "fire_inspection"->"检测";case "fire_assessment"->"评定";case "fire_evaluation"->"评估";default->"其他";};}
}
