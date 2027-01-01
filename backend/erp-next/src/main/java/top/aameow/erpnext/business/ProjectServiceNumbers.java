package top.aameow.erpnext.business;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

/** One project and its service-specific business numbers. Project.project_no remains the primary compatibility key. */
final class ProjectServiceNumbers {
    static final Set<String> TECHNICAL = Set.of("fire_inspection","fire_assessment","fire_evaluation","other");
    private ProjectServiceNumbers() {}
    // API lists retain their array shape and never multiply project rows.
    static final String PROJECTION = """
        (SELECT string_agg(s.service_type,',' ORDER BY (s.service_type=p.service_type) DESC,s.service_type)
         FROM erp_project_service_number s WHERE s.project_id=p.id) AS service_types,
        (SELECT json_agg(json_build_object('service_type',s.service_type,'project_no',s.project_no) ORDER BY (s.service_type=p.service_type) DESC,s.service_type)::text
         FROM erp_project_service_number s WHERE s.project_id=p.id) AS service_number_json
        """;
    static List<String> read(Object raw) {
        if(!(raw instanceof Collection<?> v) || v.isEmpty() || v.size()>TECHNICAL.size())
            throw bad("请选择一至四种技术服务");
        Set<String> out=new LinkedHashSet<>();
        for(Object item:v) if(!(item instanceof String s) || !TECHNICAL.contains(s) || !out.add(s))
            throw bad("技术服务类别无效、重复或包含维保");
        return List.copyOf(out);
    }
    static List<Map<String,Object>> rows(JdbcTemplate db,long project){
        return db.queryForList("""
            SELECT s.service_type,s.project_no FROM erp_project_service_number s JOIN erp_project p ON p.id=s.project_id
            WHERE p.id=? ORDER BY (s.service_type=p.service_type) DESC,s.service_type
            """,project);
    }
    static List<String> types(JdbcTemplate db,long project){
        return db.queryForList("SELECT service_type FROM erp_project_service_number WHERE project_id=? ORDER BY service_type",String.class,project);
    }
    static List<String> contractTypes(JdbcTemplate db,long contract) {
        var types=db.queryForList("SELECT service_type FROM erp_contract_service WHERE contract_id=? ORDER BY service_type",String.class,contract);
        return types.isEmpty()?db.queryForList("SELECT service_type FROM erp_contract WHERE id=? AND service_type<>'comprehensive'",String.class,contract):types;
    }
    static List<Long> contracts(JdbcTemplate db,long project) {
        return db.queryForList("""
            SELECT contract_id FROM erp_contract_project WHERE project_id=?
            UNION SELECT contract_id FROM erp_project WHERE id=? AND contract_id IS NOT NULL ORDER BY contract_id
            """,Long.class,project,project);
    }
    // Caller holds the contract row lock. Never consolidate existing separate archives.
    static void requireUnoccupied(JdbcTemplate db,long contract,long exceptProject,Collection<String> types) {
        for(String type:types){
            if("maintenance".equals(type))continue;
            if(Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT FROM erp_project p JOIN erp_project_service_number s ON s.project_id=p.id
                WHERE p.id<>? AND s.service_type=? AND (p.contract_id=? OR EXISTS(
                    SELECT FROM erp_contract_project cp WHERE cp.project_id=p.id AND cp.contract_id=?)))
                """,Boolean.class,exceptProject,type,contract,contract)))
                throw conflict("该合同已有其他项目覆盖所选服务，请保留原项目及编号");
        }
    }
    static void add(JdbcTemplate db,long pid,Long cid,long actor,BusinessNumberPool.Reservation r){
        db.update("INSERT INTO erp_project_service_number(project_id,service_type,project_no) VALUES(?,?,?)",pid,r.serviceType(),r.number());
        consume(db,pid,cid,actor,r);
    }
    static void consume(JdbcTemplate db,long pid,Long cid,long actor,BusinessNumberPool.Reservation r){
        if(r.id()==null) BusinessNumberPool.claimManualProjectNumber(db,r.number(),r.serviceType(),cid,pid,actor);
        else BusinessNumberPool.consume(db,r.id().toString(),actor,cid,pid);
    }
    static Map<String,BusinessNumberPool.Reservation> lockNumbers(JdbcTemplate db,Map<String,Object> body,List<String> types,long actor){
        var result=new LinkedHashMap<String,BusinessNumberPool.Reservation>();
        String single=Objects.toString(body.get("manualProjectNo"),"").strip();
        Object raw=body.get("manualProjectNos");
        if(!single.isEmpty() || raw!=null){
            if(!single.isEmpty()){
                if(types.size()!=1 || raw!=null) throw bad("单个项目编号仅适用于单服务");
                raw=Map.of(types.get(0),single);
            }
            if(!(raw instanceof Map<?,?> numbers) || !numbers.keySet().equals(new HashSet<>(types)))
                throw bad("线下编号必须与所选服务一一对应");
            var used=new HashSet<String>();
            for(String type:new TreeSet<>(types)){
                if(!(numbers.get(type) instanceof String input)) throw bad("项目编号无效");
                Object id=body.get("numberReservationIds") instanceof Map<?,?> ids?ids.get(type):body.get("numberReservationId");
                if(id!=null && !id.toString().isBlank()) BusinessNumberPool.release(db,id.toString(),actor);
                String no=BusinessNumberPool.prepareManual(db,input,"project",null,null);
                if(!used.add(no)) throw bad("项目服务编号不能重复");
                result.put(type,new BusinessNumberPool.Reservation(null,no,type,"project",null,0,0));
            }
        }else if(!body.containsKey("numberReservationIds")){
            if(types.size()!=1 || body.get("numberReservationId")==null) throw bad("每种服务均需预留项目编号");
            String type=types.get(0);
            result.put(type,BusinessNumberPool.lock(db,body.get("numberReservationId").toString(),type,"project",actor));
        }else{
            if(!(body.get("numberReservationIds") instanceof Map<?,?> ids) || !ids.keySet().equals(new HashSet<>(types))) throw bad("预留编号必须与所选服务一一对应");
            for(String type:new TreeSet<>(types)){
                if(!(ids.get(type) instanceof String id))throw bad("项目编号预留标识无效");
                result.put(type,BusinessNumberPool.lock(db,id,type,"project",actor));
            }
        }
        return result;
    }
    static boolean pendingMulti(JdbcTemplate db,long project){
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT count(*)>1 AND count(*) FILTER(WHERE NOT EXISTS(
              SELECT FROM erp_project_delivery d WHERE d.project_id=s.project_id AND d.service_type=s.service_type))>0
            FROM erp_project_service_number s WHERE s.project_id=?
            """,Boolean.class,project));
    }
    static ResponseStatusException bad(String msg){return new ResponseStatusException(HttpStatus.BAD_REQUEST,msg);}
    static ResponseStatusException conflict(String msg){return new ResponseStatusException(HttpStatus.CONFLICT,msg);}
}
