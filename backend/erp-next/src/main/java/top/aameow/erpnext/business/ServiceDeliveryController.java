package top.aameow.erpnext.business;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.auth.CurrentUser;

import java.math.BigDecimal;
import java.util.*;

@RestController
@RequestMapping("/api/business")
public class ServiceDeliveryController {
    private final JdbcTemplate jdbc;
    public ServiceDeliveryController(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    private long actor(Authentication a) { return ((CurrentUser)a.getPrincipal()).id(); }
    private String req(Map<String,Object>b,String k) {
        Object v=b.get(k); if(v==null||v.toString().isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,k+" 不能为空"); return v.toString().trim();
    }
    private BigDecimal decimal(Object raw) {
        try { return new BigDecimal(raw.toString().trim()); }
        catch(NumberFormatException e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请输入有效的金额或进度"); }
    }
    private String val(Map<String,Object>b,String k,String d) { Object v=b.get(k); return v==null?d:v.toString(); }
    private Long opt(Map<String,Object>b,String k) { Object v=b.get(k); return v==null||v.toString().isBlank()?null:ServiceInput.id(v); }
    private Map<String,Object> one(String sql,Object...args) {
        List<Map<String,Object>> rows=jdbc.queryForList(sql,args); if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"记录不存在"); return rows.get(0);
    }

    @PostMapping("/contracts/{id}/amendments") @PreAuthorize("hasAuthority('contract:write')") @Transactional
    public Map<String,Object> addAmendment(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a) {
        Map<String,Object> ct=one("SELECT id,amount,status FROM erp_contract WHERE id=? FOR UPDATE",id);
        if(!Set.of("active","completed").contains(ct.get("status").toString())) throw new ResponseStatusException(HttpStatus.CONFLICT,"仅履行中或已完成合同允许登记变更");
        BigDecimal previous=(BigDecimal)ct.get("amount"), revised=decimal(req(b,"revisedAmount"));
        if(revised.signum()<0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"变更金额不能为负数");
        String no=req(b,"amendmentNo"),title=req(b,"title"),summary=req(b,"changeSummary");
        jdbc.update("INSERT INTO erp_contract_amendment(contract_id,amendment_no,title,change_summary,previous_amount,revised_amount,effective_on,created_by) VALUES(?,?,?,?,?,?,?,?)",id,no,title,summary,previous,revised,ServiceInput.date(b.get("effectiveOn")),actor(a));
        long aid=jdbc.queryForObject("SELECT lastval()",Long.class); 
        return one("SELECT * FROM erp_contract_amendment WHERE id=?",aid);
    }
    @GetMapping("/contracts/{id}/amendments") @PreAuthorize("hasAuthority('contract:read')")
    public List<Map<String,Object>> amendments(@PathVariable long id) {
        one("SELECT id FROM erp_contract WHERE id=?",id); return jdbc.queryForList("SELECT * FROM erp_contract_amendment WHERE contract_id=? ORDER BY id DESC",id);
    }
    @PutMapping("/amendments/{id}/approve") @PreAuthorize("hasAuthority('contract:write')") @Transactional
    public Map<String,Object> approveAmendment(@PathVariable long id,Authentication a) {
        Map<String,Object> x=one("SELECT * FROM erp_contract_amendment WHERE id=? FOR UPDATE",id);
        if(!"draft".equals(x.get("status"))) throw new ResponseStatusException(HttpStatus.CONFLICT,"只有草稿变更可以审批");
        Map<String,Object> current=one("SELECT amount,status FROM erp_contract WHERE id=? FOR UPDATE",x.get("contract_id"));
        if(!Set.of("active","completed").contains(current.get("status").toString()) || ((BigDecimal)current.get("amount")).compareTo((BigDecimal)x.get("previous_amount"))!=0) throw new ResponseStatusException(HttpStatus.CONFLICT,"合同已变化，请重新登记变更");
        jdbc.update("UPDATE erp_contract_amendment SET status='approved' WHERE id=?",id);
        jdbc.update("UPDATE erp_contract SET amount=? WHERE id=?",x.get("revised_amount"),x.get("contract_id"));
        
        return one("SELECT * FROM erp_contract_amendment WHERE id=?",id);
    }

    @GetMapping("/projects/{id}/issues") @PreAuthorize("hasAuthority('project:read')")
    public List<Map<String,Object>> issues(@PathVariable long id) {
        one("SELECT id FROM erp_project WHERE id=?",id);
        return jdbc.queryForList("SELECT i.*,e.full_name owner_name FROM erp_project_issue i LEFT JOIN erp_employee e ON e.id=i.owner_employee_id WHERE i.project_id=? ORDER BY CASE i.status WHEN 'open' THEN 1 WHEN 'in_progress' THEN 2 WHEN 'resolved' THEN 3 WHEN 'closed' THEN 4 ELSE 5 END,i.due_on",id);
    }
    @PostMapping("/projects/{id}/issues") @PreAuthorize("hasAuthority('project:write')") @Transactional
    public Map<String,Object> createIssue(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a) {
        one("SELECT id FROM erp_project WHERE id=?",id); Long owner=opt(b,"ownerEmployeeId"); if(owner!=null) one("SELECT id FROM erp_employee WHERE id=?",owner);
        String title=req(b,"title"),severity=val(b,"severity","medium");
        if(!Set.of("low","medium","high","critical").contains(severity)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"无效严重级别");
        jdbc.update("INSERT INTO erp_project_issue(project_id,title,description,severity,owner_employee_id,due_on) VALUES(?,?,?,?,?,?)",id,title,b.get("description"),severity,owner,ServiceInput.date(b.get("dueOn")));
        long issueId=jdbc.queryForObject("SELECT lastval()",Long.class); 
        return one("SELECT * FROM erp_project_issue WHERE id=?",issueId);
    }
    @PutMapping("/issues/{id}") @PreAuthorize("hasAuthority('project:write')") @Transactional
    public Map<String,Object> updateIssue(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a) {
        var issue=one("SELECT status FROM erp_project_issue WHERE id=? FOR UPDATE",id);
        if(b.get("title")!=null)req(b,"title");
        if(b.get("severity")!=null&&!Set.of("low","medium","high","critical").contains(b.get("severity")))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"无效严重级别");
        if(b.get("status")==null&&Set.of("resolved","closed").contains(issue.get("status"))&&b.get("resolution")!=null)
            req(b,"resolution");
        Long owner=opt(b,"ownerEmployeeId");
        if(owner!=null)one("SELECT id FROM erp_employee WHERE id=?",owner);
        String status=b.get("status")==null?null:b.get("status").toString();
        if(status!=null&&!Set.of("open","in_progress","resolved","closed").contains(status)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"无效整改状态");
        if(status!=null&&Set.of("resolved","closed").contains(status)&&(b.get("resolution")==null||b.get("resolution").toString().isBlank())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"关闭整改项必须填写处理结果");
        jdbc.update("UPDATE erp_project_issue SET title=COALESCE(?,title),description=COALESCE(?,description),severity=COALESCE(?,severity),owner_employee_id=COALESCE(?,owner_employee_id),due_on=COALESCE(?,due_on),status=COALESCE(?,status),resolution=COALESCE(?,resolution),closed_at=CASE WHEN COALESCE(?,status) IN ('resolved','closed') THEN COALESCE(closed_at,CURRENT_TIMESTAMP(3)) WHEN CAST(? AS text) IS NOT NULL THEN NULL ELSE closed_at END WHERE id=?",b.get("title"),b.get("description"),b.get("severity"),owner,ServiceInput.date(b.get("dueOn")),status,b.get("resolution"),status,status,id);
         return one("SELECT * FROM erp_project_issue WHERE id=?",id);
    }

