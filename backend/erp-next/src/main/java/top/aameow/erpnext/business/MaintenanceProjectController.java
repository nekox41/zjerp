package top.aameow.erpnext.business;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.auth.CurrentUser;
import java.time.LocalDate;
import java.util.*;

@RestController
@RequestMapping("/api/maintenance/projects")
public class MaintenanceProjectController {
    private final JdbcTemplate jdbc;
    public MaintenanceProjectController(JdbcTemplate jdbc){this.jdbc=jdbc;}
    private long actor(Authentication a){return ((CurrentUser)a.getPrincipal()).id();}
    private Map<String,Object> one(String sql,Object...args){
        return findOne("项目不存在",sql,args);
    }
    private Map<String,Object> findOne(String message,String sql,Object...args){
        return jdbc.queryForList(sql,args).stream().findFirst().orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,message));
    }
    private String required(Map<String,Object>b,String key){
        String value=Objects.toString(b.get(key),"").trim();
        if(value.isBlank())throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"name".equals(key)?"项目名称不能为空":"编号预留标识不能为空");
        if("name".equals(key)&&value.codePointCount(0,value.length())>240)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"项目名称不能超过240个字符");
        return value;
    }
    private Long optionalLong(Map<String,Object>b,String key){
        Object v=b.get(key);
        if(v==null||v.toString().isBlank())return null;
        try{
            long id=Long.parseLong(v.toString().trim());
            if(id>0)return id;
        }catch(NumberFormatException ignored){}
        String label=switch(key){
            case "customerId" -> "客户";
            case "contractId" -> "合同";
            case "managerEmployeeId" -> "项目负责人";
            default -> "技术负责人";
        };
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,label+"编号无效");
    }
    private String optionalText(Map<String,Object>b,String key){
        Object v=b.get(key);if(v==null)return null;String s=v.toString().trim();return s.isEmpty()?null:s;
    }
    private LocalDate date(Map<String,Object>b,String key,LocalDate fallback){
        if(!b.containsKey(key))return fallback;Object v=b.get(key);if(v==null||v.toString().isBlank())return null;
        try{return LocalDate.parse(v.toString());}catch(java.time.format.DateTimeParseException e){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"plannedStart".equals(key)?"开始日期格式无效":"结束日期格式无效");}
    }
    private void requireEngineer(long id){
        Map<String,Object> e=jdbc.queryForList("SELECT id,employee_type FROM erp_employee WHERE id=? FOR SHARE",id)
            .stream().findFirst().orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"员工不存在"));
        if(!"engineer".equals(e.get("employee_type")))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"项目负责人和技术负责人必须是工程师员工");
    }
    private Map<String,Object> project(long id){
        Map<String,Object> result=new LinkedHashMap<>(one("""
            SELECT p.*,c.name customer_name,m.full_name manager_name,m.phone manager_phone,t.full_name technical_lead_name
            FROM erp_project p LEFT JOIN erp_customer c ON c.id=p.customer_id
            LEFT JOIN erp_employee m ON m.id=p.manager_employee_id LEFT JOIN erp_employee t ON t.id=p.technical_lead_employee_id
            WHERE p.id=? AND p.service_type='maintenance'
            """,id));
        result.put("contracts",jdbc.queryForList("""
            SELECT c.id,c.contract_no,c.title,c.starts_on,c.ends_on,cp.relation_type FROM erp_contract_project cp
            JOIN erp_contract c ON c.id=cp.contract_id WHERE cp.project_id=? AND (
              c.service_type='maintenance' OR EXISTS(SELECT 1 FROM erp_contract_service cs WHERE cs.contract_id=c.id AND cs.service_type='maintenance')
            ) ORDER BY c.id DESC
            """,id));
        return result;
    }
    @GetMapping @PreAuthorize("hasAuthority('maintenance:read') or hasAuthority('project:read')")
    public List<Map<String,Object>> list(@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="all") String cardStatus){
        DirectoryQuery query=listQuery(q,cardStatus);
        // Preserve the unbounded legacy array for existing API clients.
        return jdbc.queryForList(query.sql()+" ORDER BY "+query.order(),query.args());
    }
    @GetMapping("/page") @PreAuthorize("hasAuthority('maintenance:read') or hasAuthority('project:read')")
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Map<String,Object> listPage(@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="all") String cardStatus,
            @RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int pageSize){
        return listQuery(q,cardStatus).page(jdbc,page,pageSize);
    }
    private DirectoryQuery listQuery(String q,String cardStatus){
        String term="%"+q.trim()+"%";
        String filter=MaintenanceOverviewScope.filter(cardStatus);
        var params=new ArrayList<Object>(List.of(q.trim(),term,term,term,term));
        if(MaintenanceOverviewScope.activeOnly(cardStatus)){var today=MaintenanceOverviewScope.today();params.add(today);params.add(today);}
        return new DirectoryQuery("""
            SELECT p.id,p.project_no,p.external_project_no,p.name,p.customer_id,c.name customer_name,p.service_type,p.planned_start,p.planned_end,p.status,
                   p.manager_employee_id,m.full_name manager_name,p.technical_lead_employee_id,t.full_name technical_lead_name,
                   (SELECT COUNT(*) FROM erp_maintenance_card mc WHERE mc.project_id=p.id) card_count,
                   (mc.id IS NOT NULL) card_generated, (mc.sent IS TRUE) card_mailed
            FROM erp_project p LEFT JOIN erp_customer c ON c.id=p.customer_id
            LEFT JOIN erp_employee m ON m.id=p.manager_employee_id LEFT JOIN erp_employee t ON t.id=p.technical_lead_employee_id
            """+MaintenanceOverviewScope.CARD_JOIN+"""
            WHERE p.service_type='maintenance' AND (?='' OR p.name ILIKE ? OR p.project_no ILIKE ? OR COALESCE(p.external_project_no,'') ILIKE ? OR COALESCE(c.name,'') ILIKE ?)
            """+filter,"p.id DESC",params.toArray());
    }
    @GetMapping("/{id}") @PreAuthorize("hasAuthority('maintenance:read') or hasAuthority('project:read')")
    public Map<String,Object> get(@PathVariable long id){return project(id);}
    @GetMapping("/customers") @PreAuthorize("hasAuthority('maintenance:read') or hasAuthority('project:read') or hasAuthority('maintenance:write') or hasAuthority('project:write')")
    public List<Map<String,Object>> customers(){return jdbc.queryForList("SELECT id,CASE WHEN status='active' THEN name ELSE name||'（已停用）' END AS name FROM erp_customer ORDER BY name");}
    @GetMapping("/engineers") @PreAuthorize("hasAuthority('maintenance:read') or hasAuthority('project:read') or hasAuthority('maintenance:write') or hasAuthority('project:write')")
    public List<Map<String,Object>> engineers(){
        return jdbc.queryForList("SELECT id,full_name,phone,certificate_no,status FROM erp_employee WHERE employee_type='engineer' ORDER BY full_name,id");
    }
    @GetMapping("/contracts") @PreAuthorize("hasAuthority('maintenance:write') or hasAuthority('project:write')")
    public List<Map<String,Object>> contracts(@RequestParam long customerId){
        return jdbc.queryForList("""
            SELECT DISTINCT c.id,c.contract_no,c.title FROM erp_contract c WHERE c.customer_id=? AND c.cancelled_at IS NULL
              AND (c.blank_batch IS NULL OR c.blank_returned_at IS NOT NULL) AND (
              c.service_type='maintenance' OR EXISTS(SELECT 1 FROM erp_contract_service cs WHERE cs.contract_id=c.id AND cs.service_type='maintenance')
            ) ORDER BY c.id DESC
            """,customerId);
    }
    @PostMapping @PreAuthorize("hasAuthority('maintenance:write') or hasAuthority('project:write')") @Transactional
    public Map<String,Object> create(@RequestBody Map<String,Object>b,Authentication a){
        String name=required(b,"name");
        Long customer=optionalLong(b,"customerId");
        if(customer!=null)findOne("客户不存在或已停用","SELECT id FROM erp_customer WHERE id=? AND status='active' FOR SHARE",customer);
        Long contract=optionalLong(b,"contractId");
        if(contract!=null){
            Map<String,Object> c=findOne("合同不存在或不可关联","SELECT id,customer_id,service_type FROM erp_contract WHERE id=? AND cancelled_at IS NULL AND (blank_batch IS NULL OR blank_returned_at IS NOT NULL) FOR UPDATE",contract);
            Long contractCustomer=optionalLong(c,"customer_id");
            if(customer==null)customer=contractCustomer;
            else if(contractCustomer==null){
                jdbc.update("UPDATE erp_contract SET customer_id=? WHERE id=?",customer,contract);
                ContractProjectCreation.syncCustomerForContract(jdbc,contract,customer);
            }else if(!customer.equals(contractCustomer))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"合同与项目必须属于同一甲方");
            List<String> types=jdbc.queryForList("SELECT service_type FROM erp_contract_service WHERE contract_id=? ORDER BY service_type",String.class,contract);
            if(types.isEmpty()&&!"comprehensive".equals(c.get("service_type")))types=List.of(c.get("service_type").toString());
            if(!types.contains("maintenance"))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"所选合同不包含维护保养服务");
        }
        LocalDate start=date(b,"plannedStart",null),end=date(b,"plannedEnd",null);
        if(start!=null&&end!=null&&end.isBefore(start))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"维保服务结束日期不能早于开始日期");
        Long manager=optionalLong(b,"managerEmployeeId"),technical=optionalLong(b,"technicalLeadEmployeeId");
        if(manager!=null)requireEngineer(manager);if(technical!=null)requireEngineer(technical);
        if(manager!=null&&manager.equals(technical))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"项目负责人和技术负责人必须是不同人员");
        String reservationId=required(b,"numberReservationId");
        String no=BusinessNumberPool.lock(jdbc,reservationId,"maintenance","project",actor(a)).number();
        jdbc.update("""
            INSERT INTO erp_project(project_no,name,contract_id,customer_id,description,manager_employee_id,technical_lead_employee_id,
              planned_start,planned_end,service_type,progress,status,auto_from_contract)
            VALUES(?,?,?,?,?,?,?,?,?,'maintenance',0,'planned',FALSE)
            """,no,name,contract,customer,optionalText(b,"description"),manager,technical,start,end);
        long id=jdbc.queryForObject("SELECT lastval()",Long.class);
        if(contract!=null)jdbc.update("INSERT INTO erp_contract_project(contract_id,project_id,relation_type) VALUES(?,?,'service')",contract,id);
        jdbc.update("INSERT INTO erp_maintenance_project(project_id,updated_by) VALUES(?,?) ON CONFLICT (project_id) DO NOTHING",id,actor(a));
        jdbc.update("INSERT INTO erp_project_log(project_id,actor_identity_id,log_type,content) VALUES(?,?,'created',?)",id,actor(a),"维保项目已创建");
        BusinessNumberPool.consume(jdbc,reservationId,actor(a),contract,id);
        return project(id);
    }
    @PutMapping("/{id}") @PreAuthorize("hasAuthority('maintenance:write') or hasAuthority('project:write')") @Transactional
    public Map<String,Object> update(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a){
        Map<String,Object> current=one("SELECT * FROM erp_project WHERE id=? AND service_type='maintenance' FOR UPDATE",id);
        Long manager=b.containsKey("managerEmployeeId")?optionalLong(b,"managerEmployeeId"):optionalLong(current,"manager_employee_id");
        Long technical=b.containsKey("technicalLeadEmployeeId")?optionalLong(b,"technicalLeadEmployeeId"):optionalLong(current,"technical_lead_employee_id");
        if(manager!=null)requireEngineer(manager);if(technical!=null)requireEngineer(technical);
        if(manager!=null&&manager.equals(technical))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"项目负责人和技术负责人必须是不同人员");
        Long customer=b.containsKey("customerId")?optionalLong(b,"customerId"):optionalLong(current,"customer_id");
        if(b.containsKey("customerId")&&customer!=null&&!Objects.equals(customer,optionalLong(current,"customer_id")))
            findOne("客户不存在或已停用","SELECT id FROM erp_customer WHERE id=? AND status='active' FOR SHARE",customer);
        LocalDate start=date(b,"plannedStart",current.get("planned_start")==null?null:LocalDate.parse(current.get("planned_start").toString().substring(0,10)));
        LocalDate end=date(b,"plannedEnd",current.get("planned_end")==null?null:LocalDate.parse(current.get("planned_end").toString().substring(0,10)));
        if(start!=null&&end!=null&&end.isBefore(start))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"维保服务结束日期不能早于开始日期");
        String name=b.containsKey("name")?required(b,"name"):current.get("name").toString();
        jdbc.update("UPDATE erp_project SET name=?,description=?,customer_id=?,manager_employee_id=?,technical_lead_employee_id=?,planned_start=?,planned_end=? WHERE id=?",
            name,b.containsKey("description")?optionalText(b,"description"):current.get("description"),customer,manager,technical,start,end,id);
        if(b.containsKey("customerId"))ContractProjectCreation.syncCustomerForProject(jdbc,id,customer);
        jdbc.update("INSERT INTO erp_maintenance_project(project_id,updated_by) VALUES(?,?) ON CONFLICT (project_id) DO NOTHING",id,actor(a));
        jdbc.update("INSERT INTO erp_project_log(project_id,actor_identity_id,log_type,content) VALUES(?,?,'updated',?)",id,actor(a),"维保项目资料已更新");
        return project(id);
    }
}
