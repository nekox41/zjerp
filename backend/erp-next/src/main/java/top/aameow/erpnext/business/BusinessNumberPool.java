package top.aameow.erpnext.business;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public final class BusinessNumberPool {
    static final int RESERVATION_TTL_SECONDS = 30 * 60;
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    private static final Map<String, String> PREFIXES = Map.of(
        "maintenance", "ZJWB",
        "fire_inspection", "ZJJC",
        "fire_assessment", "ZJPD",
        "fire_evaluation", "ZJPG",
        "other", "ZJFW",
        "comprehensive", "ZJZH"
    );
    private static final Map<String, String> LEGACY_CODES = Map.of(
        "maintenance", "WB",
        "fire_inspection", "JC",
        "fire_assessment", "PD",
        "fire_evaluation", "PG",
        "other", "QT"
    );

    private BusinessNumberPool() {}

    public record Reservation(UUID id, String number, String serviceType, String purpose, String numberFormat, int year, int sequence) {}

    public static String newPrefix(String serviceType) {
        return prefix(serviceType);
    }

    public static String legacyShortCode(String serviceType) {
        String code = LEGACY_CODES.get(serviceType);
        if (code == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "该服务类别不支持旧版编号格式");
        return code;
    }

    public static String normalizeFormat(String rawFormat) {
        if (rawFormat == null || rawFormat.isBlank()) return "new";
        String f = rawFormat.trim().toLowerCase(Locale.ROOT);
        if (!"new".equals(f) && !"legacy".equals(f)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "编号格式无效，仅支持 new 或 legacy");
        }
        return f;
    }

    static String defaultFormat(String serviceType, String purpose) {
        return "project".equals(purpose) && !"maintenance".equals(serviceType) ? "legacy" : "new";
    }

    static Reservation reserve(JdbcTemplate jdbc, String serviceType, String purpose, long actor) {
        return reserve(jdbc, serviceType, purpose, null, actor);
    }

    static Reservation reserve(JdbcTemplate jdbc, String serviceType, String purpose, String numberFormat, long actor) {
        String format = numberFormat == null || numberFormat.isBlank()
            ? defaultFormat(serviceType, purpose) : normalizeFormat(numberFormat);
        requirePurpose(serviceType, purpose, format);
        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        int year = today.getYear();
        int month = today.getMonthValue();

        int sequence = nextPoolSequence(jdbc, serviceType, format, year, true);
        String number = formatNumber(serviceType, format, year, month, sequence);

        UUID id = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO erp_number_reservation(
              reservation_id,service_type,number_format,number_year,sequence_no,reservation_no,
              purpose,reserved_by,status,expires_at
            ) VALUES(?,?,?,?,?,?,?,?,'reserved',CURRENT_TIMESTAMP + INTERVAL '30 minutes')
            """, id, serviceType, format, year, sequence, number, purpose, actor);
        return new Reservation(id, number, serviceType, purpose, format, year, sequence);
    }

    /** Batch allocator for migration: loads existing pool state once and flushes high-water marks in O(1). */
    public static final class BatchAllocator {
        private final JdbcTemplate jdbc;
        private final int year;
        private final int month;
        private final Set<String> usedNumbers;
        private final Map<String, Integer> nextByService = new HashMap<>();

        public BatchAllocator(JdbcTemplate jdbc, int year, int month, Set<String> usedNumbers) {
            this.jdbc = jdbc;
            this.year = year;
            this.month = month;
            this.usedNumbers = usedNumbers;
        }

        public String allocateNew(String serviceType) {
            int next = nextByService.computeIfAbsent(serviceType, this::loadNextSeq);
            while (true) {
                String candidate = formatNumber(serviceType, "new", year, month, next);
                next++;
                if (!usedNumbers.contains(candidate)) {
                    usedNumbers.add(candidate);
                    nextByService.put(serviceType, next);
                    return candidate;
                }
            }
        }

        public void flush() {
            for (var e : nextByService.entrySet()) {
                int lastAssigned = e.getValue() - 1;
                if (lastAssigned > 0) {
                    jdbc.update("""
                        INSERT INTO erp_number_pool(service_type, number_format, number_year, last_number)
                        VALUES(?,'new',?,?)
                        ON CONFLICT(service_type, number_format, number_year)
                        DO UPDATE SET last_number=GREATEST(erp_number_pool.last_number, EXCLUDED.last_number), updated_at=CURRENT_TIMESTAMP(3)
                        """, e.getKey(), year, lastAssigned);
                }
            }
        }

        private int loadNextSeq(String serviceType) {
            String pattern = matchPattern(serviceType, "new", year);
            jdbc.update("""
                INSERT INTO erp_number_pool(service_type,number_format,number_year,last_number)
                VALUES(?,'new',?,0)
                ON CONFLICT(service_type,number_format,number_year) DO NOTHING
                """, serviceType, year);
            Integer current = jdbc.queryForObject(
                "SELECT last_number FROM erp_number_pool WHERE service_type=? AND number_format='new' AND number_year=? FOR UPDATE",
                Integer.class, serviceType, year);
            Integer usedMax = jdbc.queryForObject("""
                SELECT COALESCE(MAX(seq),0) FROM (
                  SELECT sequence_no AS seq FROM erp_number_reservation
                  WHERE service_type=? AND number_format='new' AND number_year=? AND status IN ('reserved','consumed')
                  UNION ALL
                  SELECT (regexp_match(contract_no, ?))[1]::INTEGER AS seq FROM erp_contract WHERE service_type=? AND contract_no ~ ?
                  UNION ALL
                  SELECT (regexp_match(project_no, ?))[1]::INTEGER AS seq FROM erp_project_service_number WHERE service_type=? AND project_no ~ ?
                ) u
                """, Integer.class, serviceType, year, pattern, serviceType, pattern, pattern, serviceType, pattern);
            return Math.max(current == null ? 0 : current, usedMax == null ? 0 : usedMax) + 1;
        }
    }

    private static int nextPoolSequence(JdbcTemplate jdbc, String serviceType, String format, int year, boolean checkReservations) {
        String matchPattern = matchPattern(serviceType, format, year);

        jdbc.update("""
            INSERT INTO erp_number_pool(service_type,number_format,number_year,last_number)
            VALUES(?,?,?,0)
            ON CONFLICT(service_type,number_format,number_year) DO NOTHING
            """, serviceType, format, year);
        Integer current = jdbc.queryForObject(
            "SELECT last_number FROM erp_number_pool WHERE service_type=? AND number_format=? AND number_year=? FOR UPDATE",
            Integer.class, serviceType, format, year);
        if (current == null) throw new IllegalStateException("编号池初始化失败");

        if (checkReservations) {
            jdbc.update("""
                UPDATE erp_number_reservation
                SET status='released', released_at=CURRENT_TIMESTAMP
                WHERE service_type=? AND number_format=? AND number_year=? AND status='reserved'
                  AND expires_at<=CURRENT_TIMESTAMP
                """, serviceType, format, year);
        }

        List<Integer> takenList = jdbc.queryForList("""
            SELECT DISTINCT seq FROM (
              SELECT sequence_no AS seq FROM erp_number_reservation
              WHERE service_type=? AND number_format=? AND number_year=? AND status IN ('reserved','consumed')
              UNION ALL
              SELECT (regexp_match(contract_no, ?))[1]::INTEGER AS seq
              FROM erp_contract WHERE service_type=? AND contract_no ~ ?
              UNION ALL
              SELECT (regexp_match(project_no, ?))[1]::INTEGER AS seq
              FROM erp_project_service_number WHERE service_type=? AND project_no ~ ?
            ) t WHERE seq IS NOT NULL AND seq > 0
            """, Integer.class,
            serviceType, format, year,
            matchPattern, serviceType, matchPattern,
            matchPattern, serviceType, matchPattern);

        Set<Integer> taken = new HashSet<>(takenList);
        int maxTaken = takenList.stream().mapToInt(Integer::intValue).max().orElse(0);
        int highWater = Math.max(current, maxTaken);

        // Reuse the smallest freed reservation number if available and unused, otherwise allocate highWater + 1
        List<Integer> releasedList = jdbc.queryForList("""
            SELECT DISTINCT sequence_no FROM erp_number_reservation
            WHERE service_type=? AND number_format=? AND number_year=? AND status='released' AND sequence_no > 0
            ORDER BY sequence_no ASC
            """, Integer.class, serviceType, format, year);

        Integer reused = null;
        for (Integer candidate : releasedList) {
            if (!taken.contains(candidate)) {
                reused = candidate;
                break;
            }
        }

        int sequence = reused != null ? reused : highWater + 1;
        jdbc.update("""
            UPDATE erp_number_pool SET last_number=GREATEST(last_number,?),updated_at=CURRENT_TIMESTAMP(3)
            WHERE service_type=? AND number_format=? AND number_year=?
            """, Math.max(highWater, sequence), serviceType, format, year);
        return sequence;
    }

    static Reservation lock(JdbcTemplate jdbc, String rawId, String serviceType, String purpose, long actor) {
        UUID id = parseId(rawId);
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT reservation_id,reservation_no,service_type,number_format,number_year,sequence_no,purpose,
                   reserved_by,status,(expires_at>CURRENT_TIMESTAMP) AS not_expired
            FROM erp_number_reservation WHERE reservation_id=? FOR UPDATE
            """, id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.CONFLICT, "编号预留不存在，请重新打开新建窗口");
        Map<String, Object> row = rows.get(0);
        if (((Number) row.get("reserved_by")).longValue() != actor)
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "不能使用其他用户预留的编号");
        if (!Objects.equals(row.get("service_type"), serviceType) || !Objects.equals(row.get("purpose"), purpose))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "预留编号与当前业务不匹配，请重新打开新建窗口");
        if (!"reserved".equals(row.get("status")))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该编号已被使用或释放，请重新打开新建窗口");
        if (!Boolean.TRUE.equals(row.get("not_expired")))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "编号预留已过期，请重新打开新建窗口");
        String format = Objects.toString(row.get("number_format"), "");
        int year = ((Number) row.get("number_year")).intValue();
        int sequence = ((Number) row.get("sequence_no")).intValue();
        String number = Objects.toString(row.get("reservation_no"), "");
        // Use the reserved month, even if the transaction completes in the following month.
        if ("legacy".equals(defaultFormat(serviceType, purpose))
                && (!"legacy".equals(format) || !number.matches("ZJXF" + year + "(0[1-9]|1[0-2])"
                    + legacyShortCode(serviceType) + String.format(Locale.ROOT, "%03d", sequence))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "项目编号格式已变更，请重新打开新建窗口");
        return new Reservation(id, number, serviceType, purpose, format, year, sequence);
    }

    static void consume(JdbcTemplate jdbc, String rawId, long actor, Long contractId, Long projectId) {
        UUID id = parseId(rawId);
        int changed = jdbc.update("""
            UPDATE erp_number_reservation
            SET status='consumed',contract_id=?,project_id=?,consumed_at=CURRENT_TIMESTAMP
            WHERE reservation_id=? AND reserved_by=? AND status='reserved'
              AND expires_at>CURRENT_TIMESTAMP
            """, contractId, projectId, id, actor);
        if (changed != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "编号预留已失效，请重新打开新建窗口");
    }

    // Both reservations may reference the same contract and project. Release only the deleted number.
    static void releaseDeleted(JdbcTemplate jdbc,String type,String number,boolean project,long actor){
        int count=jdbc.update("""
            UPDATE erp_number_reservation SET status='released',released_at=now()
            WHERE reservation_no=? AND service_type=? AND (purpose='project')=? AND status='consumed'
            """,number,type,project);
        if(count>0)return;

        // Imported records can predate reservation tracking.
        int year=LocalDate.now(BUSINESS_ZONE).getYear();
        for(String format:List.of("new","legacy")){
            if(format.equals("legacy")&&!LEGACY_CODES.containsKey(type))continue;
            var match=java.util.regex.Pattern.compile(matchPattern(type,format,year)).matcher(number);
            if(!match.matches())continue;
            int sequence=Integer.parseInt(match.group(1));
            if(sequence>0)jdbc.update("""
                INSERT INTO erp_number_reservation(reservation_id,service_type,number_format,number_year,
                  sequence_no,reservation_no,purpose,reserved_by,status,expires_at,released_at)
                VALUES(?,?,?,?,?,?,?,?,'released',now(),now())
                """,UUID.randomUUID(),type,format,year,sequence,number,project?"project":"contract",actor);
            return;
        }
    }

    static boolean release(JdbcTemplate jdbc, String rawId, long actor) {
        UUID id = parseId(rawId);
        return jdbc.update("""
            UPDATE erp_number_reservation
            SET status='released',released_at=CURRENT_TIMESTAMP
            WHERE reservation_id=? AND reserved_by=? AND status='reserved'
            """, id, actor) == 1;
    }

    private static String prefix(String serviceType) {
        String prefix = PREFIXES.get(serviceType);
        if (prefix == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "无法为该服务类别分配编号");
        return prefix;
    }

    private static String matchPattern(String serviceType, String format, int year) {
        if ("legacy".equals(format)) {
            return "^ZJXF" + year + "[0-9]{2}" + legacyShortCode(serviceType) + "([0-9]{1,8})$";
        }
        return "^" + prefix(serviceType) + "-" + year + "-([0-9]{1,8})$";
    }

    private static String formatNumber(String serviceType, String format, int year, int month, int sequence) {
        if ("legacy".equals(format)) {
            return String.format(Locale.ROOT, "ZJXF%04d%02d%s%03d", year, month, legacyShortCode(serviceType), sequence);
        }
        return String.format(Locale.ROOT, "%s-%d-%03d", prefix(serviceType), year, sequence);
    }

    private static void requirePurpose(String serviceType, String purpose, String format) {
        if (!List.of("contract", "project", "maintenance_renewal").contains(purpose))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "编号预留用途无效");
        if ("maintenance_renewal".equals(purpose) && !"maintenance".equals(serviceType))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "只有维保业务可以预留续签编号");
        if ("comprehensive".equals(serviceType) && !"contract".equals(purpose))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "综合编号仅用于多服务合同");
        if ("legacy".equals(defaultFormat(serviceType, purpose)) && !"legacy".equals(format))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "非维保项目仅支持旧版编号格式");
        if ("legacy".equals(format) && "comprehensive".equals(serviceType))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "综合合同不支持旧版项目编号格式");
    }

    private static UUID parseId(String rawId) {
        try { return UUID.fromString(rawId); }
        catch (RuntimeException e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "编号预留标识无效"); }
    }
}
