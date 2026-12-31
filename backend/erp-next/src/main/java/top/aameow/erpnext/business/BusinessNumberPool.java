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

    record ParsedNumber(String serviceType, String numberFormat, int year, int sequence) {}

    static String normalizeManualNumber(String raw) {
        String no = Objects.toString(raw,"").strip();
        if (!no.matches("[A-Za-z0-9._/-]{1,80}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"编号须为1至80位英文字母、数字或 . _ / -");
        return no.toUpperCase(Locale.ROOT);
    }

    static ParsedNumber parseStandardNumber(String number) {
        if (number == null) return null;
        var modern = java.util.regex.Pattern.compile("^(ZJWB|ZJJC|ZJPD|ZJPG|ZJFW|ZJZH)-(20[0-9]{2})-([0-9]{1,8})$").matcher(number);
        if (modern.matches())
            return parsed(PREFIXES,modern.group(1),"new",modern.group(2),modern.group(3));
        var legacy = java.util.regex.Pattern.compile("^ZJXF(20[0-9]{2})(0[1-9]|1[0-2])(WB|JC|PD|PG|QT)([0-9]{1,8})$").matcher(number);
        return legacy.matches() ? parsed(LEGACY_CODES,legacy.group(3),"legacy",legacy.group(1),legacy.group(4)) : null;
    }

    private static ParsedNumber parsed(Map<String,String> codes,String code,String format,String year,String seq) {
        String type = codes.entrySet().stream().filter(e -> e.getValue().equals(code)).findFirst().orElseThrow().getKey();
        return new ParsedNumber(type,format,Integer.parseInt(year),Integer.parseInt(seq));
    }

    static Map<String,Object> checkAvailability(JdbcTemplate jdbc,String rawNumber,String purpose,Long excludeContractId) {
        return availability(jdbc,normalizeManualNumber(rawNumber),purpose,excludeContractId,null);
    }

    private static Map<String,Object> availability(JdbcTemplate jdbc,String no,String purpose,Long contract,Long project) {
        ParsedNumber p = parseStandardNumber(no);
        String key = "(upper(reservation_no)=? OR (service_type=? AND number_format=? AND number_year=? AND sequence_no=?))";
        Object[] args = {no,p==null?null:p.serviceType(),p==null?null:p.numberFormat(),p==null?null:p.year(),p==null?null:p.sequence()};
        jdbc.update("""
            UPDATE erp_number_reservation SET status='released',released_at=now()
            WHERE status='reserved' AND expires_at<=now() AND
            """ + key,args);
        var rows = switch (purpose) {
            case "contract" -> jdbc.queryForList("""
                SELECT id,title FROM erp_contract WHERE upper(contract_no)=? AND id IS DISTINCT FROM ? LIMIT 1
                """,no,contract);
            case "project" -> jdbc.queryForList("""
                SELECT id,name AS title FROM erp_project WHERE id IS DISTINCT FROM ? AND
                (upper(project_no)=? OR id IN (SELECT project_id FROM erp_project_service_number WHERE upper(project_no)=?)) LIMIT 1
                """,project,no,no);
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"编号用途无效");
        };
        String type = purpose;
        if (rows.isEmpty()) {
            Object[] binds = java.util.Arrays.copyOf(args,args.length+1);
            binds[args.length] = "contract".equals(purpose) ? contract : null;
            rows = jdbc.queryForList("""
                SELECT reservation_id AS id,reservation_no AS title FROM erp_number_reservation
                WHERE (status='consumed' OR (status='reserved' AND expires_at>now())) AND
                """ + key + """
                  AND (status='reserved' OR purpose='project' OR contract_id IS NULL OR contract_id IS DISTINCT FROM ?)
                LIMIT 1
                """,binds);
            type = "reservation";
        }
        var hit = rows.isEmpty() ? Map.of() : rows.get(0);
        String message = rows.isEmpty() ? "该编号可用" : switch(type) {
            case "contract" -> "编号已被合同《"+hit.get("title")+"》占用，可互换编号";
            case "project" -> "编号已被项目《"+hit.get("title")+"》占用";
            default -> "编号已被预留或使用："+hit.get("title");
        };
        Map<String,Object> result = new HashMap<>();
        result.put("available",rows.isEmpty());
        result.put("normalized",no);
        result.put("conflictType",rows.isEmpty()?null:type);
        result.put("conflictId",hit.get("id"));
        result.put("conflictTitle",hit.get("title"));
        result.put("message",message);
        return result;
    }

    // Serialize custom numbers before INSERT, and use the allocator's lock for standard numbers.
    static String prepareManual(JdbcTemplate jdbc,String raw,String purpose,Long contract,Long project) {
        String no = normalizeManualNumber(raw);
        var p = parseStandardNumber(no);
        if (p == null || p.sequence()==0) {
            jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?,0))",purpose+":"+no);
        } else {
            jdbc.update("""
                INSERT INTO erp_number_pool(service_type,number_format,number_year,last_number)
                VALUES(?,?,?,0) ON CONFLICT DO NOTHING
                """,p.serviceType(),p.numberFormat(),p.year());
            jdbc.queryForObject("""
                SELECT last_number FROM erp_number_pool WHERE service_type=? AND number_format=? AND number_year=? FOR UPDATE
                """,Integer.class,p.serviceType(),p.numberFormat(),p.year());
        }
        var result = availability(jdbc,no,purpose,contract,project);
        if (!Boolean.TRUE.equals(result.get("available")))
            throw new ResponseStatusException(HttpStatus.CONFLICT,result.get("message").toString());
        return no;
    }

    static void claimManualContractNumber(JdbcTemplate jdbc,String no,long contractId,long actor) {
        claim(jdbc,no,"contract",contractId,null,actor);
    }

    static void claimManualProjectNumber(JdbcTemplate jdbc,String no,String serviceType,Long contractId,long projectId,long actor) {
        prefix(serviceType);
        claim(jdbc,no,"project",contractId,projectId,actor);
    }

    private static void claim(JdbcTemplate jdbc,String no,String purpose,Long contract,Long project,long actor) {
        no = prepareManual(jdbc,no,purpose,contract,project);
        var p = parseStandardNumber(no);
        if (p == null || p.sequence()==0) return; // Pool sequences start at one.
        jdbc.update("""
            UPDATE erp_number_pool SET last_number=GREATEST(last_number,?),updated_at=now()
            WHERE service_type=? AND number_format=? AND number_year=?
            """,p.sequence(),p.serviceType(),p.numberFormat(),p.year());
        jdbc.update("""
            DELETE FROM erp_number_reservation WHERE service_type=? AND number_format=? AND number_year=?
              AND sequence_no=? AND status='released'
            """,p.serviceType(),p.numberFormat(),p.year(),p.sequence());
        jdbc.update("""
            INSERT INTO erp_number_reservation(reservation_id,service_type,number_format,number_year,sequence_no,
              reservation_no,purpose,reserved_by,status,expires_at,consumed_at,contract_id,project_id)
            VALUES(?,?,?,?,?,?,?,?,'consumed',now(),now(),?,?)
            """,UUID.randomUUID(),p.serviceType(),p.numberFormat(),p.year(),p.sequence(),no,purpose,actor,contract,project);
    }

    static void releaseDeleted(JdbcTemplate jdbc,String type,String number,boolean project,long actor) {
        int count=jdbc.update("""
            UPDATE erp_number_reservation SET status='released',released_at=now()
            WHERE reservation_no=? AND (purpose='project')=? AND status='consumed'
            """,number,project);
        var p=parseStandardNumber(number);
        if(count>0 || p==null || p.sequence()==0) return;
        jdbc.update("""
            INSERT INTO erp_number_reservation(reservation_id,service_type,number_format,number_year,
              sequence_no,reservation_no,purpose,reserved_by,status,expires_at,released_at)
            VALUES(?,?,?,?,?,?,?,?,'released',now(),now())
            """,UUID.randomUUID(),p.serviceType(),p.numberFormat(),p.year(),p.sequence(),number,project?"project":"contract",actor);
    }

    static void swapContractReservationPointers(JdbcTemplate jdbc,long idA,String noA,long idB,String noB) {
        String sql = """
            SELECT reservation_id FROM erp_number_reservation WHERE contract_id=? AND reservation_no=?
              AND status='consumed' AND purpose<>'project' FOR UPDATE
            """;
        var first = jdbc.queryForList(sql,UUID.class,idA,noA);
        var second = jdbc.queryForList(sql,UUID.class,idB,noB);
        String update = "UPDATE erp_number_reservation SET contract_id=? WHERE reservation_id=?";
        for (UUID id:first) jdbc.update(update,idB,id);
        for (UUID id:second) jdbc.update(update,idA,id);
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
