package top.aameow.erpnext.business;

import java.time.*;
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
@RequestMapping("/api/business/number-pool")
public class BusinessNumberPoolStatusController {
    private final JdbcTemplate jdbc;

    public BusinessNumberPoolStatusController(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @GetMapping("/status")
    @PreAuthorize("hasAnyAuthority('contract:read','project:read')")
    @Transactional(readOnly = true)
    public Map<String,Object> status() {
        int month = LocalDate.now(ZoneId.of("Asia/Shanghai")).getMonthValue();
        var pools = jdbc.query("""
            WITH slots AS (
              SELECT service_type,number_format,number_year,sequence_no,
                     bool_or(status='consumed' OR (status='reserved' AND expires_at>now())) taken
              FROM erp_number_reservation GROUP BY 1,2,3,4
            )
            SELECT p.*,min(sequence_no) FILTER (WHERE NOT taken) reusable,
                   max(sequence_no) FILTER (WHERE taken) used_max
            FROM erp_number_pool p LEFT JOIN slots USING(service_type,number_format,number_year)
            GROUP BY p.service_type,p.number_format,p.number_year
            ORDER BY p.number_year DESC,p.service_type,p.number_format
            """, (rs,i) -> {
                String type = rs.getString("service_type"), format = rs.getString("number_format");
                int year = rs.getInt("number_year"), last = rs.getInt("last_number");
                int next = rs.getInt("reusable");
                if (next == 0) next = Math.max(last,rs.getInt("used_max")) + 1;
                boolean legacy = "legacy".equals(format);
                String prefix = legacy ? "ZJXF" : BusinessNumberPool.newPrefix(type);
                String stem = legacy ? String.format(Locale.ROOT,"ZJXF%d%02d%s",year,month,
                    BusinessNumberPool.legacyShortCode(type)) : prefix+"-"+year+"-";
                return Map.of("pool_key",type+":"+format+":"+year,"service_type",type,
                    "number_format",format,"year",year,"prefix",prefix,"last_number",last,
                    "next_preview",stem+String.format(Locale.ROOT,"%03d",next));
            });
        var recent = jdbc.queryForList("""
            SELECT r.reservation_id,r.reservation_no AS number,r.purpose,r.created_at,r.expires_at,
                   s.setting_value AS note,
                   CASE WHEN s.setting_key IS NOT NULL THEN 'offline_occupied'
                        WHEN r.status='reserved' AND r.expires_at>now() THEN 'active'
                        WHEN r.status='reserved' THEN 'released' ELSE r.status END AS status
            FROM erp_number_reservation r
            LEFT JOIN erp_system_setting s ON s.setting_key='offline_number:'||r.reservation_id::text
            ORDER BY r.created_at DESC,r.reservation_id LIMIT 50
            """);
        return Map.of("pools",pools,"reservations",recent);
    }

    public record Occupation(String number,String purpose,String note) {}

    @PostMapping("/offline-occupy")
    @PreAuthorize("hasAnyAuthority('contract:write','project:write')")
    @Transactional
    public Map<String,Object> occupy(@RequestBody Occupation body, Authentication auth) {
        String purpose = body.purpose();
        String note = Objects.toString(body.note(),"").strip();
        if (!"project".equals(purpose) && !"contract".equals(purpose))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"编号用途无效");
        if (note.length()>500) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"备注不能超过500字");
        String no = BusinessNumberPool.normalizeManualNumber(body.number());
        var parsed = BusinessNumberPool.parseStandardNumber(no);
        boolean standard = parsed != null && parsed.sequence()>0;
        // Always acquire the two custom-number locks in the same order.
        BusinessNumberPool.prepareManual(jdbc,no,"contract",null,null);
        BusinessNumberPool.prepareManual(jdbc,no,"project",null,null);
        Integer last = null;
        if (standard) {
            last = jdbc.queryForObject("""
                UPDATE erp_number_pool SET last_number=GREATEST(last_number,?),updated_at=now()
                WHERE service_type=? AND number_format=? AND number_year=? RETURNING last_number
                """,Integer.class,parsed.sequence(),parsed.serviceType(),parsed.numberFormat(),parsed.year());
        } else {
            // Custom numbers need a unique positive slot outside the parser's 2000–2099 range.
            jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended('offline_custom_slots',0))");
            int slot = jdbc.queryForObject("""
                SELECT coalesce(max(sequence_no),0)+1 FROM erp_number_reservation
                WHERE service_type='other' AND number_format='new' AND number_year=9999
                """,Integer.class);
            parsed = new BusinessNumberPool.ParsedNumber("other","new",9999,slot);
        }
        UUID id = UUID.randomUUID();
        long actor = ((CurrentUser)auth.getPrincipal()).id();
        jdbc.update("""
            INSERT INTO erp_number_reservation(reservation_id,service_type,number_format,number_year,
                sequence_no,reservation_no,purpose,reserved_by,status,expires_at,consumed_at)
            VALUES(?,?,?,?,?,?,?,?,'consumed',now(),now())
            """,id,parsed.serviceType(),parsed.numberFormat(),parsed.year(),parsed.sequence(),no,purpose,actor);
        // A separate marker distinguishes offline records from deleted contract/project references.
        jdbc.update("INSERT INTO erp_system_setting(setting_key,setting_value) VALUES(?,?)","offline_number:"+id,note);
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("reservation_id",id);
        result.put("number",no);
        result.put("purpose",purpose);
        result.put("note",note);
        result.put("status","offline_occupied");
        result.put("last_number",last);
        return result;
    }
}
