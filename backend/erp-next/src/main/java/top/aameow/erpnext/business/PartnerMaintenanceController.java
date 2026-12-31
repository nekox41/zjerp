package top.aameow.erpnext.business;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.auth.CurrentUser;
import java.util.*;

@RestController
@RequestMapping("/api/business")
public class PartnerMaintenanceController {
    private final JdbcTemplate jdbc;
    public PartnerMaintenanceController(JdbcTemplate jdbc){this.jdbc=jdbc;}
    private long actor(Authentication a){return ((CurrentUser)a.getPrincipal()).id();}
    private String req(Map<String,Object>b,String k){Object v=b.get(k);if(v==null||v.toString().isBlank())throw new ResponseStatusException(HttpStatus.BAD_REQUEST,k+" 不能为空");return v.toString().strip();}
    private Map<String,Object> one(String sql,Object...args){List<Map<String,Object>> r=jdbc.queryForList(sql,args);if(r.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"记录不存在");return r.get(0);}
    private Long opt(Map<String,Object>b,String k){Object v=b.get(k);return v==null||v.toString().isBlank()?null:BusinessInput.id(v);}

    @GetMapping("/partners") @PreAuthorize("hasAuthority('partner:read')")
    public List<Map<String,Object>> partners(@RequestParam(defaultValue="") String q) {
        return partnersQuery(q).candidates(jdbc);
    }
    @GetMapping("/partners/page") @PreAuthorize("hasAuthority('partner:read')")
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> partnersPage(@RequestParam(defaultValue="") String q, @RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int pageSize) {
        return partnersQuery(q).page(jdbc,page,pageSize);
    }
    private DirectoryQuery partnersQuery(String q) {
        String keyword=DirectoryQuery.keyword(q);
        if(keyword.matches("#[0-9]+")){
            // Only the explicit # prefix triggers ID mode; numeric names/phones stay text searches.
            long id;
            try{id=Long.parseLong(keyword.substring(1));}
            catch(NumberFormatException ex){id=0;}
            return new DirectoryQuery("SELECT p.*,(SELECT COUNT(*) FROM erp_contract_partner cp WHERE cp.partner_id=p.id) contract_count FROM erp_partner p WHERE p.id=? AND p.id>0","p.id",id);
        }
        return new DirectoryQuery("SELECT p.*,(SELECT COUNT(*) FROM erp_contract_partner cp WHERE cp.partner_id=p.id) contract_count FROM erp_partner p WHERE CAST(? AS TEXT)='' OR p.name ILIKE CONCAT('%',CAST(? AS TEXT),'%') OR COALESCE(p.contact,'') ILIKE CONCAT('%',CAST(? AS TEXT),'%') OR COALESCE(p.region,'') ILIKE CONCAT('%',CAST(? AS TEXT),'%')","p.name,p.id",keyword,keyword,keyword,keyword);
    }
    @GetMapping("/partners/{id}") @PreAuthorize("hasAuthority('partner:read')")
    public Map<String,Object> partner(@PathVariable long id){
        Map<String,Object> p=new LinkedHashMap<>(one("SELECT * FROM erp_partner WHERE id=?",id));
        p.put("hasImportLinks",jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM erp_legacy_migration_map WHERE target_table='erp_partner' AND target_id=?)",Boolean.class,id));
        p.put("projectCount",jdbc.queryForObject("SELECT COUNT(*) FROM erp_project WHERE partner_id=?",Long.class,id));
        p.put("contracts",jdbc.queryForList("SELECT c.id,c.contract_no,c.title FROM erp_contract_partner cp JOIN erp_contract c ON c.id=cp.contract_id WHERE cp.partner_id=? ORDER BY c.created_at DESC,c.id DESC",id));
        return p;
    }
    @PostMapping("/partners") @PreAuthorize("hasAuthority('partner:write')") @Transactional
    public Map<String,Object> createPartner(@RequestBody Map<String,Object>b){
        BusinessInput.checkText(b);
        String name=req(b,"name");
        String contact=optional(b,"contact"),region=optional(b,"region");
        validatePartnerFields(name,contact,region);
        jdbc.update("INSERT INTO erp_partner(name,contact,region) VALUES(?,?,?)",name,contact,region);
        long id=jdbc.queryForObject("SELECT lastval()",Long.class);
        return partner(id);
    }
    @PutMapping("/partners/{id}") @PreAuthorize("hasAuthority('partner:write')") @Transactional
    public Map<String,Object> updatePartner(@PathVariable long id,@RequestBody Map<String,Object>b){
        BusinessInput.checkText(b);
        one("SELECT id FROM erp_partner WHERE id=?",id);
        String name=req(b,"name");
        String contact=optional(b,"contact"),region=optional(b,"region");
        validatePartnerFields(name,contact,region);
        jdbc.update("UPDATE erp_partner SET name=?,contact=?,region=? WHERE id=?",name,contact,region,id);
        return partner(id);
    }
    private static final class PartnerActionError extends ResponseStatusException {
        PartnerActionError(HttpStatus status,String reason){super(status,reason);}
    }
    // Expose only these user-safe business errors, not arbitrary database errors.
    @ExceptionHandler(PartnerActionError.class)
    public ProblemDetail partnerActionError(PartnerActionError ex){return ex.getBody();}

