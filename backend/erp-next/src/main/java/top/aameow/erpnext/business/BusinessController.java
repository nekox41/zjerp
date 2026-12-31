package top.aameow.erpnext.business;

import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.auth.CurrentUser;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

@RestController
@RequestMapping("/api/business")
public class BusinessController {
    private final JdbcTemplate jdbc;
    public BusinessController(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    private long actor(Authentication a) { return ((CurrentUser)a.getPrincipal()).id(); }
    private boolean hasAuthority(Authentication a, String code) {
        return a.getAuthorities().stream().anyMatch(x -> code.equals(x.getAuthority()));
    }
    private long count(String sql, Object... args) {
        Long n = jdbc.queryForObject(sql, Long.class, args);
        return n == null ? 0L : n;
    }

    @GetMapping("/overview") @PreAuthorize("hasAuthority('workspace:read')")
    public Map<String,Object> overview(Authentication a) {
        LocalDate today = MaintenanceOverviewScope.today();
        Map<String,Object> stats = new LinkedHashMap<>();
        stats.put("asOfDate", today.toString());
        if (hasAuthority(a, "contract:read")) {
            stats.put("totalContracts", count("SELECT COUNT(*) FROM erp_contract"));
            stats.put("totalMaintenanceContracts", count("""
                SELECT COUNT(*) FROM erp_contract c
                WHERE c.service_type='maintenance'
                   OR EXISTS (SELECT 1 FROM erp_contract_service cs WHERE cs.contract_id=c.id AND cs.service_type='maintenance')
                """));
            stats.put("activeMaintenanceContracts", count("""
                SELECT COUNT(*) FROM erp_contract c
                WHERE c.status NOT IN ('completed','terminated')
                  AND (
                    c.service_type='maintenance'
                    OR EXISTS (SELECT 1 FROM erp_contract_service cs WHERE cs.contract_id=c.id AND cs.service_type='maintenance')
                  )
                  AND (
                    (
                      (c.starts_on IS NOT NULL OR c.ends_on IS NOT NULL)
                      AND (c.starts_on IS NULL OR c.starts_on <= CAST(? AS date))
                      AND (c.ends_on IS NULL OR c.ends_on >= CAST(? AS date))
                    )
                    OR EXISTS (
                      SELECT 1 FROM erp_contract_project cp
                      JOIN erp_project p ON p.id=cp.project_id
                      WHERE cp.contract_id=c.id
                        AND p.service_type='maintenance'
                        AND p.status NOT IN ('completed','cancelled')
                        AND p.planned_start IS NOT NULL
                        AND p.planned_start <= CAST(? AS date)
                        AND (p.planned_end IS NULL OR p.planned_end >= CAST(? AS date))
                    )
                    OR EXISTS (
                      SELECT 1 FROM erp_maintenance_card mc
                      WHERE mc.contract_id=c.id
                        AND mc.starts_on <= CAST(? AS date)
                        AND mc.ends_on >= CAST(? AS date)
                    )
                  )
                """, today, today, today, today, today, today));
            stats.put("otherServiceContracts", count("""
                SELECT COUNT(*) FROM erp_contract c
                WHERE c.service_type IN ('fire_inspection','fire_assessment','fire_evaluation','other')
                   OR EXISTS (SELECT 1 FROM erp_contract_service cs WHERE cs.contract_id=c.id AND cs.service_type<>'maintenance')
                """));
        }
        if (hasAuthority(a, "project:read") || hasAuthority(a, "maintenance:read")) {
            stats.put("totalMaintenanceProjects", count("SELECT COUNT(*) FROM erp_project WHERE service_type='maintenance'"));
            // One snapshot partitions active projects into three disjoint actionable states.
            var cards=jdbc.queryForMap("SELECT COUNT(*) AS active, COUNT(*) FILTER(WHERE "+MaintenanceOverviewScope.PENDING+
                ") AS pending, COUNT(*) FILTER(WHERE "+MaintenanceOverviewScope.MISSING+") AS missing, COUNT(*) FILTER(WHERE "+
                MaintenanceOverviewScope.MAILED+") AS mailed FROM erp_project p "+MaintenanceOverviewScope.CARD_JOIN+
                " WHERE p.service_type='maintenance' AND "+MaintenanceOverviewScope.ACTIVE,today,today);
            stats.put("activeMaintenanceProjects",cards.get("active"));
            stats.put("pendingMailMaintenanceProjects",cards.get("pending"));
            stats.put("missingCardMaintenanceProjects",cards.get("missing"));
            stats.put("mailedMaintenanceProjects",cards.get("mailed"));
        }
        if (hasAuthority(a, "project:read")) {
            stats.put("totalProjects", count("SELECT COUNT(*) FROM erp_project"));
            stats.put("inProgressProjects", count("SELECT COUNT(*) FROM erp_project WHERE status IN ('planned','in_progress')"));
            stats.put("otherServiceProjects", count("SELECT COUNT(*) FROM erp_project WHERE service_type<>'maintenance'"));
            stats.put("fireInspectionProjects", count("SELECT COUNT(*) FROM erp_project_service_number WHERE service_type='fire_inspection'"));
            stats.put("fireAssessmentProjects", count("SELECT COUNT(*) FROM erp_project_service_number WHERE service_type='fire_assessment'"));
            stats.put("fireEvaluationProjects", count("SELECT COUNT(*) FROM erp_project_service_number WHERE service_type='fire_evaluation'"));
            stats.put("otherProjects", count("SELECT COUNT(*) FROM erp_project_service_number WHERE service_type='other'"));
        }
        if (hasAuthority(a, "customer:read")) {
            stats.put("totalCustomers", count("SELECT COUNT(*) FROM erp_customer WHERE status='active'"));
            stats.put("totalCustomersAll", count("SELECT COUNT(*) FROM erp_customer"));
        }
        return stats;
    }
    private String required(Map<String,Object> b,String key) {
        Object v=b.get(key); if(v==null || v.toString().isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,key+" 不能为空"); return v.toString().strip();
    }
    private Long optionalLong(Map<String,Object>b,String k) { Object v=b.get(k); return v==null||v.toString().isBlank()?null:BusinessInput.id(v); }
    private Map<String,Object> one(String sql,Object... args) {
        List<Map<String,Object>> rows=jdbc.queryForList(sql,args);
        if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"记录不存在");
        return rows.get(0);
    }
    private List<Map<String,Object>> search(String sql,String q,Object... args) {
        return jdbc.queryForList(sql,args);
    }

