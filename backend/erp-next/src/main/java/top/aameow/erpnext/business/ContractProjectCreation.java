package top.aameow.erpnext.business;
import org.springframework.http.HttpStatus;import org.springframework.jdbc.core.JdbcTemplate;import org.springframework.web.server.ResponseStatusException;import java.util.*;
final class ContractProjectCreation {
 private ContractProjectCreation(){}
 static void requireType(String t){if(!Set.of("maintenance","fire_inspection","fire_assessment","fire_evaluation","other").contains(t))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"项目服务类型无效");}
 static List<Long> createForContract(JdbcTemplate j,long cid,long actor){
  Map<String,Object> c=j.queryForMap("SELECT * FROM erp_contract WHERE id=? FOR UPDATE",cid);
  if(c.get("customer_id")==null)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"甲方待确认，暂不能创建关联合同项目");
  List<String> types=j.queryForList("SELECT service_type FROM erp_contract_service WHERE contract_id=? ORDER BY service_type",String.class,cid);
  if(types.isEmpty()&&!"comprehensive".equals(c.get("service_type")))types=List.of(c.get("service_type").toString());
  if(types.isEmpty())throw new ResponseStatusException(HttpStatus.CONFLICT,"合同服务类型资料缺失，无法创建项目");
  List<Long> ids=new ArrayList<>();
  for(String t:types){requireType(t);List<Long> linked=j.queryForList("SELECT p.id FROM erp_contract_project cp JOIN erp_project p ON p.id=cp.project_id WHERE cp.contract_id=? AND p.service_type=? ORDER BY p.id",Long.class,cid,t);
   if(!linked.isEmpty()){
    if("maintenance".equals(t))j.update("INSERT INTO erp_maintenance_project(project_id,updated_by) VALUES(?,?) ON CONFLICT (project_id) DO NOTHING",linked.get(0),actor);
    ids.add(linked.get(0));continue;
   }
   BusinessNumberPool.Reservation r=BusinessNumberPool.reserve(j,t,"project",actor);
   j.update("INSERT INTO erp_project(project_no,name,contract_id,customer_id,service_type,auto_from_contract,planned_start,planned_end) VALUES(?,?,?,?,?,TRUE,NULL,NULL)",r.number(),c.get("title")+"（"+label(t)+"）",cid,c.get("customer_id"),t);
   long pid=j.queryForObject("SELECT lastval()",Long.class);j.update("INSERT INTO erp_contract_project(contract_id,project_id,relation_type) VALUES(?,?,'service')",cid,pid);
   j.update("INSERT INTO erp_project_log(project_id,actor_identity_id,log_type,content) VALUES(?,?,'created',?)",pid,actor,"由合同自动创建"+label(t)+"项目");
   if("maintenance".equals(t))j.update("INSERT INTO erp_maintenance_project(project_id,updated_by) VALUES(?,?)",pid,actor);
   BusinessNumberPool.consume(j,r.id().toString(),actor,cid,pid);ids.add(pid);
  }return ids;
 }
 static Long createIfUnlinked(JdbcTemplate jdbc,long contractId,long actor){
  List<Long> ids=createForContract(jdbc,contractId,actor);
  return ids.isEmpty()?null:ids.get(0);
 }
 private static String label(String t){return switch(t){case "maintenance"->"维保";case "fire_inspection"->"检测";case "fire_assessment"->"评定";case "fire_evaluation"->"评估";default->"其他";};}
}