    public record MergePartner(Long targetId) {}

    @PostMapping("/partners/{id}/merge") @Transactional
    @PreAuthorize("hasAuthority('partner:write') and hasAuthority('contract:write') and hasAuthority('project:write')")
    public Map<String,Object> mergePartner(@PathVariable long id,@RequestBody MergePartner request,Authentication a) {
        Long target=request.targetId();
        if(target==null||target<=0||target==id)
            throw new PartnerActionError(HttpStatus.BAD_REQUEST,"请选择另一份要保留的中间人档案");
        // Consistent lock order for reversed merges. FK inserts/updates cannot attach
        // new references to either parent between the conflict check and deletion.
        // Import mappings use polymorphic IDs, not FKs. Serialize against the importer
        // before either side reads partner IDs, so a stale mapping cannot be inserted.
        jdbc.execute("LOCK TABLE erp_legacy_migration_map IN SHARE ROW EXCLUSIVE MODE");
        var locked=jdbc.queryForList("SELECT id FROM erp_partner WHERE id IN (?,?) ORDER BY id FOR UPDATE",Long.class,id,target);
        if(locked.size()!=2)throw new PartnerActionError(HttpStatus.NOT_FOUND,"来源或目标档案已不存在，请刷新列表");
        var overlaps=jdbc.queryForList("""
            SELECT c.contract_no FROM erp_contract_partner s
            JOIN erp_contract_partner t ON t.contract_id=s.contract_id AND t.partner_id=?
            JOIN erp_contract c ON c.id=s.contract_id WHERE s.partner_id=?
            ORDER BY c.contract_no LIMIT 6
            """,String.class,target,id);
        if(!overlaps.isEmpty())throw new PartnerActionError(HttpStatus.CONFLICT,
            "两份档案同时绑定合同 "+String.join("、",overlaps.subList(0,Math.min(5,overlaps.size())))+
            (overlaps.size()>5?" 等":"")+"。请先核对这些合同的分成和备注，再合并；本次未作更改。");

        int contracts=jdbc.update("UPDATE erp_contract_partner SET partner_id=? WHERE partner_id=?",target,id);
        int projects=jdbc.update("""
            WITH moved AS (
                UPDATE erp_project SET partner_id=? WHERE partner_id=? RETURNING id
            )
            INSERT INTO erp_project_log(project_id,actor_identity_id,log_type,content)
            SELECT id,?,'updated',? FROM moved
            """,target,id,actor(a),"中间人档案合并：#"+id+" → #"+target);
        jdbc.update("UPDATE erp_legacy_migration_map SET target_id=? WHERE target_table='erp_partner' AND target_id=?",target,id);
        jdbc.update("""
            UPDATE erp_partner t SET contact=CASE WHEN NULLIF(BTRIM(t.contact),'') IS NULL THEN s.contact ELSE t.contact END,
                region=CASE WHEN NULLIF(BTRIM(t.region),'') IS NULL THEN s.region ELSE t.region END, updated_at=CURRENT_TIMESTAMP
            FROM erp_partner s WHERE t.id=? AND s.id=?
            """,target,id);
        jdbc.update("DELETE FROM erp_partner WHERE id=?",id);
        return Map.of("targetId",target,"movedContracts",contracts,"movedProjects",projects);
    }

