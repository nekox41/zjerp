package top.aameow.erpnext.business;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.auth.CurrentUser;
import top.aameow.erpnext.files.PrivateFileStorage;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;

@RestController
@RequestMapping("/api/inspection-templates")
public class InspectionTemplateController {
    private final JdbcTemplate jdbc;private final PrivateFileStorage storage;
    public InspectionTemplateController(JdbcTemplate jdbc,PrivateFileStorage storage){this.jdbc=jdbc;this.storage=storage;}
    private static final String DOCX="application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private long actor(Authentication a){return ((CurrentUser)a.getPrincipal()).id();}
    private Map<String,Object> one(String sql,Object...args){var rows=jdbc.queryForList(sql,args);if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"模板或文件不存在");return rows.get(0);}
    private String required(Map<String,Object>b,String key,int max){
        String value=b.get(key) instanceof String s?s.strip():"";
        if(value.isEmpty()||value.length()>max||value.indexOf(0)>=0){
            String label=switch(key){case "kind"->"模板类型";case "system"->"消防系统名称";default->"模板名称";};
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,label+"无效");
        }
        return value;
    }
    private String notes(Map<String,Object> body){
        Object raw=body.get("notes");
        if(raw==null)return "";
        if(!(raw instanceof String text)||text.indexOf(0)>=0)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"模板备注无效");
        if(text.length()>1000)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"备注过长");
        return text;
    }
    private long fileId(Object raw){try{long id=Long.parseLong(raw.toString());if(id>0)return id;}catch(RuntimeException ignored){}throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"文件ID无效");}
    @GetMapping
    @PreAuthorize("hasAuthority('report:read') or hasAuthority('report:template:write')")
    public List<Map<String,Object>> list(Authentication a,@RequestParam(defaultValue="false") boolean includeInactive){
        boolean manager=a.getAuthorities().stream().anyMatch(x->x.getAuthority().equals("report:template:write"));
        return jdbc.queryForList("SELECT t.*,f.original_name,f.byte_size FROM erp_inspection_template t JOIN erp_file_object f ON f.id=t.file_id WHERE (?=1 OR t.active=TRUE) ORDER BY t.template_kind,t.system_name,t.template_name,t.revision_no DESC",manager&&includeInactive?1:0);
    }
    @GetMapping("/systems") @PreAuthorize("hasAuthority('report:read') or hasAuthority('report:photo:read') or hasAuthority('report:template:write')")
    public List<String> systems(){
        Set<String> names=new LinkedHashSet<>(new ReportDocxPhotoInserter().supportedSystems());
        names.addAll(jdbc.query("SELECT DISTINCT system_name FROM erp_inspection_template WHERE template_kind='system' ORDER BY system_name",(rs,i)->rs.getString(1)));
        return new ArrayList<>(names);
    }
    @PostMapping
    @PreAuthorize("hasAuthority('report:template:write') and hasAuthority('file:upload')") @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> create(@RequestBody Map<String,Object>b,Authentication a)throws Exception{
        String kind=required(b,"kind",16),name=required(b,"name",150);
        if(!Set.of("base","system").contains(kind))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"模板类型无效");
        String system="system".equals(kind)?required(b,"system",80):"";
        if(system.contains("{{")||system.contains("}}")||system.contains("[")||system.contains("]")||system.equals("现场检测照片")||system.chars().anyMatch(Character::isISOControl))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"消防系统名称无效");
        if(!Boolean.TRUE.equals(b.get("cleanConfirmed")))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请确认模板已清除旧项目、检测结果、照片、签署及其他不应复用的信息");
        String notes=notes(b);
        var f=one("SELECT * FROM erp_file_object WHERE id=?",fileId(b.get("fileId")));
        if(!(f.get("uploaded_by") instanceof Number owner)||owner.longValue()!=actor(a)||!DOCX.equals(f.get("media_type")))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"请上传自己的 DOCX 模板");
        var path=storage.resolve(f.get("storage_key").toString());
        long size=Files.size(path);
        if(size<=0||size>40L*1024*1024)throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,"模板库原件须小于等于40MB；请清除不需要的样本照片和资源");
        byte[] bytes=Files.readAllBytes(path);
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        if(!hash.equals(f.get("sha256")))throw new ResponseStatusException(HttpStatus.CONFLICT,"模板原件校验失败");
        InspectionTemplateComposer.Info info;
        try{info=InspectionTemplateComposer.inspect(bytes,"base".equals(kind));}
        catch(org.xml.sax.SAXException|java.io.IOException e){
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"无法解析 DOCX 模板，请检查文件内容",e);
        }
        // Serialize template revision allocation with an existing stable row; never replace an old revision.
        jdbc.queryForObject("SELECT id FROM erp_permission WHERE code='report:template:write' FOR UPDATE",Long.class);
        int next=jdbc.queryForObject("SELECT COALESCE(MAX(revision_no),0)+1 FROM erp_inspection_template WHERE template_kind=? AND system_name=? AND template_name=?",Integer.class,kind,system,name);
        jdbc.update("INSERT INTO erp_inspection_template(template_kind,system_name,template_name,revision_no,file_id,sha256,notes,created_by) VALUES(?,?,?,?,?,?,?,?)",kind,system,name,next,f.get("id"),hash,notes,actor(a));
        long id=jdbc.queryForObject("SELECT lastval()",Long.class);
        
        return Map.of("id",id,"revisionNo",next,"tables",info.tables(),"rows",info.rows());
    }
    @PostMapping("/starter")
    @PreAuthorize("hasAuthority('report:template:write') and hasAuthority('file:upload')") @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> createStarter(@RequestBody Map<String,Object>b,Authentication a)throws Exception{
        String name=required(b,"name",150),notes=notes(b);
        if(!Boolean.TRUE.equals(b.get("confirmed")))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请确认该基础模板仅为空白起点，需公司实际版式验收");
        if(!(b.get("sections") instanceof List<?> list)||list.size()>4||list.stream().anyMatch(x->!(x instanceof String)||!InspectionBaseStarter.OPTIONAL.contains(x)))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"公共模板可选分区无效");
        Set<String> sections=new HashSet<>();for(Object x:list)sections.add(x.toString());
        jdbc.queryForObject("SELECT id FROM erp_permission WHERE code='report:template:write' FOR UPDATE",Long.class);
        int next=jdbc.queryForObject("SELECT COALESCE(MAX(revision_no),0)+1 FROM erp_inspection_template WHERE template_kind='base' AND system_name='' AND template_name=?",Integer.class,name);
        byte[] bytes=InspectionBaseStarter.create(sections);var info=InspectionTemplateComposer.inspect(bytes,true);
        var stored=storage.storeBytes(bytes,"基础检测报告-v"+next+".docx",DOCX);
        org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){
            @Override public void afterCompletion(int status){if(status==STATUS_ROLLED_BACK)storage.deleteQuietly(stored.key());}
        });
        jdbc.update("INSERT INTO erp_file_object(storage_key,original_name,media_type,byte_size,sha256,uploaded_by) VALUES(?,?,?,?,?,?)",stored.key(),stored.originalName(),stored.mediaType(),stored.size(),stored.sha256(),actor(a));
        long file=jdbc.queryForObject("SELECT lastval()",Long.class);
        jdbc.update("INSERT INTO erp_inspection_template(template_kind,system_name,template_name,revision_no,file_id,sha256,notes,created_by) VALUES('base','',?,?,?,?,?,?)",name,next,file,stored.sha256(),notes,actor(a));
        long id=jdbc.queryForObject("SELECT lastval()",Long.class);
        return Map.of("id",id,"revisionNo",next,"tables",info.tables(),"rows",info.rows());
    }
    @PutMapping("/{id}/active")
    @PreAuthorize("hasAuthority('report:template:write')") @Transactional
    public Map<String,Object> active(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a){
        one("SELECT id FROM erp_inspection_template WHERE id=? FOR UPDATE",id);
        if(!(b.get("active") instanceof Boolean value))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"启用状态必须为布尔值");
        jdbc.update("UPDATE erp_inspection_template SET active=? WHERE id=?",value,id);
        return Map.of("id",id,"active",value);
    }
}