    private void requireEngineer(long employeeId) {
        Map<String,Object> employee=one("SELECT id,employee_type FROM erp_employee WHERE id=?",employeeId);
        if(!"engineer".equals(employee.get("employee_type")))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"项目负责人和技术负责人必须是工程师员工");
    }

    @GetMapping("/organizations") @PreAuthorize("hasAuthority('organization:read')")
    public List<Map<String,Object>> organizations() {
        return jdbc.queryForList("SELECT id,name,parent_id,status,created_at FROM erp_organization ORDER BY name");
    }
    @PostMapping("/organizations") @PreAuthorize("hasAuthority('organization:write')") @Transactional
    public Map<String,Object> createOrganization(@RequestBody Map<String,Object>b,Authentication a) {
        BusinessInput.checkText(b);
        String name=required(b,"name"); Long parent=optionalLong(b,"parentId");
        if(parent!=null) one("SELECT id FROM erp_organization WHERE id=?",parent);
        jdbc.update("INSERT INTO erp_organization(name,parent_id,status) VALUES(?,?,?)",name,parent,"active");
        long id=jdbc.queryForObject("SELECT lastval()",Long.class); 
        return one("SELECT id,name,parent_id,status FROM erp_organization WHERE id=?",id);
    }

    @PutMapping("/organizations/{id}") @PreAuthorize("hasAuthority('organization:write')") @Transactional
    public Map<String,Object> updateOrganization(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a) {
        BusinessInput.checkText(b);
        one("SELECT id FROM erp_organization WHERE id=?",id);
        Long parent=optionalLong(b,"parentId");
        if(parent!=null) { if(parent==id) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"部门不能设为自身上级"); one("SELECT id FROM erp_organization WHERE id=?",parent); }
        jdbc.update("UPDATE erp_organization SET name=COALESCE(?,name),parent_id=?,status=COALESCE(?,status) WHERE id=?",b.get("name"),parent,b.get("status"),id);
         return one("SELECT * FROM erp_organization WHERE id=?",id);
    }

    @GetMapping("/customers") @PreAuthorize("hasAuthority('customer:read')")
    public List<Map<String,Object>> customers(@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="") String status) {
        return customersQuery(q, status).candidates(jdbc);
    }
    @GetMapping("/customers/page") @PreAuthorize("hasAuthority('customer:read')")
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> customersPage(@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="") String status, @RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int pageSize) {
        return customersQuery(q, status).page(jdbc,page,pageSize);
    }
    private DirectoryQuery customersQuery(String q,String status) {
        String term="%"+DirectoryQuery.keyword(q)+"%";
        return new DirectoryQuery("""
          SELECT c.*,e.full_name owner_name,(SELECT COUNT(*) FROM erp_customer_contact cc WHERE cc.customer_id=c.id) contact_count,
                 (SELECT COUNT(*) FROM erp_contract ct WHERE ct.customer_id=c.id) contract_count
          FROM erp_customer c LEFT JOIN erp_employee e ON e.id=c.owner_employee_id
          WHERE (?='' OR c.name ILIKE ? OR c.customer_code ILIKE ? OR c.credit_code ILIKE ?)
            AND (?='' OR c.status=?)
          ""","c.id DESC",DirectoryQuery.keyword(q),term,term,term,status,status);
    }
    @GetMapping("/customers/{id}") @PreAuthorize("hasAuthority('customer:read')")
    public Map<String,Object> customer(@PathVariable long id) {
        Map<String,Object> result=new LinkedHashMap<>(one("SELECT * FROM erp_customer WHERE id=?",id));
        result.put("contacts",jdbc.queryForList("SELECT * FROM erp_customer_contact WHERE customer_id=? ORDER BY is_primary DESC,id",id));
        result.put("contracts",jdbc.queryForList("SELECT id,contract_no,title,status,amount,currency FROM erp_contract WHERE customer_id=? ORDER BY id DESC",id));
        return result;
    }
    @PostMapping("/customers") @PreAuthorize("hasAuthority('customer:write')") @Transactional
    public Map<String,Object> createCustomer(@RequestBody Map<String,Object>b,Authentication a) {
        BusinessInput.checkText(b);
        String name=required(b,"name"); Long owner=optionalLong(b,"ownerEmployeeId");
        if(owner!=null) one("SELECT id FROM erp_employee WHERE id=?",owner);
        jdbc.update("""
          INSERT INTO erp_customer(customer_code,name,credit_code,customer_type,phone,address,status,owner_employee_id,notes)
          VALUES(NULL,?,?,?,?,?,?,?,?)
          """,name,optionalText(b,"creditCode"),val(b,"customerType","enterprise"),b.get("phone"),b.get("address"),val(b,"status","active"),owner,b.get("notes"));
        long id=jdbc.queryForObject("SELECT lastval()",Long.class); 
        return customer(id);
    }
    @PutMapping("/customers/{id}") @PreAuthorize("hasAuthority('customer:write')") @Transactional
    public Map<String,Object> updateCustomer(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a) {
        BusinessInput.checkText(b);
        one("SELECT id FROM erp_customer WHERE id=?",id);
        Long owner=optionalLong(b,"ownerEmployeeId");
        if(b.containsKey("ownerEmployeeId")&&owner!=null) one("SELECT id FROM erp_employee WHERE id=?",owner);
        jdbc.update("UPDATE erp_customer SET name=COALESCE(?,name),credit_code=COALESCE(?,credit_code),customer_type=COALESCE(?,customer_type),phone=COALESCE(?,phone),address=COALESCE(?,address),status=COALESCE(?,status),notes=COALESCE(?,notes) WHERE id=?",
            b.get("name"),optionalText(b,"creditCode"),b.get("customerType"),b.get("phone"),b.get("address"),b.get("status"),b.get("notes"),id);
        if(b.containsKey("ownerEmployeeId")) jdbc.update("UPDATE erp_customer SET owner_employee_id=? WHERE id=?",owner,id);
         return customer(id);
    }
    private String val(Map<String,Object>b,String k,String d) { Object v=b.get(k); return v==null?d:v.toString(); }

    @GetMapping("/customers/{id}/contacts") @PreAuthorize("hasAuthority('customer:read')")
    public List<Map<String,Object>> contacts(@PathVariable long id) { one("SELECT id FROM erp_customer WHERE id=?",id); return jdbc.queryForList("SELECT * FROM erp_customer_contact WHERE customer_id=? ORDER BY is_primary DESC,id",id); }
    @PostMapping("/customers/{id}/contacts") @PreAuthorize("hasAuthority('customer:write')") @Transactional
    public Map<String,Object> addContact(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a) {
        BusinessInput.checkText(b);
        one("SELECT id FROM erp_customer WHERE id=?",id); String name=required(b,"name");
        boolean primary=Boolean.parseBoolean(val(b,"isPrimary","false"));
        if(primary) jdbc.update("UPDATE erp_customer_contact SET is_primary=FALSE WHERE customer_id=?",id);
        jdbc.update("INSERT INTO erp_customer_contact(customer_id,name,position_name,phone,email,is_primary,notes) VALUES(?,?,?,?,?,?,?)",
            id,name,b.get("positionName"),b.get("phone"),b.get("email"),primary,b.get("notes"));
        long cid=jdbc.queryForObject("SELECT lastval()",Long.class); 
        return one("SELECT * FROM erp_customer_contact WHERE id=?",cid);
    }
    @PutMapping("/contacts/{id}") @PreAuthorize("hasAuthority('customer:write')") @Transactional
    public Map<String,Object> updateContact(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a) {
        BusinessInput.checkText(b);
        Map<String,Object> existing=one("SELECT id,customer_id FROM erp_customer_contact WHERE id=?",id);
        if(b.containsKey("name")) required(b,"name");
        if(b.containsKey("isPrimary") && !(b.get("isPrimary") instanceof Boolean))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"主要联系人标记必须为布尔值");
        if(Boolean.TRUE.equals(b.get("isPrimary")))
            jdbc.update("UPDATE erp_customer_contact SET is_primary=FALSE WHERE customer_id=?",existing.get("customer_id"));
        jdbc.update("UPDATE erp_customer_contact SET name=COALESCE(?,name),position_name=?,phone=?,email=?,notes=?,is_primary=COALESCE(?,is_primary) WHERE id=?",
            b.get("name"),b.get("positionName"),b.get("phone"),b.get("email"),b.get("notes"),b.get("isPrimary"),id);
        
        return one("SELECT * FROM erp_customer_contact WHERE id=?",id);
    }

    @DeleteMapping("/contacts/{id}") @PreAuthorize("hasAuthority('customer:write')") @Transactional
    public void deleteContact(@PathVariable long id,Authentication a) {
        Map<String,Object> c=one("SELECT * FROM erp_customer_contact WHERE id=?",id);
        jdbc.update("DELETE FROM erp_customer_contact WHERE id=?",id); 
    }

    @PreAuthorize("hasAuthority('contract:read')")
    public List<Map<String,Object>> contracts(String q,String status,String serviceType) {
        return contracts(q,status,serviceType,"");
    }
    @PreAuthorize("hasAuthority('contract:read')")
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> contractsPage(String q,String status,String serviceType,int page,int pageSize) {
        return contractsPage(q,status,serviceType,"",page,pageSize);
    }

    @GetMapping("/contracts") @PreAuthorize("hasAuthority('contract:read')")
    public List<Map<String,Object>> contracts(@RequestParam(defaultValue="") String q,
                                               @RequestParam(defaultValue="") String status,
                                               @RequestParam(defaultValue="") String serviceType,
                                               @RequestParam(defaultValue="") String attachment) {
        return contractsQuery(q, status, serviceType, attachment).candidates(jdbc);
    }
    @GetMapping("/contracts/page") @PreAuthorize("hasAuthority('contract:read')")
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> contractsPage(@RequestParam(defaultValue="") String q,
                                               @RequestParam(defaultValue="") String status,
                                               @RequestParam(defaultValue="") String serviceType,
                                               @RequestParam(defaultValue="") String attachment, @RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int pageSize) {
        return contractsQuery(q, status, serviceType, attachment).page(jdbc,page,pageSize);
    }
    private DirectoryQuery contractsQuery(String q,
                                               String status,
                                               String serviceType,String attachment) {
        String filter=switch(attachment) {
            case "" -> "";
            case "missing","present" -> " AND ct.cancelled_at IS NULL AND (ct.blank_batch IS NULL OR ct.blank_returned_at IS NOT NULL) AND files.file_count"
                + ("missing".equals(attachment)?"=0":">0");
            case "pending_blank" -> " AND ct.cancelled_at IS NULL AND ct.blank_batch IS NOT NULL AND ct.blank_returned_at IS NULL";
            case "cancelled" -> " AND ct.cancelled_at IS NOT NULL";
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"附件状态筛选无效");
        };
        if(!serviceType.isBlank()) ContractProjectCreation.requireType(serviceType);
        String keyword=DirectoryQuery.keyword(q);
        return new DirectoryQuery("""
          SELECT ct.*,c.name customer_name,e.full_name owner_name,
                 COALESCE((SELECT string_agg(p.name,'、' ORDER BY p.name)
                           FROM erp_contract_partner cp JOIN erp_partner p ON p.id=cp.partner_id
                           WHERE cp.contract_id=ct.id),'公司自主签订') intermediary_names,
                 files.file_count,linked.project_count,linked.project_nos,
                 (SELECT string_agg(cs.service_type, ',' ORDER BY cs.service_type) FROM erp_contract_service cs WHERE cs.contract_id=ct.id) service_types
          FROM erp_contract ct
          CROSS JOIN LATERAL (
            SELECT count(*) file_count FROM erp_contract_file cf WHERE cf.contract_id=ct.id AND %s
          ) files
          CROSS JOIN LATERAL (
            SELECT count(*)::integer project_count,string_agg(p.project_no,' / ' ORDER BY p.id) project_nos
            FROM erp_project p WHERE p.id IN (
              SELECT project_id FROM erp_contract_project WHERE contract_id=ct.id
              UNION SELECT id FROM erp_project WHERE contract_id=ct.id
            )
          ) linked
          LEFT JOIN erp_customer c ON c.id=ct.customer_id LEFT JOIN erp_employee e ON e.id=ct.owner_employee_id
          WHERE (CAST(? AS TEXT)='' OR ct.title ILIKE CONCAT('%',CAST(? AS TEXT),'%')
                 OR ct.contract_no ILIKE CONCAT('%',CAST(? AS TEXT),'%')
                 OR COALESCE(ct.external_contract_no,'') ILIKE CONCAT('%',CAST(? AS TEXT),'%')
                 OR COALESCE(c.name,'') ILIKE CONCAT('%',CAST(? AS TEXT),'%'))
            AND (CAST(? AS TEXT)='' OR ct.status=CAST(? AS TEXT))
            AND (CAST(? AS TEXT)='' OR EXISTS (SELECT 1 FROM erp_contract_service cs WHERE cs.contract_id=ct.id AND cs.service_type=CAST(? AS TEXT)))

          """.replace("%s", CONTRACT_ATTACHMENT)+filter,"ct.id DESC",keyword,keyword,keyword,keyword,keyword,status,status,serviceType,serviceType);
    }
    private void validateContractFields(Map<String,Object> b,Map<String,Object> current){
        try{
            java.math.BigDecimal amount=new BigDecimal(Objects.toString(b.get("amount"),Objects.toString(current.get("amount"),"0")));
            if(amount.signum()<0||amount.scale()>2||(long)amount.precision()-amount.scale()>16)
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"合同金额必须为非负金额，最多两位小数");
        }catch(NumberFormatException e){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"合同金额格式错误");}
        Object external=b.get("externalContractNo");
        if(external!=null&&external.toString().trim().length()>160)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"外部合同编号不能超过160个字符");
    }

    private java.time.LocalDate contractDate(Map<String,Object>b,Map<String,Object>current,String key,String column){
        Object value=b.containsKey(key)?b.get(key):current.get(column);
        if(value==null||value.toString().isBlank())return null;
        try{return BusinessInput.date(value.toString());}
        catch(java.time.format.DateTimeParseException e){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"合同日期格式错误："+key);}
    }

    @PostMapping("/contracts") @PreAuthorize("hasAuthority('contract:write')") @Transactional
    public Map<String,Object> createContract(@RequestBody Map<String,Object>b,Authentication a) {
        BusinessInput.checkText(b);
        var files=BusinessInput.files(b,a);
        Set<Long> links=BusinessInput.ids(b.get("existingProjectIds"));
        Long partnerId=optionalLong(b,"partnerId");
        if(partnerId!=null&&!hasAuthority(a,"partner:read"))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"无权选择中间人");
        validateContractFields(b,Map.of());
        List<String> serviceTypes=readContractServiceTypes(b);
        String serviceType=serviceTypes.size()>1?"comprehensive":serviceTypes.get(0);
        String manual=optionalText(b,"manualContractNo");
        String reservationId=manual==null?required(b,"numberReservationId"):optionalText(b,"numberReservationId");
        String title=required(b,"title");
        if(manual!=null && reservationId!=null) BusinessNumberPool.release(jdbc,reservationId,actor(a));
        String no=manual==null?BusinessNumberPool.lock(jdbc,reservationId,serviceType,"contract",actor(a)).number()
            :BusinessNumberPool.prepareManual(jdbc,manual,"contract",null,null);
        Long customer=optionalLong(b,"customerId"), owner=optionalLong(b,"ownerEmployeeId");
        if(customer!=null) one("SELECT id FROM erp_customer WHERE id=? AND status='active'",customer);
        if(owner!=null) one("SELECT id FROM erp_employee WHERE id=?",owner);
        BigDecimal amount=new BigDecimal(val(b,"amount","0"));
        if(amount.signum()<0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"合同金额不能为负数");
        String externalNo=optionalText(b,"externalContractNo");
        jdbc.update("""
          INSERT INTO erp_contract(contract_no,external_contract_no,title,customer_id,contract_type,service_type,amount,currency,status,owner_employee_id,notes)
          VALUES(?,?,?,?,?,?,?,?,?,?,?)
          """,no,externalNo,title,customer,b.get("contractType"),serviceType,amount,val(b,"currency","CNY"),"active",owner,b.get("notes"));
        long id=jdbc.queryForObject("SELECT lastval()",Long.class);
        for(String type:serviceTypes)jdbc.update("INSERT INTO erp_contract_service(contract_id,service_type) VALUES(?,?)",id,type);
        if(partnerId!=null){
            one("SELECT id FROM erp_partner WHERE id=?",partnerId);
            jdbc.update("INSERT INTO erp_contract_partner(contract_id,partner_id,share_percent) VALUES(?,?,0) ON CONFLICT (contract_id,partner_id) DO NOTHING",id,partnerId);
            jdbc.update("UPDATE erp_contract SET signing_source='partner',partner_share_percent=0 WHERE id=?",id);
        }
        attachFiles(id,files,a);
        Long legacy=optionalLong(b,"existingProjectId");
        if(legacy!=null) links.add(legacy);
        Set<String> linkedTypes=new HashSet<>();
        for(Long existing:links){
            Map<String,Object> project=one("SELECT * FROM erp_project WHERE id=? FOR UPDATE",existing);
            String type=(String)project.get("service_type");
            Long projectCustomer=optionalLong(project,"customer_id");
            boolean maintenance="maintenance".equals(type);
            var covered=ProjectServiceNumbers.types(jdbc,existing);
            if(!serviceTypes.containsAll(covered)||!Collections.disjoint(linkedTypes,covered)||(maintenance&&customer==null)
                    ||(projectCustomer!=null&&!projectCustomer.equals(customer)))
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"每种服务只能关联一个甲方及服务类型相符的项目");
            linkedTypes.addAll(covered);
            if(!maintenance && (project.get("contract_id")!=null || Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM erp_contract_project WHERE project_id=?)",Boolean.class,existing))))
                throw new ResponseStatusException(HttpStatus.CONFLICT,"项目已关联合同，请重新选择");
            if(projectCustomer==null&&customer!=null)
                jdbc.update("UPDATE erp_project SET customer_id=? WHERE id=?",customer,existing);
            jdbc.update("INSERT INTO erp_contract_project(contract_id,project_id,relation_type) VALUES(?,?,?)",id,existing,maintenance?"renewal":"service");
            jdbc.update("UPDATE erp_project SET contract_id=? WHERE id=? AND contract_id IS NULL",id,existing);
        }
        if(manual!=null){
            BusinessNumberPool.claimManualContractNumber(jdbc,no,id,actor(a));
            ContractNumberController.log(jdbc,"manual_create",id,null,null,no,"",actor(a));
        }
        // Existing links are reused, only missing service types need a new number.
        List<Long> projectIds=ContractProjectCreation.createForContract(jdbc,id,actor(a));
        if(manual==null) BusinessNumberPool.consume(jdbc,reservationId,actor(a),id,projectIds.isEmpty()?null:projectIds.get(0));
        Map<String,Object> result=new LinkedHashMap<>(one("SELECT ct.*,c.name customer_name FROM erp_contract ct LEFT JOIN erp_customer c ON c.id=ct.customer_id WHERE ct.id=?",id));
        if(!projectIds.isEmpty()){result.put("projectIds",projectIds);result.put("projectId",projectIds.get(0));}
        result.put("serviceTypes",serviceTypes);
        return result;
    }
    private void attachFiles(long id,Set<Long> fileIds,Authentication a){
        if(!fileIds.isEmpty()){
            for(Long fileId:fileIds){
                Map<String,Object> f=one("SELECT id,uploaded_by FROM erp_file_object WHERE id=? FOR UPDATE",fileId);
                if(!(f.get("uploaded_by") instanceof Number n)||n.longValue()!=actor(a))
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN,"只能关联自己上传的文件");
                jdbc.update("INSERT INTO erp_contract_file(contract_id,file_id,file_type,created_by) VALUES(?,?,'contract',?)",id,fileId,actor(a));
            }
        }
    }
    private List<String> readContractServiceTypes(Map<String,Object> body){
        Object raw=body.get("serviceTypes");LinkedHashSet<String> types=new LinkedHashSet<>();
        if(raw instanceof Collection<?> values){for(Object value:values){if(value==null||value.toString().isBlank())continue;String type=value.toString().strip();ContractProjectCreation.requireType(type);types.add(type);}}
        else if(body.get("serviceType")!=null){String type=body.get("serviceType").toString().trim();ContractProjectCreation.requireType(type);types.add(type);}
        if(types.isEmpty())throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"至少选择一种消防服务类型");return List.copyOf(types);
    }
    private String optionalText(Map<String,Object>b,String key){
        Object value=b.get(key);
        if(value==null)return null;
        String text=value.toString().strip();
        return text.isEmpty()?null:text;
    }
    @PutMapping("/contracts/{id}") @PreAuthorize("hasAuthority('contract:write')") @Transactional
    public Map<String,Object> updateContract(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a) {
        BusinessInput.checkText(b);
        var files=BusinessInput.files(b,a);
        Map<String,Object> current=one("SELECT * FROM erp_contract WHERE id=? FOR UPDATE",id);
        if(current.get("cancelled_at")!=null)throw new ResponseStatusException(HttpStatus.CONFLICT,"已注销合同不能编辑");
        validateContractFields(b,current);
        boolean pending=current.get("blank_batch")!=null && current.get("blank_returned_at")==null;
        if(pending!=Boolean.TRUE.equals(b.get("returnBlank")))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"合同登记状态已变化，请刷新后重新核对");
        if(pending){
            if(optionalLong(b,"customerId")==null || required(b,"title").equals(current.get("title")))
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"寄回登记请填写正式合同名称并选择甲方");
            jdbc.update("UPDATE erp_contract SET status='active',blank_returned_at=CURRENT_TIMESTAMP WHERE id=?",id);
        }
        attachFiles(id,files,a);
        if(b.containsKey("title"))required(b,"title");
        Long owner=optionalLong(b,"ownerEmployeeId");
        if(b.containsKey("ownerEmployeeId")&&owner!=null)one("SELECT id FROM erp_employee WHERE id=?",owner);
        if(b.containsKey("serviceType")||b.containsKey("serviceTypes"))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"合同服务类型决定合同编号，创建后不能修改");
        Long customer=b.containsKey("customerId")?optionalLong(b,"customerId"):(current.get("customer_id") instanceof Number n?n.longValue():null);
        if(b.containsKey("customerId")&&customer!=null&&!Objects.equals(customer,optionalLong(current,"customer_id")))
            one("SELECT id FROM erp_customer WHERE id=? AND status='active'",customer);
        jdbc.update("UPDATE erp_contract SET title=COALESCE(?,title),contract_type=COALESCE(?,contract_type),amount=COALESCE(CAST(? AS numeric),amount),currency=COALESCE(?,currency),notes=COALESCE(?,notes) WHERE id=?",
            b.get("title"),b.get("contractType"),b.get("amount"),b.get("currency"),b.get("notes"),id);
        if(b.containsKey("customerId"))jdbc.update("UPDATE erp_contract SET customer_id=? WHERE id=?",customer,id);
        if(b.containsKey("ownerEmployeeId"))jdbc.update("UPDATE erp_contract SET owner_employee_id=? WHERE id=?",owner,id);
        if(b.containsKey("externalContractNo"))jdbc.update("UPDATE erp_contract SET external_contract_no=? WHERE id=?",optionalText(b,"externalContractNo"),id);
        if(b.containsKey("customerId"))ContractProjectCreation.syncCustomerForContract(jdbc,id,customer);
        ContractProjectCreation.createForContract(jdbc,id,actor(a));
        return one("SELECT ct.*,c.name customer_name FROM erp_contract ct LEFT JOIN erp_customer c ON c.id=ct.customer_id WHERE ct.id=?",id);
    }

    @PostMapping("/contracts/{id}/ensure-projects") @PreAuthorize("hasAuthority('contract:write')") @Transactional
    public Map<String,Object> ensureContractProjects(@PathVariable long id,Authentication a) {
        one("SELECT id FROM erp_contract WHERE id=? FOR UPDATE",id);
        List<Long> ids=ContractProjectCreation.createForContract(jdbc,id,actor(a));
        Map<String,Object> result=new LinkedHashMap<>();result.put("projectIds",ids);result.put("projectCount",ids.size());return result;
    }

    @GetMapping("/project-candidates") @PreAuthorize("hasAuthority('project:read')")
    public List<Map<String,Object>> projectCandidates(){
        return jdbc.queryForList("""
            SELECT """ + " " + ProjectServiceNumbers.PROJECTION + """
            ,p.id,p.name,p.project_no,p.service_type,p.customer_id,c.name customer_name,
                   p.contract_id IS NOT NULL OR EXISTS(
                       SELECT 1 FROM erp_contract_project cp WHERE cp.project_id=p.id
                   ) AS linked
            FROM erp_project p LEFT JOIN erp_customer c ON c.id=p.customer_id
            ORDER BY p.id DESC
            """);
    }

    @GetMapping("/project-partners") @PreAuthorize("hasAuthority('partner:read')")
    public List<Map<String,Object>> projectPartners(){
        return jdbc.queryForList("SELECT id,name FROM erp_partner ORDER BY name,id");
    }

    public List<Map<String,Object>> projects(String q, String status, String serviceType,
                                              String excludeServiceType, String delivery,
                                              String partnerId, Authentication a) {
        return projects(q, status, serviceType, excludeServiceType, delivery, "", "", partnerId, a);
    }

    @GetMapping("/projects") @PreAuthorize("hasAuthority('project:read')")
    public List<Map<String,Object>> projects(@RequestParam(defaultValue="") String q,
                                              @RequestParam(defaultValue="") String status,
                                              @RequestParam(defaultValue="") String serviceType,
                                              @RequestParam(defaultValue="") String excludeServiceType,
                                              @RequestParam(defaultValue="") String delivery,
                                              @RequestParam(defaultValue="") String deliveryStart,
                                              @RequestParam(defaultValue="") String deliveryEnd,
                                              @RequestParam(defaultValue="") String partnerId, Authentication a) {
        return projectsQuery(q, status, serviceType, excludeServiceType, delivery, deliveryStart, deliveryEnd, partnerId, a).candidates(jdbc);
    }
    @GetMapping("/projects/page") @PreAuthorize("hasAuthority('project:read')")
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> projectsPage(@RequestParam(defaultValue="") String q,
                                              @RequestParam(defaultValue="") String status,
                                              @RequestParam(defaultValue="") String serviceType,
                                              @RequestParam(defaultValue="") String excludeServiceType,
                                              @RequestParam(defaultValue="") String delivery,
                                              @RequestParam(defaultValue="") String deliveryStart,
                                              @RequestParam(defaultValue="") String deliveryEnd,
                                              @RequestParam(defaultValue="") String partnerId, Authentication a, @RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int pageSize) {
        return projectsQuery(q, status, serviceType, excludeServiceType, delivery, deliveryStart, deliveryEnd, partnerId, a).page(jdbc,page,pageSize);
    }
    private DirectoryQuery projectsQuery(String q,
                                              String status,
                                              String serviceType,
                                              String excludeServiceType,
                                              String delivery,
                                              String deliveryStart,
                                              String deliveryEnd,
                                              String partnerId, Authentication a) {
        if(!Set.of("","registered","unregistered").contains(delivery))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"交付登记筛选无效");
        java.sql.Date startDate=parseOptionalDate(deliveryStart,"交付开始日期无效");
        java.sql.Date endDate=parseOptionalDate(deliveryEnd,"交付结束日期无效");
        if(startDate!=null&&endDate!=null&&startDate.toLocalDate().isAfter(endDate.toLocalDate()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"交付开始日期不能晚于结束日期");
        String startStr=startDate==null?"":startDate.toString();
        String endStr=endDate==null?"":endDate.toString();
        if(!partnerId.isEmpty()&&!hasAuthority(a,"partner:read"))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"无权按中间人筛选");
        if(!partnerId.isEmpty()&&!"none".equals(partnerId)&&!partnerId.matches("[1-9][0-9]{0,18}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"中间人筛选无效");
        if(!serviceType.isBlank()) ContractProjectCreation.requireType(serviceType);
        if(!excludeServiceType.isBlank()) ContractProjectCreation.requireType(excludeServiceType);
        String term="%"+DirectoryQuery.keyword(q)+"%";
        StringBuilder sql=new StringBuilder("""
          SELECT """ + " " + ProjectServiceNumbers.PROJECTION + """
                 ,p.*,c.name customer_name,ct.contract_no,e.full_name manager_name,t.full_name technical_lead_name,
                 delivery.total delivery_count,service_delivery.service_total,service_delivery.registered_service_total
          FROM erp_project p LEFT JOIN erp_customer c ON c.id=p.customer_id LEFT JOIN erp_contract ct ON ct.id=p.contract_id
          LEFT JOIN LATERAL (
            SELECT count(*) total
            FROM erp_project_delivery WHERE project_id=p.id AND (?='' OR service_type=?)
          ) delivery ON true
          LEFT JOIN LATERAL (
            SELECT count(*) service_total,count(*) FILTER (WHERE EXISTS(
                SELECT FROM erp_project_delivery d WHERE d.project_id=s.project_id AND d.service_type=s.service_type
            )) registered_service_total
            FROM erp_project_service_number s WHERE s.project_id=p.id AND (?='' OR s.service_type=?)
          ) service_delivery ON true
          LEFT JOIN erp_employee e ON e.id=p.manager_employee_id
          LEFT JOIN erp_employee t ON t.id=p.technical_lead_employee_id
          WHERE (?='' OR p.name ILIKE ? OR EXISTS(SELECT FROM erp_project_service_number s WHERE s.project_id=p.id AND s.project_no ILIKE ?) OR COALESCE(p.external_project_no,'') ILIKE ? OR COALESCE(c.name,'') ILIKE ?)
            AND (?='' OR p.status=?)
            AND (?='' OR EXISTS(SELECT FROM erp_project_service_number s WHERE s.project_id=p.id AND s.service_type=?))
            AND (?='' OR NOT EXISTS(SELECT FROM erp_project_service_number s WHERE s.project_id=p.id AND s.service_type=?))
            AND (?='' OR (service_delivery.service_total>0 AND service_delivery.registered_service_total=service_delivery.service_total)=(?='registered'))
          """);
        java.util.List<Object> args=new java.util.ArrayList<>(java.util.List.of(
            serviceType,serviceType,serviceType,serviceType,DirectoryQuery.keyword(q),term,term,term,term,status,status,serviceType,serviceType,excludeServiceType,excludeServiceType,delivery,delivery
        ));
        if(startDate!=null||endDate!=null){
            sql.append(" AND EXISTS (SELECT 1 FROM erp_project_delivery d WHERE d.project_id=p.id AND (?='' OR d.service_type=?)");
            args.add(serviceType);args.add(serviceType);
            if(startDate!=null){sql.append(" AND d.registered_on>=?");args.add(startDate);}
            if(endDate!=null){sql.append(" AND d.registered_on<=?");args.add(endDate);}
            sql.append(")");
        }
        sql.append(" AND (?='' OR COALESCE(p.partner_id::text,'none')=?)");
        args.add(partnerId);args.add(partnerId);
        return new DirectoryQuery(sql.toString(),"p.id DESC",args.toArray());
    }
    private static java.sql.Date parseOptionalDate(String raw,String message){
        if(raw==null||raw.isBlank())return null;
        try{return java.sql.Date.valueOf(BusinessInput.date(raw.strip()));}
        catch(java.time.format.DateTimeParseException e){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,message);}
    }
    private void saveTechnicalFields(long id,String service,Map<String,Object> body,Authentication a){
        if("maintenance".equals(service))return;
        if(body.containsKey("areaSqm")){
            String raw=optionalText(body,"areaSqm");
            if(raw!=null&&!raw.matches("[0-9]{1,12}([.][0-9]{1,2})?"))
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"面积应为非负数，最多12位整数、2位小数");
            jdbc.update("UPDATE erp_project SET area_sqm=? WHERE id=?",raw==null?null:new BigDecimal(raw),id);
        }
        if(body.containsKey("partnerId")){
            if(!hasAuthority(a,"partner:read"))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"无权选择中间人");
            Long partner;
            try{partner=optionalLong(body,"partnerId");}
            catch(NumberFormatException ex){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"中间人编号无效");}
            if(partner!=null)one("SELECT id FROM erp_partner WHERE id=?",partner);
            jdbc.update("UPDATE erp_project SET partner_id=? WHERE id=?",partner,id);
        }
    }

    @PostMapping("/projects") @PreAuthorize("hasAuthority('project:write')") @Transactional
    public Map<String,Object> createProject(@RequestBody Map<String,Object>b,Authentication a) {
        BusinessInput.checkText(b);
        String name=required(b,"name");
        String externalProjectNo=optionalText(b,"externalProjectNo");
        if(externalProjectNo!=null&&externalProjectNo.length()>160)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"其他项目编号不能超过160个字符");
        Long customer=optionalLong(b,"customerId");
        if(customer!=null) one("SELECT id FROM erp_customer WHERE id=? AND status='active'",customer);
        Long contract=optionalLong(b,"contractId");
        List<String> selected=b.containsKey("serviceTypes")?ProjectServiceNumbers.read(b.get("serviceTypes")):null;
        String service=selected==null?val(b,"serviceType","other"):selected.get(0);
        if(contract!=null) {
            Map<String,Object> ct=one("SELECT id,customer_id,service_type FROM erp_contract WHERE id=? AND cancelled_at IS NULL AND (blank_batch IS NULL OR blank_returned_at IS NOT NULL) FOR UPDATE",contract);
            Long contractCustomer=optionalLong(ct,"customer_id");
            if(customer==null) customer=contractCustomer;
            else if(contractCustomer==null) {
                jdbc.update("UPDATE erp_contract SET customer_id=? WHERE id=?",customer,contract);
                ContractProjectCreation.syncCustomerForContract(jdbc,contract,customer);
            } else if(!customer.equals(contractCustomer)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"合同与项目必须属于同一甲方");
            }
            List<String> contractServices=jdbc.queryForList("SELECT service_type FROM erp_contract_service WHERE contract_id=? ORDER BY service_type",String.class,contract);
            if(contractServices.isEmpty()&&!"comprehensive".equals(ct.get("service_type")))contractServices=List.of(ct.get("service_type").toString());
            if(selected!=null) {
                if(!contractServices.containsAll(selected))throw ProjectServiceNumbers.bad("所选项目服务必须全部属于该合同");
            } else if(!b.containsKey("serviceType")){if(contractServices.size()!=1)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"综合服务合同创建项目时必须指定项目服务类型");service=contractServices.get(0);}
            else if(!contractServices.contains(service))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"项目服务类型不属于该合同");
        }
        ContractProjectCreation.requireType(service);
        java.time.LocalDate start=contractDate(b,Map.of(),"plannedStart","planned_start"),end=contractDate(b,Map.of(),"plannedEnd","planned_end");
        if(start!=null&&end!=null&&end.isBefore(start))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"项目结束日期不能早于开始日期");
        Long manager=optionalLong(b,"managerEmployeeId"),technical=optionalLong(b,"technicalLeadEmployeeId");
        if(manager!=null)requireEngineer(manager);if(technical!=null)requireEngineer(technical);
        if(manager!=null&&manager.equals(technical))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"项目负责人和技术负责人必须是不同人员");
        if(selected==null)selected=List.of(service);
        if(contract!=null)ProjectServiceNumbers.requireUnoccupied(jdbc,contract,0L,selected);
        var reservations=ProjectServiceNumbers.lockNumbers(jdbc,b,selected,actor(a));
        var reservation=reservations.get(service);
        jdbc.update("INSERT INTO erp_project(project_no,external_project_no,name,contract_id,customer_id,description,manager_employee_id,technical_lead_employee_id,planned_start,planned_end,service_type,progress,status) VALUES(?,?,?,?,?,?,?,?,?,?,?,0,'planned')",
            reservation.number(),externalProjectNo,name,contract,customer,b.get("description"),manager,technical,start,end,service);
        long id=jdbc.queryForObject("SELECT lastval()",Long.class);
        saveTechnicalFields(id,service,b,a);
        if(contract!=null) jdbc.update("INSERT INTO erp_contract_project(contract_id,project_id,relation_type) VALUES(?,?,'service')",contract,id);
        jdbc.update("INSERT INTO erp_project_log(project_id,actor_identity_id,log_type,content) VALUES(?,?,'created',?)",id,actor(a),"项目已创建");
        ProjectServiceNumbers.consume(jdbc,id,contract,actor(a),reservation);
        for(String t:selected)if(!t.equals(service))ProjectServiceNumbers.add(jdbc,id,contract,actor(a),reservations.get(t));
        var result=new LinkedHashMap<>(one("SELECT * FROM erp_project WHERE id=?",id));
        result.put("serviceNumbers",ProjectServiceNumbers.rows(jdbc,id));
        return result;
    }

    @PutMapping("/projects/{id}") @PreAuthorize("hasAuthority('project:write')") @Transactional
    public Map<String,Object> updateProject(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a) {
        BusinessInput.checkText(b);
        Map<String,Object> existing=one("SELECT * FROM erp_project WHERE id=? FOR UPDATE",id);
        if(b.containsKey("serviceTypes")||(b.containsKey("serviceType")&&!Objects.equals(b.get("serviceType"),existing.get("service_type")))||b.containsKey("numberReservationIds"))
            throw ProjectServiceNumbers.bad("项目编号不能通过编辑替换，请使用追加服务");
        saveTechnicalFields(id,existing.get("service_type").toString(),b,a);
        String name=b.containsKey("name")?required(b,"name"):Objects.toString(existing.get("name"),"");
        Object description=b.containsKey("description")?optionalText(b,"description"):existing.get("description");
        String status=b.get("status")==null?null:b.get("status").toString().trim();
        if("completed".equals(status)&&!"completed".equals(existing.get("status"))&&ProjectServiceNumbers.pendingMulti(jdbc,id))
            throw ProjectServiceNumbers.conflict("各项服务全部交付后才能完结项目");
        if(status!=null&&!Set.of("planned","in_progress","paused","completed","cancelled").contains(status))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"项目状态无效");
        Long manager=b.containsKey("managerEmployeeId")?optionalLong(b,"managerEmployeeId"):optionalLong(existing,"manager_employee_id");
        Long technical=b.containsKey("technicalLeadEmployeeId")?optionalLong(b,"technicalLeadEmployeeId"):optionalLong(existing,"technical_lead_employee_id");
        if(manager!=null)requireEngineer(manager);if(technical!=null)requireEngineer(technical);
        if(manager!=null&&manager.equals(technical))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"项目负责人和技术负责人必须是不同人员");
        Long customer=b.containsKey("customerId")?optionalLong(b,"customerId"):optionalLong(existing,"customer_id");
        if(b.containsKey("customerId")&&customer!=null&&!Objects.equals(customer,optionalLong(existing,"customer_id")))
            one("SELECT id FROM erp_customer WHERE id=? AND status='active'",customer);
        BigDecimal progress=b.get("progress")==null?null:BusinessInput.decimal(b.get("progress"),3);
        if(progress!=null&&progress.compareTo(BigDecimal.valueOf(100))==0&&ProjectServiceNumbers.pendingMulti(jdbc,id))
            throw ProjectServiceNumbers.conflict("各项服务全部交付后进度才能达到 100%");
        if(progress!=null&&(progress.compareTo(BigDecimal.ZERO)<0||progress.compareTo(BigDecimal.valueOf(100))>0))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"进度必须在 0 到 100 之间");
        jdbc.update("UPDATE erp_project SET name=?,description=?,progress=COALESCE(?,progress),status=COALESCE(?,status),manager_employee_id=?,technical_lead_employee_id=? WHERE id=?",
            name,description,progress,status,manager,technical,id);
        if(b.containsKey("externalProjectNo")){
            String extNo=optionalText(b,"externalProjectNo");
            if(extNo!=null&&extNo.length()>160)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"其他项目编号不能超过160个字符");
            jdbc.update("UPDATE erp_project SET external_project_no=? WHERE id=?",extNo,id);
        }
        if(b.containsKey("customerId")){
            jdbc.update("UPDATE erp_project SET customer_id=? WHERE id=?",customer,id);
            ContractProjectCreation.syncCustomerForProject(jdbc,id,customer);
        }
        if(b.containsKey("plannedStart")||b.containsKey("plannedEnd")){
            java.time.LocalDate start=contractDate(b,existing,"plannedStart","planned_start"),end=contractDate(b,existing,"plannedEnd","planned_end");
            if(start!=null&&end!=null&&end.isBefore(start))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"项目结束日期不能早于开始日期");
            jdbc.update("UPDATE erp_project SET planned_start=?,planned_end=? WHERE id=?",start,end,id);
        }
        jdbc.update("INSERT INTO erp_project_log(project_id,actor_identity_id,log_type,content) VALUES(?,?,'updated',?)",id,actor(a),val(b,"log","项目资料更新"));
        return project(id);
    }

    // The legacy import tagged card supplements as "other" with this reserved title prefix.
    static final String CONTRACT_ATTACHMENT =
        "(cf.file_type='contract' OR (cf.file_type='other' AND COALESCE(cf.title,'') NOT LIKE '旧版维保卡 %'))";

    @GetMapping("/contracts/{id}") @PreAuthorize("hasAuthority('contract:read')")
    public Map<String,Object> contract(@PathVariable long id) {
        Map<String,Object> result=new LinkedHashMap<>(one("SELECT ct.*,c.name customer_name,e.full_name owner_name FROM erp_contract ct LEFT JOIN erp_customer c ON c.id=ct.customer_id LEFT JOIN erp_employee e ON e.id=ct.owner_employee_id WHERE ct.id=?",id));
        result.put("serviceTypes",jdbc.queryForList("SELECT service_type FROM erp_contract_service WHERE contract_id=? ORDER BY service_type",String.class,id));
        result.put("partners",jdbc.queryForList("SELECT p.id,p.name,cp.share_percent,cp.notes FROM erp_contract_partner cp JOIN erp_partner p ON p.id=cp.partner_id WHERE cp.contract_id=? ORDER BY p.name",id));
        result.put("numberLogs",ContractNumberController.logs(jdbc,id));
        result.put("projects",jdbc.queryForList("""
            SELECT """ + " " + ProjectServiceNumbers.PROJECTION + """
            ,p.id,p.project_no,p.name,p.status,p.service_type,cp.relation_type
            FROM erp_project p LEFT JOIN erp_contract_project cp ON cp.project_id=p.id AND cp.contract_id=?
            WHERE cp.contract_id IS NOT NULL OR p.contract_id=?
              OR p.id IN (SELECT project_id FROM erp_maintenance_project WHERE current_contract_id=?
                         UNION SELECT project_id FROM erp_maintenance_visit WHERE contract_id=?)
            ORDER BY p.id DESC
            """,id,id,id,id));
        result.put("files",jdbc.queryForList("SELECT cf.id,cf.file_id,cf.file_type,cf.title,f.original_name,f.byte_size,f.sha256 FROM erp_contract_file cf JOIN erp_file_object f ON f.id=cf.file_id WHERE cf.contract_id=? AND "+CONTRACT_ATTACHMENT+" ORDER BY cf.id DESC",id));
        return result;
    }

    @GetMapping("/projects/{id}") @PreAuthorize("hasAuthority('project:read')")
    public Map<String,Object> project(@PathVariable long id) {
        Map<String,Object> result=new LinkedHashMap<>(one("SELECT "+ProjectServiceNumbers.PROJECTION+",p.*,c.name customer_name,ct.contract_no,ct.title contract_title,e.full_name manager_name,t.full_name technical_lead_name FROM erp_project p LEFT JOIN erp_customer c ON c.id=p.customer_id LEFT JOIN erp_contract ct ON ct.id=p.contract_id LEFT JOIN erp_employee e ON e.id=p.manager_employee_id LEFT JOIN erp_employee t ON t.id=p.technical_lead_employee_id WHERE p.id=?",id));
        result.put("serviceNumbers",ProjectServiceNumbers.rows(jdbc,id));
        result.put("contracts",jdbc.queryForList("SELECT c.id,c.contract_no,c.title,c.service_type,c.status,cp.relation_type FROM erp_contract_project cp JOIN erp_contract c ON c.id=cp.contract_id WHERE cp.project_id=? ORDER BY c.id DESC",id));
        result.put("members",members(id)); result.put("milestones",milestones(id)); result.put("logs",logs(id)); return result;
    }

    @PutMapping("/projects/{id}/members/{employeeId}") @PreAuthorize("hasAuthority('project:write')") @Transactional
    public void updateMember(@PathVariable long id,@PathVariable long employeeId,@RequestBody Map<String,Object>b,Authentication a) {
        BusinessInput.checkText(b);
        int changed=jdbc.update("UPDATE erp_project_member SET member_role=? WHERE project_id=? AND employee_id=?",b.get("role"),id,employeeId);
        if(changed==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"项目成员不存在");
        
    }
    @DeleteMapping("/projects/{id}/members/{employeeId}") @PreAuthorize("hasAuthority('project:write')") @Transactional
    public void removeMember(@PathVariable long id,@PathVariable long employeeId,Authentication a) {
        int changed=jdbc.update("DELETE FROM erp_project_member WHERE project_id=? AND employee_id=?",id,employeeId);
        if(changed==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"项目成员不存在");
        
    }
    @PutMapping("/milestones/{id}") @PreAuthorize("hasAuthority('project:write')") @Transactional
    public Map<String,Object> updateMilestone(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a) {
        BusinessInput.checkText(b);
        one("SELECT id FROM erp_project_milestone WHERE id=?",id);
        jdbc.update("UPDATE erp_project_milestone SET title=COALESCE(?,title),description=COALESCE(?,description),due_on=COALESCE(?,due_on),sort_order=COALESCE(?,sort_order) WHERE id=?",
            b.get("title"),b.get("description"),contractDate(b,Map.of(),"dueOn","due_on"),BusinessInput.order(b.get("sortOrder")),id);
         return one("SELECT * FROM erp_project_milestone WHERE id=?",id);
    }
    @PutMapping("/milestones/{id}/skip") @PreAuthorize("hasAuthority('project:write')") @Transactional
    public Map<String,Object> skipMilestone(@PathVariable long id,Authentication a) {
        Map<String,Object> m=one("SELECT * FROM erp_project_milestone WHERE id=?",id);
        jdbc.update("UPDATE erp_project_milestone SET status='skipped' WHERE id=?",id);
        
        return one("SELECT * FROM erp_project_milestone WHERE id=?",id);
    }

    @PostMapping("/projects/{id}/members") @PreAuthorize("hasAuthority('project:write')") @Transactional
    public void addMember(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a) {
        BusinessInput.checkText(b);
        one("SELECT id FROM erp_project WHERE id=?",id); long employee=BusinessInput.id(required(b,"employeeId")); one("SELECT id FROM erp_employee WHERE id=?",employee);
        jdbc.update("INSERT INTO erp_project_member(project_id,employee_id,member_role) VALUES(?,?,?) ON CONFLICT (project_id,employee_id) DO UPDATE SET member_role=EXCLUDED.member_role",id,employee,b.get("role"));
        
    }
    @GetMapping("/projects/{id}/members") @PreAuthorize("hasAuthority('project:read')")
    public List<Map<String,Object>> members(@PathVariable long id) {
        return jdbc.queryForList("SELECT e.id,e.full_name,pm.member_role FROM erp_project_member pm JOIN erp_employee e ON e.id=pm.employee_id WHERE pm.project_id=? ORDER BY e.full_name",id);
    }
    @PostMapping("/projects/{id}/milestones") @PreAuthorize("hasAuthority('project:write')") @Transactional
    public Map<String,Object> addMilestone(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a) {
        BusinessInput.checkText(b);
        one("SELECT id FROM erp_project WHERE id=?",id); String title=required(b,"title");
        jdbc.update("INSERT INTO erp_project_milestone(project_id,title,description,due_on,sort_order) VALUES(?,?,?,?,?)",id,title,b.get("description"),contractDate(b,Map.of(),"dueOn","due_on"),b.get("sortOrder")==null?0:BusinessInput.order(b.get("sortOrder")));
        long mid=jdbc.queryForObject("SELECT lastval()",Long.class); 
        return one("SELECT * FROM erp_project_milestone WHERE id=?",mid);
    }
    @GetMapping("/projects/{id}/milestones") @PreAuthorize("hasAuthority('project:read')")
    public List<Map<String,Object>> milestones(@PathVariable long id) { return jdbc.queryForList("SELECT * FROM erp_project_milestone WHERE project_id=? ORDER BY sort_order,id",id); }
    @PutMapping("/milestones/{id}/complete") @PreAuthorize("hasAuthority('project:write')") @Transactional
    public Map<String,Object> completeMilestone(@PathVariable long id,Authentication a) {
        Map<String,Object> m=one("SELECT * FROM erp_project_milestone WHERE id=?",id);
        jdbc.update("UPDATE erp_project_milestone SET status='completed',completed_at=CURRENT_TIMESTAMP(3) WHERE id=?",id);
        
        return one("SELECT * FROM erp_project_milestone WHERE id=?",id);
    }
    @GetMapping("/projects/{id}/logs") @PreAuthorize("hasAuthority('project:read')")
    public List<Map<String,Object>> logs(@PathVariable long id) {
        return jdbc.queryForList("SELECT l.*,i.display_name actor_name FROM erp_project_log l LEFT JOIN erp_identity i ON i.id=l.actor_identity_id WHERE l.project_id=? ORDER BY l.id DESC LIMIT 100",id);
    }
}