    @DeleteMapping("/partners/{id}") @PreAuthorize("hasAuthority('partner:write')") @Transactional
    public Map<String,Object> deletePartner(@PathVariable long id) {
        jdbc.execute("LOCK TABLE erp_legacy_migration_map IN SHARE ROW EXCLUSIVE MODE");
        if(jdbc.queryForList("SELECT id FROM erp_partner WHERE id=? FOR UPDATE",Long.class,id).isEmpty())
            throw new PartnerActionError(HttpStatus.NOT_FOUND,"档案已不存在，请刷新列表");
        var refs=one("""
            SELECT (SELECT COUNT(*) FROM erp_contract_partner WHERE partner_id=?) contracts,
                   (SELECT COUNT(*) FROM erp_project WHERE partner_id=?) projects,
                   EXISTS(SELECT 1 FROM erp_legacy_migration_map WHERE target_table='erp_partner' AND target_id=?) imported
            """,id,id,id);
        if(((Number)refs.get("contracts")).longValue()>0||((Number)refs.get("projects")).longValue()>0)
            throw new PartnerActionError(HttpStatus.CONFLICT,"仍关联 "+refs.get("contracts")+" 份合同、"+
                refs.get("projects")+" 个项目，不能删除。可合并到另一份中间人档案。");
        if(Boolean.TRUE.equals(refs.get("imported")))
            throw new PartnerActionError(HttpStatus.CONFLICT,"档案仍有导入来源记录，不能删除；请使用合并以保留来源。");
        jdbc.update("DELETE FROM erp_partner WHERE id=?",id);
        return Map.of("deleted",true);
    }

