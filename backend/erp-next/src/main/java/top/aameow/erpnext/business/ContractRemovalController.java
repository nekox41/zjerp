package top.aameow.erpnext.business;

import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.auth.CurrentUser;

@RestController
@RequestMapping("/api/business/contracts/{id}")
@Transactional
public class ContractRemovalController {
    private final JdbcTemplate jdbc;
    public ContractRemovalController(JdbcTemplate jdbc){this.jdbc=jdbc;}

    private static ResponseStatusException conflict(String message){
        return new ResponseStatusException(HttpStatus.CONFLICT,message);
    }

    private Map<String,Object> lock(long id){
        return jdbc.queryForList("SELECT * FROM erp_contract WHERE id=? FOR UPDATE",id)
            .stream().findFirst().orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"合同不存在"));
    }

    private void requireNoProjects(long id){
        if(Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT FROM erp_contract_project WHERE contract_id=?
              UNION ALL SELECT FROM erp_project WHERE contract_id=?
              UNION ALL SELECT FROM erp_maintenance_project WHERE current_contract_id=?
              UNION ALL SELECT FROM erp_maintenance_visit WHERE contract_id=?)
            """,Boolean.class,id,id,id,id)))
            throw conflict("合同仍有关联项目，请先删除项目");
    }

    @PostMapping("/cancel")
    @PreAuthorize("hasAuthority('contract:write')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable long id){
        if(lock(id).get("cancelled_at")!=null)throw conflict("合同已注销，请刷新详情");
        requireNoProjects(id);
        jdbc.update("UPDATE erp_contract SET status='terminated',current_flag=false,cancelled_at=now() WHERE id=?",id);
    }

    @DeleteMapping
    @PreAuthorize("hasAuthority('contract:write')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id,Authentication auth){
        var contract=lock(id);
        if(contract.get("cancelled_at")==null)throw conflict("请先注销合同，再确认删除");
        requireNoProjects(id);
        jdbc.update("DELETE FROM erp_contract_file WHERE contract_id=?",id);
        jdbc.update("DELETE FROM erp_contract_partner WHERE contract_id=?",id);
        jdbc.update("DELETE FROM erp_contract_amendment WHERE contract_id=?",id);
        BusinessNumberPool.releaseDeleted(jdbc,contract.get("service_type").toString(),
            contract.get("contract_no").toString(),false,((CurrentUser)auth.getPrincipal()).id());
        jdbc.update("DELETE FROM erp_contract WHERE id=?",id);
    }

    @DeleteMapping("/owned-projects/{projectId}")
    @PreAuthorize("hasAuthority('contract:write') and hasAuthority('project:write')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteProject(@PathVariable long id,@PathVariable long projectId,Authentication auth){
        lock(id);
        var project=jdbc.queryForList("""
            SELECT * FROM erp_project WHERE id=? AND (contract_id=? OR EXISTS(
              SELECT FROM erp_contract_project WHERE project_id=? AND contract_id=?)
              OR EXISTS(SELECT FROM erp_maintenance_project WHERE project_id=? AND current_contract_id=?)
              OR EXISTS(SELECT FROM erp_maintenance_visit WHERE project_id=? AND contract_id=?)) FOR UPDATE
            """,projectId,id,projectId,id,projectId,id,projectId,id).stream().findFirst()
            .orElseThrow(()->conflict("未找到该合同关联的项目"));
        if(Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT FROM erp_contract_project WHERE project_id=? AND contract_id<>?
              UNION ALL SELECT FROM erp_project WHERE id=? AND contract_id<>?
              UNION ALL SELECT FROM erp_maintenance_project WHERE project_id=? AND current_contract_id<>?
              UNION ALL SELECT FROM erp_maintenance_visit WHERE project_id=? AND contract_id<>?)
            """,Boolean.class,projectId,id,projectId,id,projectId,id,projectId,id)))
            throw conflict("该项目同时关联其他合同，请先核对合同关联，避免误删共享项目");
        if(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT FROM erp_service_work_package WHERE project_id=?)",Boolean.class,projectId)))
            throw conflict("项目已有服务工作包，请先处理相关业务记录");
        try{
            jdbc.update("DELETE FROM erp_maintenance_contract_state WHERE project_id=?",projectId);
            jdbc.update("DELETE FROM erp_maintenance_project WHERE project_id=?",projectId);
            jdbc.update("DELETE FROM erp_contract_project WHERE project_id=?",projectId);
            for(var service:ProjectServiceNumbers.rows(jdbc,projectId))
                BusinessNumberPool.releaseDeleted(jdbc,service.get("service_type").toString(),
                    service.get("project_no").toString(),true,((CurrentUser)auth.getPrincipal()).id());
            jdbc.update("DELETE FROM erp_project WHERE id=?",projectId);
        }catch(DataIntegrityViolationException e){
            throw conflict("项目仍有维保、维修、档案或交付记录引用，请先处理这些记录");
        }
    }
}