    @GetMapping("/projects/{id}/work-packages") @PreAuthorize("hasAuthority('service:read')")
    public List<Map<String,Object>> workPackages(@PathVariable long id) {
        one("SELECT id FROM erp_project WHERE id=?",id);
        return jdbc.queryForList("SELECT w.*,e.full_name assignee_name FROM erp_service_work_package w LEFT JOIN erp_employee e ON e.id=w.assignee_employee_id WHERE w.project_id=? ORDER BY w.id DESC",id);
    }
    @PostMapping("/projects/{id}/work-packages") @PreAuthorize("hasAuthority('service:write')") @Transactional
    public Map<String,Object> createWorkPackage(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a) {
        one("SELECT id FROM erp_project WHERE id=?",id); Long assignee=opt(b,"assigneeEmployeeId"); if(assignee!=null) one("SELECT id FROM erp_employee WHERE id=?",assignee);
        String no=req(b,"packageNo"),title=req(b,"title");
        jdbc.update("INSERT INTO erp_service_work_package(project_id,package_no,title,description,assignee_employee_id,planned_start,planned_end) VALUES(?,?,?,?,?,?,?)",id,no,title,b.get("description"),assignee,ServiceInput.date(b.get("plannedStart")),ServiceInput.date(b.get("plannedEnd")));
        long wid=jdbc.queryForObject("SELECT lastval()",Long.class); 
        return one("SELECT * FROM erp_service_work_package WHERE id=?",wid);
    }
    @PutMapping("/work-packages/{id}") @PreAuthorize("hasAuthority('service:write')") @Transactional
    public Map<String,Object> updateWorkPackage(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a) {
        one("SELECT id FROM erp_service_work_package WHERE id=? FOR UPDATE",id);
        if(b.get("title")!=null)req(b,"title");
        Long assignee=opt(b,"assigneeEmployeeId");
        if(assignee!=null)one("SELECT id FROM erp_employee WHERE id=?",assignee);
        String status=b.get("status")==null?null:b.get("status").toString();
        if(status!=null&&!Set.of("planned","in_progress","blocked","completed","cancelled").contains(status)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"无效工作包状态");
        BigDecimal progress=b.get("progress")==null?null:decimal(b.get("progress"));
        if(progress!=null&&(progress.signum()<0||progress.compareTo(BigDecimal.valueOf(100))>0)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"进度必须在 0 到 100 之间");
        jdbc.update("UPDATE erp_service_work_package SET title=COALESCE(?,title),description=COALESCE(?,description),assignee_employee_id=COALESCE(?,assignee_employee_id),planned_start=COALESCE(?,planned_start),planned_end=COALESCE(?,planned_end),status=COALESCE(?,status),progress=COALESCE(?,progress) WHERE id=?",b.get("title"),b.get("description"),assignee,ServiceInput.date(b.get("plannedStart")),ServiceInput.date(b.get("plannedEnd")),status,progress,id);
         return one("SELECT * FROM erp_service_work_package WHERE id=?",id);
    }
    @GetMapping("/work-packages/{id}/records") @PreAuthorize("hasAuthority('service:read')")
    public List<Map<String,Object>> records(@PathVariable long id) {
        one("SELECT id FROM erp_service_work_package WHERE id=?",id);
        return jdbc.queryForList("SELECT r.*,i.display_name recorder_name FROM erp_service_record r LEFT JOIN erp_identity i ON i.id=r.recorded_by WHERE r.work_package_id=? ORDER BY r.performed_on DESC",id);
    }
    @PostMapping("/work-packages/{id}/records") @PreAuthorize("hasAuthority('service:write')") @Transactional
    public Map<String,Object> addRecord(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a) {
        one("SELECT id FROM erp_service_work_package WHERE id=?",id); String title=req(b,"title"),content=req(b,"content");
        jdbc.update("INSERT INTO erp_service_record(work_package_id,record_type,title,content,performed_on,recorded_by) VALUES(?,?,?,?,COALESCE(?,CURRENT_TIMESTAMP(3)),?)",id,val(b,"recordType","field"),title,content,ServiceInput.timestamp(b.get("performedOn")),actor(a));
        long rid=jdbc.queryForObject("SELECT lastval()",Long.class); 
        return one("SELECT * FROM erp_service_record WHERE id=?",rid);
    }
}

final class ServiceInput {
    private ServiceInput() {}

    static long id(Object raw) {
        try {
            long value=Long.parseLong(Objects.toString(raw,"").trim());
            if(value>0)return value;
        } catch(NumberFormatException ignored) {}
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"编号必须是正整数");
    }

    static java.time.LocalDate date(Object raw) {
        if(raw==null||raw.toString().isBlank())return null;
        try { return java.time.LocalDate.parse(raw.toString().trim()); }
        catch(java.time.DateTimeException e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"日期无效，请按年-月-日填写"); }
    }

    static java.time.LocalDateTime timestamp(Object raw) {
        if(raw==null||raw.toString().isBlank())return null;
        try { return java.time.LocalDateTime.parse(raw.toString().trim().replace(' ','T')); }
        catch(java.time.DateTimeException e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"服务时间无效"); }
    }
}
