package top.aameow.erpnext.files;

import org.springframework.core.io.InputStreamResource;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.auth.CurrentUser;
import java.nio.file.Files;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import org.apache.pdfbox.Loader;
import java.util.*;

@RestController
@RequestMapping("/api/files")
public class FileController {
    private final JdbcTemplate jdbc;
    private final PrivateFileStorage storage;
    public FileController(JdbcTemplate jdbc,PrivateFileStorage storage){this.jdbc=jdbc;this.storage=storage;}
    private long actor(Authentication a){
        if(a==null||!a.isAuthenticated()||!(a.getPrincipal() instanceof CurrentUser user))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"请先登录");
        return user.id();
    }
    private Map<String,Object> one(long id){
        if(id<=0)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"文件 ID 必须为正整数");
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT id,original_name,media_type,byte_size file_size,sha256,uploaded_by,created_at,storage_key FROM erp_file_object WHERE id=?",id);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"文件不存在");
        return rows.get(0);
    }
    private void assertReadable(Map<String,Object> f,Authentication a){
        long userId=actor(a);
        Object ownerValue=f.get("uploaded_by");
        if(ownerValue instanceof Number owner && owner.longValue()==userId)return;
        boolean reportRead=a.getAuthorities().stream().anyMatch(x->x.getAuthority().equals("report:read"));
        if(reportRead){
            Integer linked=jdbc.queryForObject("SELECT COUNT(*) FROM erp_service_report_attachment WHERE file_id=?",Integer.class,f.get("id"));
            if(linked!=null&&linked>0)return;
        }
        if(reportRead||a.getAuthorities().stream().anyMatch(x->x.getAuthority().equals("report:template:write"))){
            Integer linked=jdbc.queryForObject("SELECT COUNT(*) FROM erp_inspection_template WHERE file_id=?",Integer.class,f.get("id"));
            if(linked!=null&&linked>0)return;
        }
        boolean photoRead=a.getAuthorities().stream().anyMatch(x->x.getAuthority().equals("report:photo:read"));
        if(photoRead){
            Integer linked=jdbc.queryForObject("SELECT COUNT(*) FROM erp_report_photo p JOIN erp_report_photo_batch b ON b.id=p.batch_id WHERE p.file_id=?",Integer.class,f.get("id"));
            if(linked!=null&&linked>0)return;
        }
        boolean contractRead=a.getAuthorities().stream().anyMatch(x->x.getAuthority().equals("contract:read"));
        if(contractRead){
            Integer linked=jdbc.queryForObject("SELECT COUNT(*) FROM erp_contract_file WHERE file_id=?",Integer.class,f.get("id"));
            if(linked!=null&&linked>0)return;
        }
        boolean maintenanceRead=a.getAuthorities().stream().anyMatch(x->x.getAuthority().equals("maintenance:read")||x.getAuthority().equals("project:read"));
        if(maintenanceRead){
            Integer linked=jdbc.queryForObject("SELECT (SELECT COUNT(*) FROM erp_maintenance_card WHERE file_id=?)+(SELECT COUNT(*) FROM erp_maintenance_material WHERE file_id=?)+(SELECT COUNT(*) FROM erp_maintenance_material_archive WHERE file_id=?)",Integer.class,f.get("id"),f.get("id"),f.get("id"));
            if(linked!=null&&linked>0)return;
        }
        boolean projectRead=a.getAuthorities().stream().anyMatch(x->x.getAuthority().equals("project:read"));
        if(projectRead&&reportRead){
            if(photoRead && Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM erp_project_delivery_photo WHERE file_id=?)",Boolean.class,f.get("id"))))return;
            Integer linked=jdbc.queryForObject("SELECT COUNT(*) FROM erp_legacy_project_document_file WHERE file_id=?",Integer.class,f.get("id"));
            if(linked!=null&&linked>0)return;
        }
        throw new ResponseStatusException(HttpStatus.NOT_FOUND,"文件不存在");
    }
    @PostMapping(consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('file:upload')")
    @org.springframework.transaction.annotation.Transactional
    public Map<String,Object> upload(@RequestPart("file") MultipartFile file,Authentication a){
        long userId=actor(a);
        if(file==null||file.isEmpty())throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请选择非空文件");
        String name=Objects.toString(file.getOriginalFilename(),"").replace('\\','/');
        String basename=name.substring(name.lastIndexOf('/')+1).trim();
        if(basename.isBlank()||basename.length()>240||basename.equals(".")||basename.equals(".."))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"文件名无效或超过240个字符");
        if(file.getContentType()!=null&&file.getContentType().stripLeading().startsWith(";"))
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,"文件类型无效");
        PrivateFileStorage.StoredFile stored;
        try{stored=storage.store(file);}
        catch(java.nio.file.InvalidPathException e){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"文件名无效");}
        org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){
            @Override public void afterCompletion(int status){if(status==STATUS_ROLLED_BACK)storage.deleteQuietly(stored.key());}
        });
        try{
            jdbc.update("INSERT INTO erp_file_object(storage_key,original_name,media_type,byte_size,sha256,uploaded_by) VALUES(?,?,?,?,?,?)",
                stored.key(),stored.originalName(),stored.mediaType(),stored.size(),stored.sha256(),userId);
            long id=jdbc.queryForObject("SELECT lastval()",Long.class);
            Map<String,Object> result=one(id);result.remove("storage_key");return result;
        }catch(RuntimeException e){storage.deleteQuietly(stored.key());throw e;}
    }
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('file:read')")
    public Map<String,Object> metadata(@PathVariable long id,Authentication a){
        Map<String,Object> f=one(id);assertReadable(f,a);f.remove("storage_key");return f;
    }
    @GetMapping("/{id}/thumbnail")
    @PreAuthorize("hasAuthority('file:read')")
    public ResponseEntity<byte[]> thumbnail(@PathVariable long id,Authentication a)throws Exception{
        var f=one(id);assertReadable(f,a);
        if(!Set.of("image/jpeg","image/png").contains(f.get("media_type")))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"仅照片支持缩略图");
        var path=storage.resolve(f.get("storage_key").toString());
        if(Files.size(path)>25L*1024*1024)throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,"图片过大");
        byte[] thumb=PhotoEncoding.thumbnail(Files.readAllBytes(path));
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).header(HttpHeaders.CACHE_CONTROL,"private, no-store").header("X-Content-Type-Options","nosniff").body(thumb);
    }
    @GetMapping("/{id}/download")
    @PreAuthorize("hasAuthority('file:read')")
    public ResponseEntity<InputStreamResource> download(@PathVariable long id,Authentication a, @RequestParam(defaultValue="false") boolean preview)throws Exception{
        Map<String,Object> f=one(id);assertReadable(f,a);
        var path=storage.resolve(f.get("storage_key").toString());
        if(Files.size(path)!=((Number)f.get("file_size")).longValue())throw new ResponseStatusException(HttpStatus.CONFLICT,"文件大小与归档记录不一致，请联系管理员核查原件");

        String name=f.get("original_name").toString();
        byte[] copy = preview && "application/pdf".equalsIgnoreCase(f.get("media_type").toString())
            && Files.size(path) <= 25L*1024*1024 ? previewCopy(path,name) : null;
        var resource = new InputStreamResource(copy == null ? Files.newInputStream(path) : new ByteArrayInputStream(copy));
        ContentDisposition disposition=ContentDisposition.attachment().filename(name,java.nio.charset.StandardCharsets.UTF_8).build();
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(f.get("media_type").toString()))
            .contentLength(copy == null ? ((Number)f.get("file_size")).longValue() : copy.length).header(HttpHeaders.CONTENT_DISPOSITION,disposition.toString())
            .header("X-Content-Type-Options","nosniff").header(HttpHeaders.CACHE_CONTROL,"private, no-store").body(resource);
    }

    // Only the preview gets a display title. Preserve signed or unreadable PDFs verbatim.
    static byte[] previewCopy(Path path,String name) {
        try (var pdf = Loader.loadPDF(path.toFile())) {
            if (pdf.isEncrypted() || !pdf.getSignatureDictionaries().isEmpty()) return null;
            pdf.getDocumentInformation().setTitle(name);
            var out = new ByteArrayOutputStream();
            pdf.save(out);
            return out.toByteArray();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
