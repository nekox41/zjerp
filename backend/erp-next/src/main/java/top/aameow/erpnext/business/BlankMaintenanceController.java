package top.aameow.erpnext.business;

import java.io.*;
import java.util.*;
import java.util.zip.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.auth.CurrentUser;

@RestController
@RequestMapping("/api/business/blank-maintenance")
@PreAuthorize("hasAuthority('contract:write') and hasAuthority('partner:read')")
public class BlankMaintenanceController {
    private final JdbcTemplate jdbc;
    public BlankMaintenanceController(JdbcTemplate jdbc){this.jdbc=jdbc;}

    @GetMapping("/engineers")
    public List<Map<String,Object>> engineers(){
        return jdbc.queryForList("""
            SELECT id,full_name AS name,trim(certificate_no) AS certificate FROM erp_employee
            WHERE employee_type='engineer' AND status='active' AND btrim(certificate_no,' 　')<>''
            ORDER BY full_name,id
            """);
    }

    public record Batch(int count,long partnerId,long managerId,long technicalId){}
    @PostMapping
    @Transactional
    public Map<String,Object> create(@RequestBody Batch b, Authentication auth){
        if(b.count()<1 || b.count()>100 || b.managerId()==b.technicalId())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请填写 1 至 100 份并选择两位不同的工程师");
        if(jdbc.queryForList("SELECT id FROM erp_partner WHERE id=? FOR KEY SHARE",b.partnerId()).isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请选择中间人");
        var people=jdbc.queryForList("""
            SELECT id,full_name AS name,trim(certificate_no) AS certificate FROM erp_employee
            WHERE id IN (?,?) AND employee_type='engineer' AND status='active'
              AND btrim(certificate_no,' 　')<>'' ORDER BY id FOR SHARE
            """,b.managerId(),b.technicalId());
        var manager=engineer(people,b.managerId());
        var tech=engineer(people,b.technicalId());
        long actor=((CurrentUser)auth.getPrincipal()).id();
        UUID batch=UUID.randomUUID();
        List<String> numbers=new ArrayList<>();
        for(int i=0;i<b.count();i++){
            var reservation=BusinessNumberPool.reserve(jdbc,"maintenance","contract",actor);
            long id=jdbc.queryForObject("""
                INSERT INTO erp_contract(contract_no,title,service_type,status,signing_source,partner_share_percent,
                  blank_batch,blank_manager_id,blank_technical_id,blank_manager,blank_technical,
                  blank_manager_certificate,blank_technical_certificate)
                VALUES(?,'空白维保合同（待寄回）','maintenance','draft','partner',0,?,?,?,?,?,?,?) RETURNING id
                """,Long.class,reservation.number(),batch,b.managerId(),b.technicalId(),manager.get("name"),
                tech.get("name"),manager.get("certificate"),tech.get("certificate"));
            jdbc.update("INSERT INTO erp_contract_service(contract_id,service_type) VALUES(?,'maintenance')",id);
            jdbc.update("INSERT INTO erp_contract_partner(contract_id,partner_id,share_percent) VALUES(?,?,0)",id,b.partnerId());
            BusinessNumberPool.consume(jdbc,reservation.id().toString(),actor,id,null);
            numbers.add(reservation.number());
        }
        return Map.of("batch",batch,"numbers",numbers);
    }

    private Map<String,Object> engineer(List<Map<String,Object>> people,long id){
        return people.stream().filter(p->((Number)p.get("id")).longValue()==id).findFirst()
            .orElseThrow(()->new ResponseStatusException(HttpStatus.BAD_REQUEST,"请选择在职且已登记证书编号的工程师"));
    }

    @GetMapping(value="/{batch}",produces="application/zip")
    public byte[] download(@PathVariable UUID batch) throws IOException {
        var rows=jdbc.queryForList("SELECT * FROM erp_contract WHERE blank_batch=? AND cancelled_at IS NULL AND blank_returned_at IS NULL ORDER BY id",batch);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"本批次没有待寄回合同");
        var bytes=new ByteArrayOutputStream();
        try(var zip=new ZipOutputStream(bytes)){
            for(var row:rows){
                zip.putNextEntry(new ZipEntry(row.get("contract_no")+".docx"));
                zip.write(render(row));
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    static byte[] render(Map<String,Object> row) throws IOException {
        var fields=Map.of("contractNo","contract_no","manager","blank_manager","technical","blank_technical",
            "managerCertificate","blank_manager_certificate","technicalCertificate","blank_technical_certificate");
        var bytes=new ByteArrayOutputStream();
        try(var in=new ZipInputStream(BlankMaintenanceController.class.getResourceAsStream("/blank-maintenance.docx"));
            var out=new ZipOutputStream(bytes)){
            for(ZipEntry entry;(entry=in.getNextEntry())!=null;){
                out.putNextEntry(new ZipEntry(entry.getName()));
                if(entry.getName().equals("word/document.xml")){
                    String xml=new String(in.readAllBytes(),UTF_8);
                    for(var field:fields.entrySet()){
                        String value=row.get(field.getValue()).toString().replace("&","&amp;").replace("<","&lt;").replace(">","&gt;");
                        xml=xml.replace("{{"+field.getKey()+"}}",value);
                    }
                    out.write(xml.getBytes(UTF_8));
                }else in.transferTo(out);
                out.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
}