    private String optional(Map<String,Object>b,String key){
        Object value=b.get(key);
        if(value==null)return null;
        String text=value.toString().strip();
        return text.isEmpty()?null:text;
    }
    private void validatePartnerFields(String name,String contact,String region){
        if(name.length()>240)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"中间人姓名不能超过240个字符");
        if(contact!=null&&contact.length()>240)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"联系方式不能超过240个字符");
        if(region!=null&&region.length()>160)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"地区不能超过160个字符");
    }
    @PostMapping("/contracts/{id}/partners") @PreAuthorize("hasAuthority('contract:write')") @Transactional
    public Map<String,Object> linkPartner(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a){
        BusinessInput.checkText(b);
        long partner=BusinessInput.id(req(b,"partnerId"));
        java.math.BigDecimal share=BusinessInput.decimal(req(b,"sharePercent"),3);
        if(share.signum()<0||share.compareTo(java.math.BigDecimal.valueOf(100))>0)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"分成比例必须在 0 到 100 之间");
        one("SELECT id FROM erp_contract WHERE id=? AND cancelled_at IS NULL FOR UPDATE",id);
        one("SELECT id FROM erp_partner WHERE id=? FOR KEY SHARE",partner);
        java.math.BigDecimal existing=jdbc.queryForObject("SELECT COALESCE(SUM(share_percent),0) FROM erp_contract_partner WHERE contract_id=? AND partner_id<>?",java.math.BigDecimal.class,id,partner);
        if(existing.add(share).compareTo(java.math.BigDecimal.valueOf(100))>0)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"该合同合作方分成比例合计不能超过 100%");
        jdbc.update("INSERT INTO erp_contract_partner(contract_id,partner_id,share_percent,notes) VALUES(?,?,?,?) ON CONFLICT (contract_id,partner_id) DO UPDATE SET share_percent=EXCLUDED.share_percent,notes=EXCLUDED.notes",id,partner,share,b.get("notes"));
        jdbc.update("UPDATE erp_contract SET signing_source='partner',partner_share_percent=(SELECT COALESCE(SUM(share_percent),0) FROM erp_contract_partner WHERE contract_id=?) WHERE id=?",id,id);
        
        return one("SELECT * FROM erp_contract_partner WHERE contract_id=? AND partner_id=?",id,partner);
    }
    @DeleteMapping("/contracts/{id}/partners/{partnerId}") @PreAuthorize("hasAuthority('contract:write')") @Transactional
    public Map<String,Object> unlinkPartner(@PathVariable long id,@PathVariable long partnerId,Authentication a){
        one("SELECT id FROM erp_contract WHERE id=? AND cancelled_at IS NULL FOR UPDATE",id);
        int removed=jdbc.update("DELETE FROM erp_contract_partner WHERE contract_id=? AND partner_id=?",id,partnerId);
        if(removed==0)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"合同合作关系不存在");
        java.math.BigDecimal remaining=jdbc.queryForObject(
            "SELECT COALESCE(SUM(share_percent),0) FROM erp_contract_partner WHERE contract_id=?",
            java.math.BigDecimal.class,id);
        Integer count=jdbc.queryForObject("SELECT COUNT(*) FROM erp_contract_partner WHERE contract_id=?",Integer.class,id);
        jdbc.update("UPDATE erp_contract SET signing_source=?,partner_share_percent=? WHERE id=?",
            count!=null&&count>0?"partner":"direct",remaining,id);
        
        return one("SELECT id,signing_source,partner_share_percent FROM erp_contract WHERE id=?",id);
    }

    @GetMapping("/contracts/{id}/partners") @PreAuthorize("hasAuthority('contract:read')")
    public List<Map<String,Object>> contractPartners(@PathVariable long id){
        return jdbc.queryForList("SELECT p.*,cp.share_percent,cp.notes FROM erp_contract_partner cp JOIN erp_partner p ON p.id=cp.partner_id WHERE cp.contract_id=? ORDER BY p.name",id);
    }
    @PostMapping("/contracts/{id}/projects") @PreAuthorize("hasAuthority('contract:write')") @Transactional
    public Map<String,Object> linkProject(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a){
        BusinessInput.checkText(b);
        Map<String,Object> c=one("SELECT id,customer_id,service_type FROM erp_contract WHERE id=? AND cancelled_at IS NULL AND (blank_batch IS NULL OR blank_returned_at IS NOT NULL) FOR UPDATE",id);long project=BusinessInput.id(req(b,"projectId"));
        Map<String,Object> p=one("SELECT id,customer_id,contract_id,service_type FROM erp_project WHERE id=? FOR UPDATE",project);
        if(!Objects.equals(c.get("customer_id"),p.get("customer_id")))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"合同与项目必须属于同一客户");
        String type=b.get("relationType")==null?"service":b.get("relationType").toString();
        if(!Set.of("service","renewal","supplement","other").contains(type))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"无效合同项目关系");
        boolean existing=Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM erp_contract_project WHERE contract_id=? AND project_id=?)",Boolean.class,id,project));
        if(!existing){
            var covered=ProjectServiceNumbers.types(jdbc,project);
            if(!ProjectServiceNumbers.contractTypes(jdbc,id).containsAll(covered))
                throw ProjectServiceNumbers.bad("项目所有服务必须属于该合同，不能通过关联修改已分配的项目编号");
            ProjectServiceNumbers.requireUnoccupied(jdbc,id,project,covered);
        }
        jdbc.update("INSERT INTO erp_contract_project(contract_id,project_id,relation_type) VALUES(?,?,?) ON CONFLICT (contract_id,project_id) DO UPDATE SET relation_type=EXCLUDED.relation_type",id,project,type);
        if(p.get("contract_id")==null)jdbc.update("UPDATE erp_project SET contract_id=? WHERE id=?",id,project);
        
        return one("SELECT * FROM erp_contract_project WHERE contract_id=? AND project_id=?",id,project);
    }
    @DeleteMapping("/contracts/{id}/projects/{projectId}") @PreAuthorize("hasAuthority('contract:write')") @Transactional
    public Map<String,Object> unlinkProject(@PathVariable long id,@PathVariable long projectId,Authentication a){
        one("SELECT id FROM erp_contract WHERE id=? AND cancelled_at IS NULL FOR UPDATE",id);
        one("SELECT id FROM erp_project WHERE id=? FOR UPDATE",projectId);
        Integer references=jdbc.queryForObject("""
            SELECT (SELECT COUNT(*) FROM erp_maintenance_project WHERE project_id=? AND current_contract_id=?)
                 + (SELECT COUNT(*) FROM erp_maintenance_visit WHERE project_id=? AND contract_id=?)
                 + (SELECT COUNT(*) FROM erp_maintenance_card WHERE project_id=? AND contract_id=?)
                 + (SELECT COUNT(*) FROM erp_maintenance_material_archive WHERE project_id=? AND contract_id=?)
                 + (SELECT COUNT(*) FROM erp_maintenance_contract_state WHERE project_id=? AND contract_id=?)
            """,Integer.class,projectId,id,projectId,id,projectId,id,projectId,id,projectId,id);
        if(references!=null&&references>0)
            throw new ResponseStatusException(HttpStatus.CONFLICT,"已有业务记录引用该合同项目关系，不能解除");
        if(jdbc.update("DELETE FROM erp_contract_project WHERE contract_id=? AND project_id=?",id,projectId)==0)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"合同项目关系不存在");
        Long replacement=jdbc.queryForObject("SELECT MIN(contract_id) FROM erp_contract_project WHERE project_id=?",Long.class,projectId);
        jdbc.update("UPDATE erp_project SET contract_id=?,auto_from_contract=FALSE WHERE id=? AND contract_id=?",replacement,projectId,id);
        
        return Map.of("removed",true);
    }

    @GetMapping("/projects/{id}/contracts") @PreAuthorize("hasAuthority('contract:read')")
    public List<Map<String,Object>> projectContracts(@PathVariable long id){
        return jdbc.queryForList("SELECT c.*,cp.relation_type FROM erp_contract_project cp JOIN erp_contract c ON c.id=cp.contract_id WHERE cp.project_id=? ORDER BY c.signed_on DESC,c.id DESC",id);
    }
    @PutMapping("/projects/{id}/leadership") @PreAuthorize("hasAuthority('project:write')") @Transactional
    public Map<String,Object> leadership(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a){
        BusinessInput.checkText(b);
        one("SELECT id FROM erp_project WHERE id=?",id);
        long manager=BusinessInput.id(req(b,"managerEmployeeId")),technical=BusinessInput.id(req(b,"technicalLeadEmployeeId"));
        if(manager==technical)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"项目负责人和技术负责人必须是不同人员");
        validateEngineer(manager);validateEngineer(technical);
        jdbc.update("UPDATE erp_project SET manager_employee_id=?,technical_lead_employee_id=? WHERE id=?",manager,technical,id);
        
        return one("SELECT p.*,m.full_name manager_name,t.full_name technical_lead_name FROM erp_project p LEFT JOIN erp_employee m ON m.id=p.manager_employee_id LEFT JOIN erp_employee t ON t.id=p.technical_lead_employee_id WHERE p.id=?",id);
    }
    private void validateEngineer(long id){
        Map<String,Object> e=one("SELECT id,employee_type,status FROM erp_employee WHERE id=?",id);
        if(!"active".equals(e.get("status"))||!"engineer".equals(e.get("employee_type")))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"项目负责人和技术负责人必须是有效的工程师员工");
        Integer q=jdbc.queryForObject("SELECT COUNT(*) FROM erp_employee WHERE id=? AND NULLIF(BTRIM(certificate_no),'') IS NOT NULL",Integer.class,id);
        if(q==null||q==0)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"工程师员工必须登记证书编号");
    }

    @PostMapping("/projects/{id}/maintenance-renewals")
    @PreAuthorize("hasAuthority('contract:write') and hasAuthority('maintenance:write')")
    @Transactional
    public Map<String,Object> renewMaintenance(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a){
        BusinessInput.checkText(b);
        var fileIds=BusinessInput.files(b,a);
        var amount=BusinessInput.decimal(Objects.toString(b.get("amount"),"0"),16);
        Map<String,Object> project=one("SELECT id,customer_id FROM erp_project WHERE id=? AND service_type='maintenance' FOR UPDATE",id);
        Integer previous=jdbc.queryForObject("""
            SELECT COUNT(*) FROM erp_contract_project cp JOIN erp_contract c ON c.id=cp.contract_id
            WHERE cp.project_id=? AND (c.service_type='maintenance' OR EXISTS(SELECT 1 FROM erp_contract_service cs WHERE cs.contract_id=c.id AND cs.service_type='maintenance'))
            """,Integer.class,id);
        if(previous==null||previous==0)
            throw new ResponseStatusException(HttpStatus.CONFLICT,"此项目尚无维保合同，首次签约请使用普通合同流程");

        String title=req(b,"title");
        String reservationId=req(b,"numberReservationId");
        String contractNo=BusinessNumberPool.lock(jdbc,reservationId,"maintenance","maintenance_renewal",actor(a)).number();
        Object externalValue=b.get("externalContractNo");
        String externalNo=externalValue==null||externalValue.toString().isBlank()?null:externalValue.toString().trim();
        if(externalNo!=null&&externalNo.length()>160)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"外部合同编号不能超过160个字符");
        jdbc.update("""
            INSERT INTO erp_contract(contract_no,external_contract_no,title,customer_id,contract_type,service_type,amount,currency,status,notes,signing_source,partner_share_percent)
            VALUES(?,?,?,?,'renewal','maintenance',?,'CNY','active',?,'direct',0)
            """,contractNo,externalNo,title,project.get("customer_id"),amount,b.get("notes"));
        long contractId=jdbc.queryForObject("SELECT lastval()",Long.class);
        if(!fileIds.isEmpty()){
            for(Long fileId:fileIds){
                Map<String,Object> f=one("SELECT id,uploaded_by FROM erp_file_object WHERE id=? FOR UPDATE",fileId);
                if(!(f.get("uploaded_by") instanceof Number owner)||owner.longValue()!=actor(a))
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN,"只能关联自己上传的文件");
                jdbc.update("INSERT INTO erp_contract_file(contract_id,file_id,file_type,created_by) VALUES(?,?,'contract',?)",contractId,fileId,actor(a));
            }
        }
        jdbc.update("INSERT INTO erp_contract_project(contract_id,project_id,relation_type) VALUES(?,?,'renewal')",contractId,id);
        BusinessNumberPool.consume(jdbc,reservationId,actor(a),contractId,id);

        return one("SELECT * FROM erp_contract WHERE id=?",contractId);
    }

    @GetMapping("/projects/{id}/maintenance") @PreAuthorize("hasAuthority('maintenance:read')")
    public Map<String,Object> maintenance(@PathVariable long id){
        Map<String,Object> p=one("SELECT * FROM erp_project WHERE id=?",id);
        Map<String,Object> state=jdbc.queryForList("SELECT m.*,c.contract_no current_contract_no FROM erp_maintenance_project m LEFT JOIN erp_contract c ON c.id=m.current_contract_id WHERE m.project_id=?",id).stream().findFirst().orElse(Map.of("project_id",id));
        state=new LinkedHashMap<>(state);
        state.put("visits",jdbc.queryForList("SELECT v.*,c.contract_no,(SELECT string_agg(e.full_name, '、' ORDER BY e.full_name) FROM erp_maintenance_visit_staff vs JOIN erp_employee e ON e.id=vs.employee_id WHERE vs.visit_id=v.id) staff_names FROM erp_maintenance_visit v LEFT JOIN erp_contract c ON c.id=v.contract_id WHERE v.project_id=? ORDER BY v.visit_date DESC",id));
        state.put("contractHistory",jdbc.queryForList("""
            SELECT c.id,c.contract_no,c.title,c.amount,cp.relation_type,
                   s.honeybee_contract_uploaded,s.honeybee_project_created,s.project_materials_completed,s.public_card_status,s.notes,
                   s.updated_at state_updated_at
            FROM erp_contract_project cp JOIN erp_contract c ON c.id=cp.contract_id
            LEFT JOIN erp_maintenance_contract_state s ON s.contract_id=cp.contract_id AND s.project_id=cp.project_id
            WHERE cp.project_id=? AND (c.service_type='maintenance' OR EXISTS(SELECT 1 FROM erp_contract_service cs WHERE cs.contract_id=c.id AND cs.service_type='maintenance'))
            ORDER BY c.signed_on DESC,c.id DESC
            """,id));
        return state;
    }
    @PutMapping("/projects/{id}/maintenance") @PreAuthorize("hasAuthority('maintenance:write')") @Transactional
    public Map<String,Object> updateMaintenance(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a){
        BusinessInput.checkText(b);
        one("SELECT id FROM erp_project WHERE id=? AND service_type='maintenance' FOR UPDATE",id);
        Map<String,Object> projectState=jdbc.queryForList("SELECT * FROM erp_maintenance_project WHERE project_id=?",id)
            .stream().findFirst().orElse(Map.of());
        Long oldCurrent=opt(projectState,"current_contract_id");
        Long current=b.containsKey("currentContractId")?opt(b,"currentContractId"):oldCurrent;
        if(current!=null){
            one("SELECT c.id FROM erp_contract c JOIN erp_contract_project cp ON cp.contract_id=c.id WHERE c.id=? AND cp.project_id=? AND c.cancelled_at IS NULL AND (c.service_type='maintenance' OR EXISTS(SELECT 1 FROM erp_contract_service cs WHERE cs.contract_id=c.id AND cs.service_type='maintenance'))",current,id);
        }
        // The state of an unselected annual contract must never be copied from the previous year.
        Map<String,Object> previous=current==null
            ?(oldCurrent==null?projectState:Map.of())
            :jdbc.queryForList("SELECT * FROM erp_maintenance_contract_state WHERE project_id=? AND contract_id=?",id,current)
                 .stream().findFirst().orElse(Map.of());
        String card=b.get("publicCardStatus")==null?Objects.toString(previous.get("public_card_status"),"not_started"):b.get("publicCardStatus").toString();
        boolean uploaded=b.containsKey("honeybeeContractUploaded")
            ?Boolean.parseBoolean(Objects.toString(b.get("honeybeeContractUploaded"),"false"))
            :Boolean.TRUE.equals(previous.get("honeybee_contract_uploaded"))||Integer.valueOf(1).equals(previous.get("honeybee_contract_uploaded"));
        boolean created=b.containsKey("honeybeeProjectCreated")
            ?Boolean.parseBoolean(Objects.toString(b.get("honeybeeProjectCreated"),"false"))
            :Boolean.TRUE.equals(previous.get("honeybee_project_created"))||Integer.valueOf(1).equals(previous.get("honeybee_project_created"));
        boolean materials=b.containsKey("projectMaterialsCompleted")
            ?Boolean.parseBoolean(Objects.toString(b.get("projectMaterialsCompleted"),"false"))
            :Boolean.TRUE.equals(previous.get("project_materials_completed"))||Integer.valueOf(1).equals(previous.get("project_materials_completed"));
        if(!Set.of("not_started","preparing","sent","delivered").contains(card))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"无效公示卡状态");
        Object notes=b.containsKey("notes")?b.get("notes"):previous.get("notes");
        if(current!=null)jdbc.update("""
            INSERT INTO erp_maintenance_contract_state(contract_id,project_id,honeybee_contract_uploaded,honeybee_project_created,project_materials_completed,public_card_status,notes,updated_by)
            VALUES(?,?,?,?,?,?,?,?) ON CONFLICT (contract_id,project_id) DO UPDATE SET honeybee_contract_uploaded=EXCLUDED.honeybee_contract_uploaded,
            honeybee_project_created=EXCLUDED.honeybee_project_created,project_materials_completed=EXCLUDED.project_materials_completed,
            public_card_status=EXCLUDED.public_card_status,notes=EXCLUDED.notes,updated_by=EXCLUDED.updated_by
            """,current,id,uploaded,created,materials,card,notes,actor(a));
        jdbc.update("INSERT INTO erp_maintenance_project(project_id,honeybee_contract_uploaded,honeybee_project_created,project_materials_completed,public_card_status,current_contract_id,notes,updated_by) VALUES(?,?,?,?,?,?,?,?) ON CONFLICT (project_id) DO UPDATE SET honeybee_contract_uploaded=EXCLUDED.honeybee_contract_uploaded,honeybee_project_created=EXCLUDED.honeybee_project_created,project_materials_completed=EXCLUDED.project_materials_completed,public_card_status=EXCLUDED.public_card_status,current_contract_id=EXCLUDED.current_contract_id,notes=EXCLUDED.notes,updated_by=EXCLUDED.updated_by",
            id,uploaded,created,materials,card,current,notes,actor(a));
        
        return maintenance(id);
    }
    @PostMapping("/projects/{id}/maintenance-visits") @PreAuthorize("hasAuthority('maintenance:write')") @Transactional
    public Map<String,Object> addMaintenanceVisit(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a){
        BusinessInput.checkText(b);
        var staff=BusinessInput.ids(b.get("employeeIds"));
        java.time.LocalDate date;
        try{date=BusinessInput.date(req(b,"visitDate"));}
        catch(java.time.format.DateTimeParseException e){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"到访日期无效");}
        Long contract=opt(b,"contractId");
        if(contract!=null)one("SELECT id FROM erp_contract WHERE id=? AND cancelled_at IS NULL FOR SHARE",contract);
        one("SELECT id FROM erp_project WHERE id=? AND service_type='maintenance' FOR UPDATE",id);
        if(contract!=null)one("SELECT c.id FROM erp_contract c JOIN erp_contract_project cp ON cp.contract_id=c.id WHERE c.id=? AND cp.project_id=? AND c.cancelled_at IS NULL AND (c.service_type='maintenance' OR EXISTS(SELECT 1 FROM erp_contract_service cs WHERE cs.contract_id=c.id AND cs.service_type='maintenance'))",contract,id);
        jdbc.update("INSERT INTO erp_maintenance_visit(project_id,contract_id,visit_date,notes,created_by) VALUES(?,?,?,?,?)",id,contract,date,b.get("notes"),actor(a));
        long visit=jdbc.queryForObject("SELECT lastval()",Long.class);
        for(long employee:staff){one("SELECT id FROM erp_employee WHERE id=?",employee);jdbc.update("INSERT INTO erp_maintenance_visit_staff(visit_id,employee_id) VALUES(?,?)",visit,employee);}
        
        return one("SELECT * FROM erp_maintenance_visit WHERE id=?",visit);
    }
    @DeleteMapping("/contracts/{id}/files/{linkId}")
    @PreAuthorize("hasAuthority('contract:write')") @Transactional
    public Map<String,Object> removeContractFile(@PathVariable long id,@PathVariable long linkId){
        one("SELECT id FROM erp_contract WHERE id=? AND cancelled_at IS NULL FOR UPDATE",id);
        int removed=jdbc.update("DELETE FROM erp_contract_file cf WHERE cf.contract_id=? AND cf.id=? AND "+
            BusinessController.CONTRACT_ATTACHMENT,id,linkId);
        if(removed==0)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"合同附件不存在或已移除");
        return Map.of("deleted",true);
    }

    @PostMapping("/contracts/{id}/files") @PreAuthorize("hasAuthority('contract:write')") @Transactional
    public Map<String,Object> addContractFile(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a){
        BusinessInput.checkText(b);
        long file=BusinessInput.id(req(b,"fileId"));
        BusinessInput.requireUpload(a);
        one("SELECT id FROM erp_contract WHERE id=? AND cancelled_at IS NULL FOR UPDATE",id);
        Map<String,Object> f=one("SELECT id,uploaded_by FROM erp_file_object WHERE id=? FOR UPDATE",file);
        if(!(f.get("uploaded_by") instanceof Number uploader)||uploader.longValue()!=actor(a))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"只能关联自己上传的文件");
        String type=b.get("fileType")==null?"contract":b.get("fileType").toString();
        if(!Set.of("contract","maintenance_card","project_material","other").contains(type))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"无效合同文件类型");
        jdbc.update("INSERT INTO erp_contract_file(contract_id,file_id,file_type,title,created_by) VALUES(?,?,?,?,?)",id,file,type,b.get("title"),actor(a));
        long record=jdbc.queryForObject("SELECT lastval()",Long.class);
        if("contract".equals(type) && Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT blank_batch IS NULL OR blank_returned_at IS NOT NULL FROM erp_contract WHERE id=?",Boolean.class,id)))
            ContractProjectCreation.createIfUnlinked(jdbc,id,actor(a));
        return one("SELECT cf.*,f.original_name FROM erp_contract_file cf JOIN erp_file_object f ON f.id=cf.file_id WHERE cf.id=?",record);
    }
}