final class BusinessInput {
    private BusinessInput(){}

    static void checkText(Map<String,Object> body){
        for(Object value:body.values()) if(value instanceof String text) DirectoryQuery.checkText(text);
    }

    static long id(Object value){
        try{
            long id=Long.parseLong(Objects.toString(value,"").strip());
            if(id>0)return id;
        }catch(NumberFormatException ignored){}
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"编号必须为正整数");
    }

    static Set<Long> ids(Object raw){
        Set<Long> result=new TreeSet<>();
        if(raw==null)return result;
        if(!(raw instanceof Collection<?> values))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"编号列表格式错误");
        for(Object value:values)result.add(id(value));
        return result;
    }

    static Set<Long> files(Map<String,Object> body,Authentication a){
        Set<Long> files=ids(body.get("fileIds"));
        Object single=body.get("fileId");
        if(single!=null&&!single.toString().isBlank())files.add(id(single));
        if(!files.isEmpty())requireUpload(a);
        return files;
    }

    static void requireUpload(Authentication a){
        if(a==null||a.getAuthorities().stream().noneMatch(x->"file:upload".equals(x.getAuthority())))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"没有上传合同文件权限");
    }

    static Integer order(Object value){
        try{return value==null?null:Integer.valueOf(value.toString());}
        catch(NumberFormatException e){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"排序值必须为整数");}
    }

    static LocalDate date(String raw){
        LocalDate date=LocalDate.parse(raw);
        if(date.getYear()<1||date.getYear()>9999)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"日期年份超出范围");
        return date;
    }

    static BigDecimal decimal(Object raw,int digits){
        try{
            BigDecimal value=new BigDecimal(raw.toString());
            if(value.signum()>=0 && value.scale()<=2 && (long)value.precision()-value.scale()<=digits)return value;
        }catch(NumberFormatException ignored){}
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"数值无效或超出范围，最多两位小数");
    }
}
