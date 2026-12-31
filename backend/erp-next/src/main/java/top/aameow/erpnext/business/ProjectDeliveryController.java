package top.aameow.erpnext.business;

import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.auth.CurrentUser;
import top.aameow.erpnext.files.PrivateFileStorage;

@RestController
@RequestMapping("/api/business/projects/{project}/deliveries")
public class ProjectDeliveryController {
    private final JdbcTemplate db;
    private final PrivateFileStorage storage;

    public ProjectDeliveryController(JdbcTemplate db, PrivateFileStorage storage) {
        this.db=db;
        this.storage=storage;
    }

    private void checkProject(long id) {
        if (!Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM erp_project WHERE id=? AND service_type IN
            ('fire_inspection','fire_assessment','fire_evaluation','other'))
            """,Boolean.class,id))) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"未找到技术服务项目");
    }

    private boolean can(Authentication user,String permission) {
        return user.getAuthorities().stream().anyMatch(a->permission.equals(a.getAuthority()));
    }

    @GetMapping
    @PreAuthorize("hasAuthority('project:read') and hasAuthority('report:read')")
    public List<Map<String,Object>> list(@PathVariable long project,Authentication user) {
        checkProject(project);
        var rows=db.queryForList("""
            SELECT d.id,d.project_id,d.service_type,d.title,d.report_no,d.registered_on,d.notes,d.revision,d.updated_at,d.updated_by,u.display_name updated_name FROM erp_project_delivery d
            JOIN erp_identity u ON u.id=d.updated_by WHERE d.project_id=? ORDER BY d.id DESC
            """,project);
        if (can(user,"file:read") && can(user,"report:photo:read")) {
            Map<Long,List<Map<String,Object>>> photos=new HashMap<>();
            for (var f:db.queryForList("""
                SELECT p.delivery_id,p.kind,p.file_id,f.original_name,f.media_type,f.byte_size
                FROM erp_project_delivery_photo p JOIN erp_project_delivery d ON d.id=p.delivery_id
                JOIN erp_file_object f ON f.id=p.file_id WHERE d.project_id=? ORDER BY p.file_id
                """,project)) {
                photos.computeIfAbsent((Long)f.get("delivery_id"),k->new ArrayList<>()).add(f);
            }
            for(var row:rows) row.put("photos",photos.getOrDefault(row.get("id"),List.of()));
        }
        return rows;
    }

    public record Entry(Long id,Integer revision,String title,String reportNo,String notes,String serviceType,
                        List<String> serviceTypes,Map<String,String> reportNos) {
        public Entry(Long id,Integer revision,String title,String reportNo,String notes,String serviceType){
            this(id,revision,title,reportNo,notes,serviceType,null,null);
        }
        public Entry(Long id,Integer revision,String title,String reportNo,String notes){this(id,revision,title,reportNo,notes,null);}
    }

    private static String text(String value,int max) {
        String s=Objects.toString(value,"").strip();
        if(s.length()>max) throw bad("登记内容超出长度限制");
        return s;
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,message);
    }

    @Transactional
    public Map<String,Long> save(long project,Entry b,List<MultipartFile> report,List<MultipartFile> signature,Authentication user) {
        return Map.of("id",(Long)save(project,b,null,report,signature,user).get("id"));
    }

    @PostMapping(consumes="multipart/form-data")
    @Transactional
    @PreAuthorize("hasAuthority('project:read') and hasAuthority('project:write') and hasAuthority('report:read') and hasAuthority('report:write')")
    public Map<String,Object> save(@PathVariable long project,@RequestPart("entry") Entry b,
        @RequestPart(value="photos",required=false) List<MultipartFile> photos,
        @RequestPart(value="report",required=false) List<MultipartFile> report,
        @RequestPart(value="signature",required=false) List<MultipartFile> signature,Authentication user) {
        // Serialize service additions and simultaneous deliveries on the same project.
        if(db.queryForList("SELECT id FROM erp_project WHERE id=? AND service_type<>'maintenance' FOR UPDATE",project).isEmpty())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"未找到技术服务项目");
        Map<String,String> numbers=new HashMap<>();
        for(var row:ProjectServiceNumbers.rows(db,project))
            numbers.put((String)row.get("service_type"),(String)row.get("project_no"));
        var types=new LinkedHashSet<String>();
        if(b.serviceTypes()!=null)types.addAll(b.serviceTypes());
        else if(b.serviceType()!=null)types.add(b.serviceType());
        else if(numbers.size()==1)types.addAll(numbers.keySet());
        if(types.isEmpty() || !numbers.keySet().containsAll(types))throw bad("请选择本项目的服务进行交付");
        if(b.id()!=null && types.size()!=1)throw bad("编辑登记时只能选择一项服务");
        long actor=((CurrentUser)user.getPrincipal()).id();
        String title=text(b.title(),240),notes=text(b.notes(),1000);
        if(title.isEmpty()) throw bad("请填写报告名称");
        int count=(photos==null?0:photos.size())+(report==null?0:report.size())+(signature==null?0:signature.size());
        if(count>0) {
            if(!can(user,"file:upload") || !can(user,"report:photo:write"))
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,"没有上传登记照片的权限");
            if(count>20)throw bad("每次最多上传 20 张登记照片");
        }
        List<Long> ids=new ArrayList<>();
        for(String type:types) {
            String no=text(b.reportNos()==null?null:b.reportNos().get(type),120);
            if(no.isEmpty() && types.size()==1)no=text(b.reportNo(),120);
            if(no.isEmpty())no=numbers.get(type);
            if(b.id()==null) {
                ids.add(db.queryForObject("""
                    INSERT INTO erp_project_delivery(project_id,service_type,title,report_no,notes,updated_by)
                    VALUES(?,?,?,?,?,?) RETURNING id
                    """,Long.class,project,type,title,no,notes,actor));
            } else {
                if(db.update("""
                    UPDATE erp_project_delivery SET title=?,report_no=?,
                    notes=?,updated_by=?,updated_at=localtimestamp,revision=revision+1 WHERE id=? AND project_id=? AND revision=? AND service_type=?
                    """,title,no,notes,actor,b.id(),project,b.revision(),type)!=1)
                    throw new ResponseStatusException(HttpStatus.CONFLICT,"登记已变更，请重新打开后核对");
                ids.add(b.id());
            }
        }
        attach(ids,actor,"delivery",photos);
        attach(ids,actor,"report",report);
        attach(ids,actor,"signature",signature);
        if(!ProjectServiceNumbers.pendingMulti(db,project))
            db.update("UPDATE erp_project SET status='completed',progress=100,updated_at=localtimestamp WHERE id=?",project);
        else
            db.update("UPDATE erp_project SET status=CASE WHEN status='planned' THEN 'in_progress' ELSE status END,updated_at=localtimestamp WHERE id=?",project);
        db.update("INSERT INTO erp_project_log(project_id,actor_identity_id,log_type,content) VALUES(?,?,'delivery',?)",
            project,actor,(b.id()==null?"交付登记 · ":"更新交付登记 · ")+title);
        return Map.of("id",ids.get(0),"ids",ids);
    }

    private void attach(List<Long> ids,long actor,String kind,List<MultipartFile> photos) {
        if(photos==null)return;
        for(var photo:photos) {
            if(!"image/jpeg".equals(photo.getContentType()) && !"image/png".equals(photo.getContentType()))
                throw bad("请上传 JPG 或 PNG 格式的照片");
            var file=storage.store(photo);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
                @Override public void afterCompletion(int status){
                    if(status==STATUS_ROLLED_BACK)storage.deleteQuietly(file.key());
                }
            });
            long fileId=db.queryForObject("""
                INSERT INTO erp_file_object(storage_key,original_name,media_type,byte_size,sha256,uploaded_by)
                VALUES(?,?,?,?,?,?) RETURNING id
                """,Long.class,file.key(),file.originalName(),file.mediaType(),file.size(),file.sha256(),actor);
            for(long id:ids)
                db.update("INSERT INTO erp_project_delivery_photo(delivery_id,kind,file_id) VALUES(?,?,?)",id,kind,fileId);
        }
    }
}
