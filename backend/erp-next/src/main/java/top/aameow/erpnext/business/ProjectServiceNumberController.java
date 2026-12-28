package top.aameow.erpnext.business;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import top.aameow.erpnext.auth.CurrentUser;
import java.util.*;

@RestController
@RequestMapping("/api/business/projects/{id}/service-numbers")
public class ProjectServiceNumberController {
    private final JdbcTemplate db;
    public ProjectServiceNumberController(JdbcTemplate db){this.db=db;}
    @PostMapping @Transactional @PreAuthorize("hasAuthority('project:write')")
    public List<Map<String,Object>> append(@PathVariable long id,@RequestBody Map<String,Object> body,Authentication auth){
        // Use the same lock order as contract link/create/delete. Recheck links after locking
        // the project so a newly linked contract cannot slip past service/coverage checks.
        var contractIds=ProjectServiceNumbers.contracts(db,id);
        for(long cid:contractIds)db.queryForList("SELECT id FROM erp_contract WHERE id=? FOR UPDATE",Long.class,cid);
        var project=db.queryForList("SELECT contract_id,service_type,status FROM erp_project WHERE id=? FOR UPDATE",id)
            .stream().findFirst().orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"未找到项目"));
        if(!ProjectServiceNumbers.TECHNICAL.contains(project.get("service_type")))throw ProjectServiceNumbers.bad("维保项目不支持附加技术服务");
        if(Set.of("completed","cancelled").contains(project.get("status")))throw ProjectServiceNumbers.conflict("已完成或已取消的项目不能追加服务");
        var selected=ProjectServiceNumbers.read(body.get("serviceTypes"));
        if(!Collections.disjoint(selected,ProjectServiceNumbers.types(db,id)))throw ProjectServiceNumbers.conflict("项目已包含所选服务，请刷新核对");
        Long contract=(Long)project.get("contract_id");
        if(!contractIds.equals(ProjectServiceNumbers.contracts(db,id)))
            throw ProjectServiceNumbers.conflict("合同关系已变化，请刷新项目后重试");
        // All linked contracts must permit the additional service. Refuse a new duplicate
        // service obligation if a separate historical project already covers it.
        for(long cid:contractIds){
            var allowed=ProjectServiceNumbers.contractTypes(db,cid);
            if(!allowed.containsAll(selected))throw ProjectServiceNumbers.bad("追加服务必须属于已关联的合同");
            ProjectServiceNumbers.requireUnoccupied(db,cid,id,selected);
        }
        long actor=((CurrentUser)auth.getPrincipal()).id();
        // Append-only: no removal path for a number used as a business identifier.
        for(String t:new TreeSet<>(selected)){
            var r=BusinessNumberPool.reserve(db,t,"project","legacy",actor);
            ProjectServiceNumbers.add(db,id,contract,actor,r);
            db.update("INSERT INTO erp_project_log(project_id,actor_identity_id,log_type,content) VALUES(?,?,'updated',?)",
                id,actor,"追加服务编号 "+r.number());
        }
        return ProjectServiceNumbers.rows(db,id);
    }
}
