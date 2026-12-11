package top.aameow.erpnext.equipment;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class EquipmentService {
    private static final String CODE_PREFIX = "ZJXFGJ-";
    private static final String QR_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";
    private static final int QR_TOKEN_LENGTH = 8;
    private static final int MAX_CREATE_RETRIES = 5;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcTemplate jdbc;
    private final EquipmentStorageService storage;
    private final TransactionTemplate txTemplate;
    private final String publicBaseUrl;

    public EquipmentService(
        JdbcTemplate jdbc,
        EquipmentStorageService storage,
        PlatformTransactionManager txManager,
        @Value("${app.public-base-url:http://zjxf.aameow.com:8089}") String publicBaseUrl
    ) {
        this.jdbc = jdbc;
        this.storage = storage;
        this.txTemplate = new TransactionTemplate(txManager);
        this.publicBaseUrl = normalizeBaseUrl(publicBaseUrl);
    }

    public String nextCode() {
        Long maxSeq = jdbc.queryForObject("""
            SELECT COALESCE(MAX(CAST(SUBSTRING(equipment_code FROM 8) AS BIGINT)), 0)
            FROM equipment
            WHERE equipment_code ~ '^ZJXFGJ-[0-9]+$'
            """, Long.class);
        long next = (maxSeq == null ? 0L : maxSeq) + 1L;
        return formatCode(next);
    }

    public static String formatCode(long sequence) {
        if (sequence < 1000L) {
            return String.format("%s%03d", CODE_PREFIX, sequence);
        }
        return CODE_PREFIX + sequence;
    }

    public static String generateQrToken() {
        StringBuilder sb = new StringBuilder(QR_TOKEN_LENGTH);
        for (int i = 0; i < QR_TOKEN_LENGTH; i++) {
            sb.append(QR_ALPHABET.charAt(RANDOM.nextInt(QR_ALPHABET.length())));
        }
        return sb.toString();
    }

    public Map<String, Object> list(String q, String type, String status) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> params = new ArrayList<>();

        if (q != null && !q.isBlank()) {
            String like = "%" + q.trim() + "%";
            where.append("""
                 AND (equipment_code ILIKE ? OR equipment_type ILIKE ?
                      OR COALESCE(current_holder_name, '') ILIKE ?
                      OR COALESCE(remark, '') ILIKE ?)
                """);
            params.add(like);
            params.add(like);
            params.add(like);
            params.add(like);
        }
        if (type != null && !type.isBlank()) {
            where.append(" AND equipment_type = ?");
            params.add(type.trim());
        }
        if (status != null && !status.isBlank()) {
            String normalizedStatus = status.trim().toUpperCase();
            if ("AVAILABLE".equals(normalizedStatus) || "IN_USE".equals(normalizedStatus)) {
                where.append(" AND status = ?");
                params.add(normalizedStatus);
            }
        }

        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT id, equipment_code, qr_token, equipment_type, status,
                   current_holder_name, borrowed_at, photo_path, remark, created_at, updated_at
            FROM equipment
            """ + where + " ORDER BY id DESC", params.toArray());

        List<Map<String, Object>> items = rows.stream().map(this::toAdminDto).toList();

        Map<String, Object> counts = jdbc.queryForMap("""
            SELECT COUNT(*) AS total,
                   COUNT(*) FILTER (WHERE status = 'AVAILABLE') AS available,
                   COUNT(*) FILTER (WHERE status = 'IN_USE') AS in_use
            FROM equipment
            """);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("total", ((Number) counts.get("total")).longValue());
        summary.put("available", ((Number) counts.get("available")).longValue());
        summary.put("inUse", ((Number) counts.get("in_use")).longValue());

        List<String> types = jdbc.queryForList(
            "SELECT DISTINCT equipment_type FROM equipment ORDER BY equipment_type", String.class);
        List<String> holders = jdbc.queryForList("""
            SELECT holder_name FROM (
                SELECT holder_name, MAX(operated_at) AS last_at
                FROM equipment_borrow_log
                WHERE holder_name IS NOT NULL AND holder_name <> ''
                GROUP BY holder_name
            ) t
            ORDER BY last_at DESC
            LIMIT 30
            """, String.class);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("items", items);
        res.put("summary", summary);
        res.put("types", types);
        res.put("holders", holders);
        res.put("publicBaseUrl", publicBaseUrl);
        return res;
    }

    public Map<String, Object> create(String requestedCode, String equipmentType, String photoPath, String remark) {
        String type = requireText(equipmentType, "设备类型不能为空", 64);
        String cleanPhoto = cleanOptionalPhoto(photoPath);
        String cleanRemark = cleanOptionalText(remark, 255);
        String customCode = (requestedCode == null || requestedCode.isBlank())
            ? null
            : requireText(requestedCode, "设备编号不能为空", 32);

        for (int attempt = 0; attempt < MAX_CREATE_RETRIES; attempt++) {
            try {
                Map<String, Object> created = txTemplate.execute(status -> {
                    String code = customCode != null ? customCode : nextCode();
                    String qrToken = generateQrToken();
                    Long id = jdbc.queryForObject("""
                        INSERT INTO equipment (equipment_code, qr_token, equipment_type, status, photo_path, remark)
                        VALUES (?, ?, ?, 'AVAILABLE', ?, ?)
                        RETURNING id
                        """, Long.class, code, qrToken, type, cleanPhoto, cleanRemark);
                    return findAdminById(id);
                });
                if (created != null) {
                    return created;
                }
            } catch (DataIntegrityViolationException ex) {
                if (customCode != null && isCodeConflict(ex)) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "设备编号 " + customCode + " 已存在");
                }
                if (attempt == MAX_CREATE_RETRIES - 1) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "设备编号或二维码生成冲突，请重试");
                }
            }
        }
        throw new ResponseStatusException(HttpStatus.CONFLICT, "创建设备失败，请重试");
    }

    @Transactional
    public Map<String, Object> update(long id, String requestedCode, String equipmentType, String photoPath, String remark) {
        Map<String, Object> existing = findRawById(id);
        String oldPhoto = (String) existing.get("photo_path");

        String code = (requestedCode == null || requestedCode.isBlank())
            ? (String) existing.get("equipment_code")
            : requireText(requestedCode, "设备编号不能为空", 32);
        String type = requireText(equipmentType, "设备类型不能为空", 64);
        String cleanPhoto = cleanOptionalPhoto(photoPath);
        String cleanRemark = cleanOptionalText(remark, 255);

        try {
            jdbc.update("""
                UPDATE equipment
                SET equipment_code = ?, equipment_type = ?, photo_path = ?, remark = ?, updated_at = NOW()
                WHERE id = ?
                """, code, type, cleanPhoto, cleanRemark, id);
        } catch (DataIntegrityViolationException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "设备编号 " + code + " 已存在");
        }

        if (oldPhoto != null && !oldPhoto.equals(cleanPhoto)) {
            storage.deleteQuietly(oldPhoto);
        }
        return findAdminById(id);
    }

    @Transactional
    public void delete(long id) {
        Map<String, Object> existing = findRawById(id);
        String oldPhoto = (String) existing.get("photo_path");
        jdbc.update("DELETE FROM equipment WHERE id = ?", id);
        storage.deleteQuietly(oldPhoto);
    }

    @Transactional
    public Map<String, Object> borrowById(long id, String holderName, String note, String operatorName) {
        return borrowInternal("id", id, holderName, note, operatorName, false);
    }

    @Transactional
    public Map<String, Object> returnById(long id, String note, String operatorName) {
        return returnInternal("id", id, note, operatorName, false);
    }

    @Transactional
    public Map<String, Object> borrowByQrToken(String qrToken, String holderName, String note) {
        return borrowInternal("qr_token", cleanQrToken(qrToken), holderName, note, "扫码自助", true);
    }

    @Transactional
    public Map<String, Object> returnByQrToken(String qrToken, String note) {
        return returnInternal("qr_token", cleanQrToken(qrToken), note, "扫码自助", true);
    }

    public List<Map<String, Object>> logsById(long id) {
        findRawById(id);
        return queryLogs(id, 200);
    }

    public Map<String, Object> getPublicByQrToken(String qrToken) {
        Map<String, Object> row = findRawByQrToken(cleanQrToken(qrToken));
        return toPublicDto(row);
    }

    private Map<String, Object> borrowInternal(
        String keyColumn,
        Object keyValue,
        String rawHolderName,
        String rawNote,
        String operatorName,
        boolean publicView
    ) {
        String holderName = requireText(rawHolderName, "请输入使用人姓名", 32);
        String note = cleanOptionalText(rawNote, 255);
        String cleanOperator = cleanOptionalText(operatorName, 64);

        Map<String, Object> target = "id".equals(keyColumn)
            ? findRawById(((Number) keyValue).longValue())
            : findRawByQrToken((String) keyValue);
        long equipmentId = ((Number) target.get("id")).longValue();

        int updated = jdbc.update("""
            UPDATE equipment
            SET status = 'IN_USE',
                current_holder_name = ?,
                borrowed_at = NOW(),
                updated_at = NOW()
            WHERE id = ? AND status = 'AVAILABLE'
            """, holderName, equipmentId);

        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该设备当前已被他人借出");
        }

        jdbc.update("""
            INSERT INTO equipment_borrow_log (equipment_id, action, holder_name, operator_name, note, operated_at)
            VALUES (?, 'BORROW', ?, ?, ?, NOW())
            """, equipmentId, holderName, cleanOperator, note);

        Map<String, Object> refreshed = findRawById(equipmentId);
        return publicView ? toPublicDto(refreshed) : toAdminDto(refreshed);
    }

    private Map<String, Object> returnInternal(
        String keyColumn,
        Object keyValue,
        String rawNote,
        String operatorName,
        boolean publicView
    ) {
        String note = cleanOptionalText(rawNote, 255);
        String cleanOperator = cleanOptionalText(operatorName, 64);

        Map<String, Object> target = "id".equals(keyColumn)
            ? findRawById(((Number) keyValue).longValue())
            : findRawByQrToken((String) keyValue);
        long equipmentId = ((Number) target.get("id")).longValue();
        String previousHolder = (String) target.get("current_holder_name");
        if (previousHolder == null || previousHolder.isBlank()) {
            previousHolder = "未知";
        }

        int updated = jdbc.update("""
            UPDATE equipment
            SET status = 'AVAILABLE',
                current_holder_name = NULL,
                borrowed_at = NULL,
                updated_at = NOW()
            WHERE id = ? AND status = 'IN_USE'
            """, equipmentId);

        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该设备当前已在库，无需重复归还");
        }

        jdbc.update("""
            INSERT INTO equipment_borrow_log (equipment_id, action, holder_name, operator_name, note, operated_at)
            VALUES (?, 'RETURN', ?, ?, ?, NOW())
            """, equipmentId, previousHolder, cleanOperator, note);

        Map<String, Object> refreshed = findRawById(equipmentId);
        return publicView ? toPublicDto(refreshed) : toAdminDto(refreshed);
    }

    private Map<String, Object> findRawById(long id) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT id, equipment_code, qr_token, equipment_type, status,
                   current_holder_name, borrowed_at, photo_path, remark, created_at, updated_at
            FROM equipment WHERE id = ?
            """, id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "设备不存在");
        }
        return rows.get(0);
    }

    private Map<String, Object> findRawByQrToken(String qrToken) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT id, equipment_code, qr_token, equipment_type, status,
                   current_holder_name, borrowed_at, photo_path, remark, created_at, updated_at
            FROM equipment WHERE qr_token = ?
            """, qrToken);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到该设备");
        }
        return rows.get(0);
    }

    private Map<String, Object> findAdminById(long id) {
        return toAdminDto(findRawById(id));
    }

    private List<Map<String, Object>> queryLogs(long equipmentId, int limit) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT id, equipment_id, action, holder_name, operator_name, note, operated_at
            FROM equipment_borrow_log
            WHERE equipment_id = ?
            ORDER BY operated_at DESC, id DESC
            LIMIT ?
            """, equipmentId, limit);

        return rows.stream().map(row -> {
            Map<String, Object> log = new LinkedHashMap<>();
            log.put("id", ((Number) row.get("id")).longValue());
            log.put("action", row.get("action"));
            log.put("holderName", row.get("holder_name"));
            log.put("operatorName", row.get("operator_name"));
            log.put("note", row.get("note"));
            log.put("operatedAt", toIso(row.get("operated_at")));
            return log;
        }).toList();
    }

    private Map<String, Object> toAdminDto(Map<String, Object> row) {
        String qrToken = (String) row.get("qr_token");
        String photoPath = (String) row.get("photo_path");
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("id", ((Number) row.get("id")).longValue());
        dto.put("equipmentCode", row.get("equipment_code"));
        dto.put("qrToken", qrToken);
        dto.put("qrUrl", publicBaseUrl + "/e/" + qrToken);
        dto.put("equipmentType", row.get("equipment_type"));
        dto.put("status", row.get("status"));
        dto.put("currentHolderName", row.get("current_holder_name"));
        dto.put("borrowedAt", toIso(row.get("borrowed_at")));
        dto.put("photoPath", photoPath);
        dto.put("photoUrl", photoPath == null ? null : "/api/public/equipment/photos/" + photoPath);
        dto.put("remark", row.get("remark"));
        dto.put("createdAt", toIso(row.get("created_at")));
        dto.put("updatedAt", toIso(row.get("updated_at")));
        return dto;
    }

    private Map<String, Object> toPublicDto(Map<String, Object> row) {
        long equipmentId = ((Number) row.get("id")).longValue();
        String photoPath = (String) row.get("photo_path");
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("equipmentCode", row.get("equipment_code"));
        dto.put("qrToken", row.get("qr_token"));
        dto.put("equipmentType", row.get("equipment_type"));
        dto.put("status", row.get("status"));
        dto.put("currentHolderName", row.get("current_holder_name"));
        dto.put("borrowedAt", toIso(row.get("borrowed_at")));
        dto.put("photoPath", photoPath);
        dto.put("photoUrl", photoPath == null ? null : "/api/public/equipment/photos/" + photoPath);
        dto.put("remark", row.get("remark"));
        dto.put("recentLogs", queryLogs(equipmentId, 5));
        return dto;
    }

    private String cleanOptionalPhoto(String photoPath) {
        if (photoPath == null || photoPath.isBlank()) {
            return null;
        }
        String trimmed = photoPath.trim();
        if (!storage.isValidFileName(trimmed)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "设备照片文件名无效");
        }
        return trimmed;
    }

    private static String cleanQrToken(String qrToken) {
        if (qrToken == null || !qrToken.trim().matches("^[A-Za-z0-9]{4,16}$")) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到该设备");
        }
        return qrToken.trim();
    }

    private static String requireText(String raw, String emptyMessage, int maxLen) {
        if (raw == null || raw.trim().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, emptyMessage);
        }
        String trimmed = raw.trim();
        if (trimmed.length() > maxLen) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "输入内容不能超过 " + maxLen + " 个字符");
        }
        return trimmed;
    }

    private static String cleanOptionalText(String raw, int maxLen) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > maxLen) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "备注内容不能超过 " + maxLen + " 个字符");
        }
        return trimmed;
    }

    private static String normalizeBaseUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            return "http://zjxf.aameow.com:8089";
        }
        String trimmed = raw.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static boolean isCodeConflict(DataIntegrityViolationException ex) {
        Throwable cur = ex;
        while (cur != null) {
            String msg = cur.getMessage();
            if (msg != null && msg.contains("equipment_code")) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }

    private static String toIso(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Instant instant) {
            return instant.toString();
        }
        if (value instanceof OffsetDateTime odt) {
            return odt.toInstant().toString();
        }
        if (value instanceof Timestamp ts) {
            return ts.toInstant().toString();
        }
        return value.toString();
    }
}
