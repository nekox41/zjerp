package top.aameow.erpnext.business;

import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.auth.CurrentUser;

@RestController
@RequestMapping("/api/business/contracts")
public class ContractNumberController {
    private final JdbcTemplate jdbc;

    public ContractNumberController(JdbcTemplate jdbc) { this.jdbc=jdbc; }

    private record Contract(long id,String no,String type,boolean cancelled) {}

    private Contract lock(long id) {
        return jdbc.query("""
            SELECT id,contract_no,service_type,cancelled_at FROM erp_contract WHERE id=? FOR UPDATE
            """,(rs,i)->new Contract(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getObject(4)!=null),id)
            .stream().findFirst().orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"合同不存在"));
    }

    private static String reason(Map<String,Object> body) {
        String text=Objects.toString(body.get("reason"),"").strip();
        if(text.length()>500) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"原因不能超过500字");
        return text;
    }

    @PostMapping("/{id}/change-number")
    @PreAuthorize("hasAuthority('contract:write')")
    @Transactional
    public Map<String,Object> changeNumber(@PathVariable long id,@RequestBody Map<String,Object> body,Authentication auth) {
        Contract current=lock(id);
        if(current.cancelled()) throw new ResponseStatusException(HttpStatus.CONFLICT,"已注销合同不能调号");
        String no=BusinessNumberPool.normalizeManualNumber(Objects.toString(body.get("newContractNo"),""));
        if(no.equalsIgnoreCase(current.no())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"新旧编号相同");
        long actor=((CurrentUser)auth.getPrincipal()).id();
        String reason=reason(body);
        BusinessNumberPool.prepareManual(jdbc,no,"contract",id,null);
        update(id,no);
        BusinessNumberPool.releaseDeleted(jdbc,current.type(),current.no(),false,actor);
        BusinessNumberPool.claimManualContractNumber(jdbc,no,id,actor);
        log(jdbc,"change",id,null,current.no(),no,reason,actor);
        return Map.of("id",id,"old_contract_no",current.no(),"contract_no",no,"numberLogs",logs(jdbc,id));
    }

    @PostMapping("/{id}/swap-number")
    @PreAuthorize("hasAuthority('contract:write')")
    @Transactional
    public Map<String,Object> swapNumber(@PathVariable long id,@RequestBody Map<String,Object> body,Authentication auth) {
        long target;
        try { target=Long.parseLong(String.valueOf(body.get("targetContractId"))); }
        catch(NumberFormatException ex) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"目标合同无效"); }
        if(id==target) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"不能与自身互换编号");
        Contract first=lock(Math.min(id,target)), second=lock(Math.max(id,target));
        if(first.cancelled() || second.cancelled()) throw new ResponseStatusException(HttpStatus.CONFLICT,"已注销合同不能互换编号");
        Contract a=id<target?first:second, b=id<target?second:first;
        long actor=((CurrentUser)auth.getPrincipal()).id();
        String reason=reason(body);
        update(id,"~swap-"+UUID.randomUUID());
        update(target,a.no());
        update(id,b.no());
        BusinessNumberPool.swapContractReservationPointers(jdbc,id,a.no(),target,b.no());
        log(jdbc,"swap",id,target,a.no(),b.no(),reason,actor);
        log(jdbc,"swap",target,id,b.no(),a.no(),reason,actor);
        return Map.of("contractA",Map.of("id",id,"old_contract_no",a.no(),"contract_no",b.no()),
                      "contractB",Map.of("id",target,"old_contract_no",b.no(),"contract_no",a.no()));
    }

    private void update(long id,String no) {
        jdbc.update("UPDATE erp_contract SET contract_no=? WHERE id=?",no,id);
    }

    static void log(JdbcTemplate jdbc,String action,long id,Long peer,String oldNo,String no,String reason,long actor) {
        jdbc.update("""
            INSERT INTO erp_contract_number_log(action,contract_id,peer_contract_id,old_contract_no,new_contract_no,reason,actor_identity_id)
            VALUES(?,?,?,?,?,?,?)
            """,action,id,peer,oldNo,no,reason,actor);
    }

    @GetMapping("/{id}/number-logs")
    @PreAuthorize("hasAuthority('contract:read')")
    public List<Map<String,Object>> numberLogs(@PathVariable long id) { return logs(jdbc,id); }

    static List<Map<String,Object>> logs(JdbcTemplate jdbc,long id) {
        return jdbc.queryForList("""
            SELECT l.id,l.action,l.old_contract_no,l.new_contract_no,l.peer_contract_id,c.title peer_contract_title,
                   l.reason,i.display_name actor_name,l.created_at
            FROM erp_contract_number_log l JOIN erp_identity i ON i.id=l.actor_identity_id
            LEFT JOIN erp_contract c ON c.id=l.peer_contract_id WHERE l.contract_id=? ORDER BY l.id DESC LIMIT 20
            """,id);
    }
}
