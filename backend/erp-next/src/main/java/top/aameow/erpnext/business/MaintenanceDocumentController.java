package top.aameow.erpnext.business;

import java.io.IOException;
import java.time.LocalDate;
import java.util.*;
import org.apache.pdfbox.Loader;
import org.springframework.http.*;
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
@RequestMapping("/api/maintenance")
public class MaintenanceDocumentController {
    private static final String FIXED_COMPANY=MaintenanceCardRenderer.FIXED_COMPANY;
    private final JdbcTemplate jdbc;
    private final PrivateFileStorage storage;
    private final MaintenanceCardRenderer renderer;
    public MaintenanceDocumentController(JdbcTemplate jdbc,PrivateFileStorage storage,MaintenanceCardRenderer renderer){
        this.jdbc=jdbc;this.storage=storage;this.renderer=renderer;
    }
    private static ResponseStatusException bad(String msg){return new ResponseStatusException(HttpStatus.BAD_REQUEST,msg);}
    private long actor(Authentication a){return ((CurrentUser)a.getPrincipal()).id();}
    private Map<String,Object> one(String sql,Object...args){
        return jdbc.queryForList(sql,args).stream().findFirst().orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"记录不存在"));
    }
    private String field(Map<String,Object>b,String key,int max,boolean required){
        String s=Objects.toString(b.get(key),"").trim();
        if((required&&s.isBlank())||s.length()>max){
            String label=switch(key){
                case "name" -> "名称";
                case "phone" -> "联系电话";
                case "systems" -> "维保系统";
                case "leader" -> "负责人";
                case "company" -> "维保单位";
                case "code" -> "维保卡编号";
                case "startsOn" -> "开始日期";
                case "endsOn" -> "结束日期";
                case "notes" -> "备注";
                default -> key;
            };
            throw bad(label+(s.isBlank()?"不能为空":"不能超过"+max+"个字符"));
        }
        return s;
    }
    private long number(Map<String,Object>b,String key){
        try{long n=Long.parseLong(Objects.toString(b.get(key),""));if(n<=0)throw new IllegalArgumentException();return n;}catch(IllegalArgumentException e){throw bad(switch(key){
            case "materialId" -> "资料编号无效";
            case "contractId" -> "合同编号无效";
            case "cardId" -> "维保卡编号无效";
            default -> "文件编号无效";
        });}
    }
    private Map<String,Object> scope(long project,long contract,boolean lock){
        return one("""
            SELECT p.name project_name,p.manager_employee_id,e.full_name leader,e.phone,t.full_name technical_lead_name,
                   p.planned_start starts_on,p.planned_end ends_on,c.contract_no,c.starts_on contract_start,c.ends_on contract_end
            FROM erp_contract_project cp JOIN erp_project p ON p.id=cp.project_id
            JOIN erp_contract c ON c.id=cp.contract_id LEFT JOIN erp_employee e ON e.id=p.manager_employee_id
            LEFT JOIN erp_employee t ON t.id=p.technical_lead_employee_id
            WHERE cp.project_id=? AND cp.contract_id=? AND p.service_type='maintenance' AND (
              c.service_type='maintenance' OR EXISTS(SELECT 1 FROM erp_contract_service cs WHERE cs.contract_id=c.id AND cs.service_type='maintenance')
            )
            """+(lock?" FOR UPDATE OF cp,p,c":""),project,contract);
    }
    private Map<String,Object> projectScope(long project,boolean lock){
        return one("""
            SELECT p.id project_id,p.name project_name,p.planned_start starts_on,p.planned_end ends_on,
                   p.manager_employee_id,e.full_name leader,e.phone,t.full_name technical_lead_name
            FROM erp_project p LEFT JOIN erp_employee e ON e.id=p.manager_employee_id
            LEFT JOIN erp_employee t ON t.id=p.technical_lead_employee_id
            WHERE p.id=? AND p.service_type='maintenance'
            """+(lock?" FOR UPDATE OF p":""),project);
    }
    private Long linkedContract(long project){
        return jdbc.queryForList("""
            SELECT cp.contract_id FROM erp_contract_project cp JOIN erp_contract c ON c.id=cp.contract_id
            LEFT JOIN erp_maintenance_project mp ON mp.project_id=cp.project_id
            WHERE cp.project_id=? AND (c.service_type='maintenance' OR EXISTS(
              SELECT 1 FROM erp_contract_service cs WHERE cs.contract_id=c.id AND cs.service_type='maintenance'
            ))
            ORDER BY CASE WHEN cp.contract_id=mp.current_contract_id THEN 0 ELSE 1 END,cp.contract_id DESC LIMIT 1
            """,Long.class,project).stream().findFirst().orElse(null);
    }
    private long archiveContract(long project,Long choice){
        Long target=choice==null?linkedContract(project):choice;
        if(target==null)throw new ResponseStatusException(HttpStatus.CONFLICT,"项目尚未关联维保合同");
        scope(project,target,true);
        return target;
    }
    private String resolveCode(String requested,String previous,boolean save){
        String no=requested.trim();
        if(no.isEmpty()&&previous!=null)no=previous;
        if(no.equals(previous))return no;
        long last=lastNumber(save);
        if(no.isEmpty())no=nextCode(last);
        if(no.length()>100||reservedCode(no))throw new ResponseStatusException(HttpStatus.CONFLICT,"维保卡编号无效或已使用");
        if(save&&no.matches("[0-9]{1,18}"))
            jdbc.update("UPDATE erp_maintenance_card_sequence SET last_number=? WHERE id=1",Math.max(last,Long.parseLong(no)));
        return no;
    }
    private String previewCode(long project,Long contract,Map<String,Object>b){
        String previous=null;
        if(b.get("cardId")!=null){
            var card=one("SELECT contract_id,code FROM erp_maintenance_card WHERE project_id=? AND id=?",project,number(b,"cardId"));
            if(contract!=null&&!contract.equals(card.get("contract_id")))throw bad("维保卡不属于当前合同");
            previous=card.get("code").toString();
        }
        return resolveCode(field(b,"code",100,false),previous,false);
    }
    private String phone(String raw){
        String value=raw.trim().replaceFirst("^0371-53392119\\s*[/／]\\s*","");
        if(value.length()>200||!value.replaceAll("[ ()（）]","").matches("(?i)\\+?[0-9]{2,15}(?:-[0-9]{1,12})*(?:(?:转|#|ext\\.?|x)[0-9]{1,8})?")
                ||value.replaceAll("[^0-9]","").length()<5)throw bad("请输入有效的手机号、座机或分机");
        return value;
    }
    private void cardHistory(Map<String,Object> result,long project,Long contract){
        result.put("history",jdbc.queryForList("""
            SELECT h.* FROM erp_card_registration_history h JOIN erp_maintenance_card c ON c.id=h.card_id
            WHERE c.project_id=? AND (?::bigint IS NULL OR c.contract_id=?) ORDER BY replaced_at DESC
            """,project,contract,contract));
    }
    private CardInput projectInput(Map<String,Object>b,Map<String,Object>s,String code){
        Map<String,Object> values=new HashMap<>(b);
        values.put("startsOn",Objects.toString(s.get("starts_on"),""));
        values.put("endsOn",Objects.toString(s.get("ends_on"),""));
        if(values.get("phone")==null||values.get("phone").toString().isBlank())values.put("phone",s.get("phone"));
        return input(values,s,code);
    }
    private String code(long n){return String.format(Locale.ROOT,"%07d",n);}
    private long lastNumber(boolean lock){return jdbc.queryForObject("SELECT last_number FROM erp_maintenance_card_sequence WHERE id=1"+(lock?" FOR UPDATE":""),Long.class);}
    private boolean reservedCode(String no){return jdbc.queryForObject("SELECT (SELECT COUNT(*) FROM erp_maintenance_card WHERE code=?)+(SELECT COUNT(*) FROM erp_maintenance_card_legacy_number WHERE code=?)",Integer.class,no,no)>0;}
    private String nextCode(long n){do{n=Math.addExact(n,1);}while(reservedCode(code(n)));return code(n);}
    private record CardInput(MaintenanceCardRenderer.Card card,LocalDate start,LocalDate end){}
    private CardInput input(Map<String,Object>b,Map<String,Object>scope,String code){
        LocalDate start,end;
        try{
            Object rawStart=scope.get("starts_on"),rawEnd=scope.get("ends_on");
            start=LocalDate.parse(rawStart==null?field(b,"startsOn",10,true):rawStart.toString().substring(0,10));
            end=LocalDate.parse(rawEnd==null?field(b,"endsOn",10,true):rawEnd.toString().substring(0,10));
        }catch(java.time.DateTimeException ex){throw bad("请先在项目工作台填写有效的维保服务开始日期和结束日期");}
        if(end.isBefore(start))throw bad("结束日期不能早于开始日期");
        String company=field(b,"company",255,false);
        if(company.isBlank())company=FIXED_COMPANY;
        String leader=field(scope,"leader",100,false);
        if(leader.isBlank())leader=field(b,"leader",100,false);
        return new CardInput(new MaintenanceCardRenderer.Card(
            Objects.toString(scope.get("project_name"),""),company,
            leader,phone(field(b,"phone",255,true)),code,start+" 至 "+end,field(b,"systems",4000,true)),start,end);
    }
    private List<Map<String,Object>> recommendedMaterialsForManager(Object managerIdObj){
        if(!(managerIdObj instanceof Number n))return List.of();
        return jdbc.queryForList("""
            SELECT m.*,f.original_name,f.sha256,f.byte_size,e.full_name employee_name,e.certificate_no employee_certificate_no
            FROM erp_maintenance_material m
            JOIN erp_file_object f ON f.id=m.file_id
            LEFT JOIN erp_employee e ON e.id=m.employee_id
            WHERE m.active=TRUE AND m.employee_id=?
            ORDER BY m.id DESC
            """,n.longValue());
    }
    @GetMapping("/projects/{project}/cards")
    @PreAuthorize("hasAuthority('maintenance:read') or hasAuthority('project:read')")
    public Map<String,Object> projectDocuments(@PathVariable long project){
        Map<String,Object> result=new LinkedHashMap<>(projectScope(project,false));
        cardHistory(result,project,null);
        result.put("contractId",linkedContract(project));result.put("nextCode",nextCode(lastNumber(false)));
        result.put("cards",jdbc.queryForList("SELECT c.*,f.original_name FROM erp_maintenance_card c JOIN erp_file_object f ON f.id=c.file_id WHERE c.project_id=? ORDER BY c.id DESC",project));
        result.put("materials",jdbc.queryForList("""
            SELECT a.*,f.original_name,f.sha256,f.byte_size,m.employee_id,e.full_name employee_name,c.contract_no
            FROM erp_maintenance_material_archive a
            JOIN erp_file_object f ON f.id=a.file_id
            JOIN erp_maintenance_material m ON m.id=a.material_id
            LEFT JOIN erp_employee e ON e.id=m.employee_id
            LEFT JOIN erp_contract c ON c.id=a.contract_id
            WHERE a.project_id=?
            ORDER BY a.id DESC
            """,project));
        result.put("recommendedMaterials",recommendedMaterialsForManager(result.get("manager_employee_id")));
        return result;
    }
    @PostMapping("/projects/{project}/preview")
    @PreAuthorize("hasAuthority('maintenance:write') or hasAuthority('project:write')")
    public ResponseEntity<byte[]> projectPreview(@PathVariable long project,@RequestBody Map<String,Object>b)throws IOException{
        Map<String,Object> s=projectScope(project,false);String no=previewCode(project,null,b);
        byte[] pdf=renderer.render(projectInput(b,s,no).card());
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION,"inline; filename=maintenance-card.pdf").body(pdf);
    }
    private long persistCardPdf(byte[] pdf,Authentication a){
        var stored=storage.storeBytes(pdf,"maintenance-card.pdf","application/pdf");
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
            @Override public void afterCompletion(int status){if(status==STATUS_ROLLED_BACK)storage.deleteQuietly(stored.key());}
        });
        jdbc.update("INSERT INTO erp_file_object(storage_key,original_name,media_type,byte_size,sha256,uploaded_by) VALUES(?,?,?,?,?,?)",
            stored.key(),stored.originalName(),stored.mediaType(),stored.size(),stored.sha256(),actor(a));
        return jdbc.queryForObject("SELECT lastval()",Long.class);
    }
    private void deleteFileIfUnused(long fileId){
        Integer refs=jdbc.queryForObject("""
            SELECT (SELECT COUNT(*) FROM erp_maintenance_card WHERE file_id=?)
                 + (SELECT COUNT(*) FROM erp_contract_file WHERE file_id=?)
                 + (SELECT COUNT(*) FROM erp_maintenance_material WHERE file_id=?)
                 + (SELECT COUNT(*) FROM erp_maintenance_material_archive WHERE file_id=?)
                 + (SELECT COUNT(*) FROM erp_file_reference WHERE file_id=?)
            """,Integer.class,fileId,fileId,fileId,fileId,fileId);
        if(refs!=null&&refs==0){
            List<Map<String,Object>> rows=jdbc.queryForList("SELECT storage_key FROM erp_file_object WHERE id=?",fileId);
            if(!rows.isEmpty()){
                String key=Objects.toString(rows.get(0).get("storage_key"),"");
                jdbc.update("DELETE FROM erp_file_object WHERE id=?",fileId);
                if(!key.isBlank()){
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
                        @Override public void afterCommit(){storage.deleteQuietly(key);}
                    });
                }
            }
        }
    }
    @PostMapping("/projects/{project}/cards")
    @PreAuthorize("hasAuthority('maintenance:write') or hasAuthority('project:write')")
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> createProjectCard(@PathVariable long project,@RequestBody Map<String,Object>b,Authentication a)throws IOException{
        Map<String,Object> s=projectScope(project,true);
        long contract=archiveContract(project,b.get("contractId")==null?null:number(b,"contractId"));
        String no=resolveCode(field(b,"code",100,false),null,true);
        CardInput v=projectInput(b,s,no);var card=v.card();byte[] pdf=renderer.render(card);
        long file=persistCardPdf(pdf,a);
        jdbc.update("INSERT INTO erp_maintenance_card(project_id,contract_id,file_id,code,project_name,company,leader,phone,systems,starts_on,ends_on,created_by) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
            project,contract,file,no,card.name(),card.company(),card.leader(),card.phone(),card.system1(),v.start(),v.end(),actor(a));
        long id=jdbc.queryForObject("SELECT lastval()",Long.class);
        jdbc.update("INSERT INTO erp_contract_file(contract_id,file_id,file_type,title,created_by) VALUES(?,?,?,?,?)",contract,file,"maintenance_card","维保公示卡 "+no,actor(a));
        return one("SELECT * FROM erp_maintenance_card WHERE id=?",id);
    }

    @PostMapping(value="/projects/{project}/cards/upload",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('maintenance:write') or hasAuthority('project:write')")
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> uploadProjectCard(@PathVariable long project,
            @RequestPart("file") MultipartFile file,
            @RequestParam(required=false) Long contractId,
            @RequestParam(required=false) Long replaceCardId,
            @RequestParam(required=false) Long expectedFileId,
            @RequestParam(required=false) String code,
            @RequestParam(required=false,defaultValue="河南众基消防技术有限公司") String company,
            @RequestParam(required=false) String leader,
            @RequestParam(required=false) String phone,
            Authentication a) throws IOException {
        if(file==null||file.isEmpty()) throw bad("请选择维保卡 PDF 文件");
        if(file.getSize()>25L*1024*1024) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,"PDF 文件不能超过 25MB");
        Map<String,Object> s=projectScope(project,true);
        long contract=archiveContract(project,contractId);
        Map<String,Object> old=null;
        if(replaceCardId!=null){
            old=one("SELECT * FROM erp_maintenance_card WHERE id=? AND project_id=? AND contract_id=? FOR UPDATE",replaceCardId,project,contract);
            if(!"手动上传的维保卡 PDF".equals(old.get("systems")))throw bad("仅支持替换手动上传的原件");
            requireVersion(old,expectedFileId);
        }
        String no=resolveCode(Objects.toString(code,""),old==null?null:old.get("code").toString(),true);
        String contentType=Objects.toString(file.getContentType(),"").split(";")[0].trim().toLowerCase(Locale.ROOT);
        if(!"application/pdf".equals(contentType)) throw bad("仅支持 PDF 文件");
        var stored=storage.store(file);
        try {
            try(var pdf=Loader.loadPDF(stored.path().toFile())) {
                if(pdf.isEncrypted()||pdf.getNumberOfPages()!=1)
                    throw bad("维保卡必须为未加密的单页 PDF");
            } catch(IOException ex) { throw bad("文件不是有效或可读取的 PDF"); }
            LocalDate start,end;
            try {
                String rawStart=Objects.toString(s.get("starts_on"),"");
                String rawEnd=Objects.toString(s.get("ends_on"),"");
                if(rawStart.length()<10||rawEnd.length()<10) throw new java.time.DateTimeException("missing service dates");
                start=LocalDate.parse(rawStart.substring(0,10));
                end=LocalDate.parse(rawEnd.substring(0,10));
            } catch(java.time.DateTimeException ex) {
                throw bad("请先在项目工作台填写有效的维保服务开始日期和结束日期");
            }
            if(end.isBefore(start)) throw bad("项目维保服务结束日期不能早于开始日期");
            String cardCompany=company==null||company.isBlank()?FIXED_COMPANY:company.trim();
            String cardLeader=leader==null?"":leader.trim();
            String cardPhone=phone==null||phone.isBlank()?Objects.toString(s.get("phone"),"").trim():phone.trim();
            cardPhone=phone(cardPhone);

            if(cardCompany.length()>255||cardLeader.length()>100||cardPhone.length()>255) throw bad("维保卡信息超出长度限制");
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
                @Override public void afterCompletion(int status){if(status==STATUS_ROLLED_BACK)storage.deleteQuietly(stored.key());}
            });
            jdbc.update("INSERT INTO erp_file_object(storage_key,original_name,media_type,byte_size,sha256,uploaded_by) VALUES(?,?,?,?,?,?)",
                stored.key(),stored.originalName(),"application/pdf",stored.size(),stored.sha256(),actor(a));
            long fileId=jdbc.queryForObject("SELECT lastval()",Long.class);
            if(old!=null){
                return replacePdf(old,fileId,no,s.get("project_name"),cardCompany,cardLeader,cardPhone,
                        "手动上传的维保卡 PDF",start,end,a);
            }
            jdbc.update("INSERT INTO erp_maintenance_card(project_id,contract_id,file_id,code,project_name,company,leader,phone,systems,starts_on,ends_on,created_by) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
                project,contract,fileId,no,s.get("project_name"),cardCompany,cardLeader,cardPhone,"手动上传的维保卡 PDF",start,end,actor(a));
            long id=jdbc.queryForObject("SELECT lastval()",Long.class);
            jdbc.update("INSERT INTO erp_contract_file(contract_id,file_id,file_type,title,created_by) VALUES(?,?,?,?,?)",
                contract,fileId,"maintenance_card","维保公示卡 "+no,actor(a));
            return one("SELECT c.*,f.original_name FROM erp_maintenance_card c JOIN erp_file_object f ON f.id=c.file_id WHERE c.id=?",id);
        } catch(RuntimeException ex) {
            storage.deleteQuietly(stored.key());
            throw ex;
        }
    }

    @GetMapping("/projects/{project}/contracts/{contract}")
    @PreAuthorize("hasAuthority('maintenance:read') or hasAuthority('project:read')")
    public Map<String,Object> documents(@PathVariable long project,@PathVariable long contract){
        Map<String,Object> result=new LinkedHashMap<>(scope(project,contract,false));
        cardHistory(result,project,contract);
        result.put("nextCode",nextCode(lastNumber(false)));
        result.put("cards",jdbc.queryForList("SELECT c.*,f.original_name FROM erp_maintenance_card c JOIN erp_file_object f ON f.id=c.file_id WHERE c.project_id=? AND c.contract_id=? ORDER BY c.id DESC",project,contract));
        result.put("materials",jdbc.queryForList("""
            SELECT a.*,f.original_name,f.sha256,f.byte_size,m.employee_id,e.full_name employee_name
            FROM erp_maintenance_material_archive a
            JOIN erp_file_object f ON f.id=a.file_id
            JOIN erp_maintenance_material m ON m.id=a.material_id
            LEFT JOIN erp_employee e ON e.id=m.employee_id
            WHERE a.project_id=? AND a.contract_id=?
            ORDER BY a.id DESC
            """,project,contract));
        result.put("recommendedMaterials",recommendedMaterialsForManager(result.get("manager_employee_id")));
        return result;
    }
    @PostMapping("/projects/{project}/contracts/{contract}/preview")
    @PreAuthorize("hasAuthority('maintenance:write') or hasAuthority('project:write')")
    public ResponseEntity<byte[]> preview(@PathVariable long project,@PathVariable long contract,@RequestBody Map<String,Object>b)throws IOException{
        Map<String,Object> s=scope(project,contract,false);String no=previewCode(project,contract,b);
        byte[] pdf=renderer.render(input(b,s,no).card());
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION,"inline; filename=maintenance-card.pdf").body(pdf);
    }
    @PostMapping("/projects/{project}/contracts/{contract}/cards")
    @PreAuthorize("hasAuthority('maintenance:write') or hasAuthority('project:write')")
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> create(@PathVariable long project,@PathVariable long contract,@RequestBody Map<String,Object>b,Authentication a)throws IOException{
        Map<String,Object> s=scope(project,contract,true);
        String no=resolveCode(field(b,"code",100,false),null,true);
        CardInput v=input(b,s,no);var card=v.card();
        byte[] pdf=renderer.render(card);
        long file=persistCardPdf(pdf,a);
        jdbc.update("INSERT INTO erp_maintenance_card(project_id,contract_id,file_id,code,project_name,company,leader,phone,systems,starts_on,ends_on,created_by) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
            project,contract,file,no,card.name(),card.company(),card.leader(),card.phone(),card.system1(),v.start(),v.end(),actor(a));
        long id=jdbc.queryForObject("SELECT lastval()",Long.class);
        jdbc.update("INSERT INTO erp_contract_file(contract_id,file_id,file_type,title,created_by) VALUES(?,?,?,?,?)",contract,file,"maintenance_card","维保公示卡 "+no,actor(a));

        return one("SELECT * FROM erp_maintenance_card WHERE id=?",id);
    }
    @PutMapping("/cards/{id}")
    @PreAuthorize("hasAuthority('maintenance:write') or hasAuthority('project:write')")
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> updateCard(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a)throws IOException{
        // Use the same project -> card lock order as replacement uploads.
        long projectId=((Number)one("SELECT project_id FROM erp_maintenance_card WHERE id=?",id).get("project_id")).longValue();
        Map<String,Object> s=projectScope(projectId,true);
        Map<String,Object> existing=one("SELECT * FROM erp_maintenance_card WHERE id=? AND project_id=? FOR UPDATE",id,projectId);
        long contractId=((Number)existing.get("contract_id")).longValue();
        long oldFileId=((Number)existing.get("file_id")).longValue();
        String oldCode=Objects.toString(existing.get("code"),"");
        String oldSystems=Objects.toString(existing.get("systems"),"");
        requireVersion(existing,b.get("fileId"));
        String no=resolveCode(field(b,"code",100,false),oldCode,true);
        String requestedSystems=field(b,"systems",4000,false);
        boolean keepManualPdf="手动上传的维保卡 PDF".equals(oldSystems)&&(requestedSystems.isBlank()||"手动上传的维保卡 PDF".equals(requestedSystems));
        if(keepManualPdf){
            // A registration correction must not move an unchanged PDF into a new service period.
            String phone=phone(field(b,"phone",255,true));
            jdbc.update("UPDATE erp_maintenance_card SET code=?,phone=? WHERE id=?",no,phone,id);
            jdbc.update("UPDATE erp_contract_file SET title=? WHERE contract_id=? AND file_id=? AND file_type='maintenance_card'",
                "维保公示卡 "+no,contractId,oldFileId);
        }else{
            CardInput v=projectInput(b,s,no);var card=v.card();
            byte[] pdf=renderer.render(card);
            long newFileId=persistCardPdf(pdf,a);
            return replacePdf(existing,newFileId,no,card.name(),card.company(),card.leader(),card.phone(),card.system1(),v.start(),v.end(),a);
        }
        return one("SELECT * FROM erp_maintenance_card WHERE id=?",id);
    }
    private void requireVersion(Map<String,Object> card,Object expected){
        if(!card.get("file_id").toString().equals(Objects.toString(expected,"")))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"文件版本已变化，请刷新后重新操作");
    }
    private Map<String,Object> replacePdf(Map<String,Object> old,long file,String no,Object name,String company,
            String leader,String phone,String systems,LocalDate start,LocalDate end,Authentication a){
        long previous=((Number)old.get("file_id")).longValue();
        Object contract=old.get("contract_id");
        // trg_card_pdf_changed snapshots the old registration and resets both flags atomically.
        jdbc.update("UPDATE erp_maintenance_card SET file_id=?,code=?,project_name=?,company=?,leader=?,phone=?,systems=?,starts_on=?,ends_on=? WHERE id=?",
            file,no,name,company,leader,phone,systems,start,end,old.get("id"));
        int updated=jdbc.update("UPDATE erp_contract_file SET file_id=?,title=? WHERE contract_id=? AND file_id=? AND file_type='maintenance_card'",
            file,"维保公示卡 "+no,contract,previous);
        if(updated==0)jdbc.update("INSERT INTO erp_contract_file(contract_id,file_id,file_type,title,created_by) VALUES(?,?,?,?,?)",
            contract,file,"maintenance_card","维保公示卡 "+no,actor(a));
        deleteFileIfUnused(previous);
        return one("SELECT * FROM erp_maintenance_card WHERE id=?",old.get("id"));
    }
    @DeleteMapping("/cards/{id}")
    @PreAuthorize("hasAuthority('maintenance:write') or hasAuthority('project:write')")
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> deleteCard(@PathVariable long id){
        Map<String,Object> existing=one("SELECT * FROM erp_maintenance_card WHERE id=? FOR UPDATE",id);
        long contractId=((Number)existing.get("contract_id")).longValue();
        long fileId=((Number)existing.get("file_id")).longValue();
        jdbc.update("DELETE FROM erp_maintenance_card WHERE id=?",id);
        jdbc.update("DELETE FROM erp_contract_file WHERE contract_id=? AND file_id=? AND file_type='maintenance_card'",contractId,fileId);
        deleteFileIfUnused(fileId);
        return Map.of("deleted",true,"id",id);
    }
    @PutMapping("/cards/{id}/status")
    @PreAuthorize("hasAuthority('maintenance:write') or hasAuthority('project:write')")
    @Transactional
    public Map<String,Object> status(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a){
        requireVersion(one("SELECT file_id FROM erp_maintenance_card WHERE id=? FOR UPDATE",id),b.get("fileId"));
        for(String key:List.of("printed","sent"))if(b.containsKey(key)&&!(b.get(key) instanceof Boolean))throw bad("状态必须为布尔值");
        jdbc.update("UPDATE erp_maintenance_card SET printed=COALESCE(?,printed),sent=COALESCE(?,sent) WHERE id=?",b.get("printed"),b.get("sent"),id);

        return one("SELECT * FROM erp_maintenance_card WHERE id=?",id);
    }
    @GetMapping("/contacts") @PreAuthorize("hasAuthority('maintenance:read') or hasAuthority('project:read')")
    public List<Map<String,Object>> contacts(){return jdbc.queryForList("SELECT * FROM erp_maintenance_contact ORDER BY active DESC,name,id");}
    @PostMapping("/contacts") @PreAuthorize("hasAuthority('maintenance:write') or hasAuthority('project:write')") @Transactional
    public Map<String,Object> addContact(@RequestBody Map<String,Object>b,Authentication a){
        jdbc.update("INSERT INTO erp_maintenance_contact(name,phone) VALUES(?,?)",field(b,"name",100,true),phone(field(b,"phone",50,true)));
        long id=jdbc.queryForObject("SELECT lastval()",Long.class);
        return one("SELECT * FROM erp_maintenance_contact WHERE id=?",id);
    }
    @PutMapping("/contacts/{id}") @PreAuthorize("hasAuthority('maintenance:write') or hasAuthority('project:write')") @Transactional
    public Map<String,Object> editContact(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a){
        one("SELECT id FROM erp_maintenance_contact WHERE id=? FOR UPDATE",id);
        if(b.containsKey("active")&&!(b.get("active") instanceof Boolean))throw bad("状态无效");
        jdbc.update("UPDATE erp_maintenance_contact SET name=?,phone=?,active=COALESCE(?,active) WHERE id=?",field(b,"name",100,true),phone(field(b,"phone",50,true)),b.get("active"),id);
        return one("SELECT * FROM erp_maintenance_contact WHERE id=?",id);
    }
    private static final String MATERIAL_SELECT="""
        SELECT m.*,f.original_name,f.sha256,f.byte_size,
               e.full_name employee_name,e.employee_type,e.certificate_no employee_certificate_no
        FROM erp_maintenance_material m
        JOIN erp_file_object f ON f.id=m.file_id
        LEFT JOIN erp_employee e ON e.id=m.employee_id
        """;
    private Long optionalEngineerId(Map<String,Object>b){
        Object raw=b.get("employeeId");
        if(raw==null||raw.toString().isBlank())return null;
        long id;
        try{id=Long.parseLong(raw.toString());if(id<=0)throw new IllegalArgumentException();}
        catch(IllegalArgumentException ex){throw bad("员工编号无效");}
        Map<String,Object> emp=one("SELECT id,employee_type FROM erp_employee WHERE id=?",id);
        if(!"engineer".equals(emp.get("employee_type")))throw bad("附带资料只能绑定工程师员工");
        return id;
    }
    private long validateMaterialPdf(long file,Authentication a){
        Map<String,Object> f=one("SELECT * FROM erp_file_object WHERE id=?",file);
        if(!(f.get("uploaded_by") instanceof Number owner)||owner.longValue()!=actor(a))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"只能登记自己上传的文件");
        if(!"application/pdf".equals(f.get("media_type")))throw bad("附带资料必须为 PDF");
        try(var pdf=Loader.loadPDF(storage.resolve(f.get("storage_key").toString()).toFile())){
            if(pdf.isEncrypted()||pdf.getNumberOfPages()<1||pdf.getNumberOfPages()>300)throw bad("仅支持未加密的 1 至 300 页 PDF");
        }catch(IOException e){throw bad("无效或加密的 PDF 文件");}
        return file;
    }
    @GetMapping("/materials")
    @PreAuthorize("hasAuthority('maintenance:read') or hasAuthority('project:read')")
    public List<Map<String,Object>> materials(@RequestParam(required=false) Long employeeId){
        if(employeeId!=null){
            return jdbc.queryForList(MATERIAL_SELECT+" WHERE m.employee_id=? ORDER BY m.active DESC,m.id DESC",employeeId);
        }
        return jdbc.queryForList(MATERIAL_SELECT+" ORDER BY m.active DESC,(m.employee_id IS NULL) ASC,e.full_name ASC,m.id DESC");
    }
    @PostMapping("/materials")
    @PreAuthorize("(hasAuthority('maintenance:write') or hasAuthority('project:write')) and hasAuthority('file:upload')")
    @Transactional
    public Map<String,Object> addMaterial(@RequestBody Map<String,Object>b,Authentication a){
        long file=validateMaterialPdf(number(b,"fileId"),a);
        String name=field(b,"name",200,true);
        Long employeeId=optionalEngineerId(b);
        jdbc.update("INSERT INTO erp_maintenance_material(employee_id,name,file_id,notes,created_by) VALUES(?,?,?,?,?)",employeeId,name,file,field(b,"notes",2000,false),actor(a));
        long id=jdbc.queryForObject("SELECT lastval()",Long.class);
        return one(MATERIAL_SELECT+" WHERE m.id=?",id);
    }
    @PutMapping("/materials/{id}")
    @PreAuthorize("hasAuthority('maintenance:write') or hasAuthority('project:write')")
    @Transactional
    public Map<String,Object> editMaterial(@PathVariable long id,@RequestBody Map<String,Object>b,Authentication a){
        Map<String,Object> existing=one("SELECT * FROM erp_maintenance_material WHERE id=? FOR UPDATE",id);
        if(b.containsKey("active")&&!(b.get("active") instanceof Boolean))throw bad("状态无效");
        long oldFileId=((Number)existing.get("file_id")).longValue();
        long nextFileId=oldFileId;
        if(b.get("fileId")!=null&&!b.get("fileId").toString().isBlank()){
            long requestedFileId=number(b,"fileId");
            if(requestedFileId!=oldFileId){
                if(a.getAuthorities().stream().noneMatch(x->x.getAuthority().equals("file:upload")))
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN,"缺少上传文件权限");
                nextFileId=validateMaterialPdf(requestedFileId,a);
            }
        }
        Object rawEmp=b.containsKey("employeeId")?optionalEngineerId(b):existing.get("employee_id");
        Long employeeId=rawEmp instanceof Number n?n.longValue():null;
        jdbc.update("UPDATE erp_maintenance_material SET employee_id=?,name=?,file_id=?,notes=?,active=COALESCE(?,active) WHERE id=?",
            employeeId,field(b,"name",200,true),nextFileId,field(b,"notes",2000,false),b.get("active"),id);
        if(nextFileId!=oldFileId)deleteFileIfUnused(oldFileId);
        return one(MATERIAL_SELECT+" WHERE m.id=?",id);
    }
    @DeleteMapping("/materials/{id}")
    @PreAuthorize("hasAuthority('maintenance:write') or hasAuthority('project:write')")
    @Transactional
    public Map<String,Object> deleteMaterial(@PathVariable long id){
        Map<String,Object> existing=one("SELECT * FROM erp_maintenance_material WHERE id=? FOR UPDATE",id);
        Integer refs=jdbc.queryForObject("SELECT COUNT(*) FROM erp_maintenance_material_archive WHERE material_id=?",Integer.class,id);
        if(refs!=null&&refs>0)throw new ResponseStatusException(HttpStatus.CONFLICT,"该附带资料已被项目归档引用，请编辑并取消「启用」状态代替删除");
        long fileId=((Number)existing.get("file_id")).longValue();
        jdbc.update("DELETE FROM erp_maintenance_material WHERE id=?",id);
        deleteFileIfUnused(fileId);
        return Map.of("deleted",true,"id",id);
    }
    private Map<String,Object> archiveMaterialRecord(long project,Long contract,long material,Authentication a,boolean checkNullContractToo){
        Map<String,Object> m=one("SELECT * FROM erp_maintenance_material WHERE id=? AND active=TRUE FOR UPDATE",material);
        String dupSql=checkNullContractToo
            ?"SELECT COUNT(*) FROM erp_maintenance_material_archive WHERE project_id=? AND material_id=? AND (contract_id IS NOT DISTINCT FROM ? OR contract_id IS NULL)"
            :"SELECT COUNT(*) FROM erp_maintenance_material_archive WHERE project_id=? AND material_id=? AND contract_id IS NOT DISTINCT FROM ?";
        Integer dup=jdbc.queryForObject(dupSql,Integer.class,project,material,contract);
        if(dup!=null&&dup>0)throw new ResponseStatusException(HttpStatus.CONFLICT,"该资料已归档");
        jdbc.update("INSERT INTO erp_maintenance_material_archive(contract_id,project_id,material_id,file_id,title,created_by) VALUES(?,?,?,?,?,?)",
            contract,project,material,m.get("file_id"),m.get("name"),actor(a));
        long id=jdbc.queryForObject("SELECT lastval()",Long.class);
        if(contract!=null){
            jdbc.update("INSERT INTO erp_contract_file(contract_id,file_id,file_type,title,created_by) VALUES(?,?,?,?,?) ON CONFLICT (contract_id,file_id) DO NOTHING",
                contract,m.get("file_id"),"project_material",m.get("name"),actor(a));
        }
        return one("""
            SELECT a.*,f.original_name,f.sha256,f.byte_size,m.employee_id,e.full_name employee_name,c.contract_no
            FROM erp_maintenance_material_archive a
            JOIN erp_file_object f ON f.id=a.file_id
            JOIN erp_maintenance_material m ON m.id=a.material_id
            LEFT JOIN erp_employee e ON e.id=m.employee_id
            LEFT JOIN erp_contract c ON c.id=a.contract_id
            WHERE a.id=?
            """,id);
    }
    private Map<String,Object> unarchiveMaterialRecord(long project,Long contract,long archiveId){
        Map<String,Object> existing=one("SELECT * FROM erp_maintenance_material_archive WHERE id=? AND project_id=? FOR UPDATE",archiveId,project);
        Long existingContract=existing.get("contract_id") instanceof Number n?n.longValue():null;
        if(contract!=null&&!Objects.equals(contract,existingContract))throw new ResponseStatusException(HttpStatus.NOT_FOUND,"归档记录不存在");
        long fileId=((Number)existing.get("file_id")).longValue();
        // Serialize removal of a shared contract attachment across projects.
        if(existingContract!=null)one("SELECT id FROM erp_contract WHERE id=? FOR UPDATE",existingContract);
        jdbc.update("DELETE FROM erp_maintenance_material_archive WHERE id=?",archiveId);
        if(existingContract!=null){
            Integer remaining=jdbc.queryForObject("SELECT COUNT(*) FROM erp_maintenance_material_archive WHERE contract_id=? AND file_id=?",Integer.class,existingContract,fileId);
            if(remaining!=null&&remaining==0){
                jdbc.update("DELETE FROM erp_contract_file WHERE contract_id=? AND file_id=? AND file_type='project_material'",existingContract,fileId);
            }
        }
        deleteFileIfUnused(fileId);
        return Map.of("deleted",true,"id",archiveId);
    }
    @PostMapping("/projects/{project}/materials")
    @PreAuthorize("hasAuthority('maintenance:write') or hasAuthority('project:write')")
    @Transactional
    public Map<String,Object> archiveForProject(@PathVariable long project,@RequestBody Map<String,Object>b,Authentication a){
        projectScope(project,true);
        Long contract=b.get("contractId")==null?linkedContract(project):number(b,"contractId");
        if(contract!=null)scope(project,contract,true);
        return archiveMaterialRecord(project,contract,number(b,"materialId"),a,true);
    }
    @DeleteMapping("/projects/{project}/materials/{archiveId}")
    @PreAuthorize("hasAuthority('maintenance:write') or hasAuthority('project:write')")
    @Transactional
    public Map<String,Object> removeProjectMaterial(@PathVariable long project,@PathVariable long archiveId){
        projectScope(project,true);
        return unarchiveMaterialRecord(project,null,archiveId);
    }
    @PostMapping("/projects/{project}/contracts/{contract}/materials")
    @PreAuthorize("hasAuthority('maintenance:write') or hasAuthority('project:write')") @Transactional
    public Map<String,Object> archive(@PathVariable long project,@PathVariable long contract,@RequestBody Map<String,Object>b,Authentication a){
        scope(project,contract,true);
        return archiveMaterialRecord(project,contract,number(b,"materialId"),a,false);
    }
    @DeleteMapping("/projects/{project}/contracts/{contract}/materials/{archiveId}")
    @PreAuthorize("hasAuthority('maintenance:write') or hasAuthority('project:write')") @Transactional
    public Map<String,Object> removeContractMaterial(@PathVariable long project,@PathVariable long contract,@PathVariable long archiveId){
        scope(project,contract,true);
        return unarchiveMaterialRecord(project,contract,archiveId);
    }
}
