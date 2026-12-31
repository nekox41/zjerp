package top.aameow.erpnext.migration;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.auth.CurrentUser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@RestController
@RequestMapping("/api/migration/sql")
@PreAuthorize("hasAuthority('identity:write')")
public class SqlMigrationController {
    private static final long MAX_SQL_BYTES = 100L * 1024 * 1024;
    private static final long STAGING_TTL_SECONDS = 30 * 60;
    private static final int MAX_STAGED_ENTRIES = 4;

    private final JdbcTemplate jdbc;
    private final LegacySqlRemapper remapper;
    private final Map<String, StagedSql> staged = new ConcurrentHashMap<>();

    public SqlMigrationController(JdbcTemplate jdbc, LegacySqlRemapper remapper) {
        this.jdbc = jdbc;
        this.remapper = remapper;
    }

    private record StagedSql(String id, long ownerId, String fileName, Path filePath, String sha256, Instant expiresAt) {}

    private long requireAdmin(Authentication a) {
        if (a == null || !a.isAuthenticated() || !(a.getPrincipal() instanceof CurrentUser actor)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅系统管理员可访问迁移控制台");
        }
        long id = actor.id();
        Integer count = jdbc.queryForObject(
            "SELECT COUNT(*) FROM erp_identity_role ir JOIN erp_role r ON r.id=ir.role_id JOIN erp_identity i ON i.id=ir.identity_id WHERE ir.identity_id=? AND r.code='admin' AND i.status='active'",
            Integer.class, id);
        if (count == null || count == 0) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅系统管理员可操作数据迁移");
        }
        return id;
    }

    @PostMapping(value = "/analyze", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> analyze(
        @RequestPart("file") MultipartFile file,
        @RequestParam(defaultValue = "true") boolean migrateUsers,
        @RequestParam(defaultValue = "true") boolean autoCreateMaintenanceProjects,
        @RequestParam(defaultValue = "true") boolean syncMaintenanceCards,
        @RequestParam(defaultValue = "true") boolean syncLegacyDocuments,
        @RequestParam(defaultValue = "true") boolean syncNumberPools,
        Authentication a
    ) {
        long actorId = requireAdmin(a);
        byte[] bytes = readSqlFile(file);
        String fileName = cleanFilename(file.getOriginalFilename());
        LegacySqlParser.ParsedDump dump;
        try {
            dump = LegacySqlParser.parse(bytes);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }

        var opts = new LegacySqlRemapper.MigrationOptions(
            migrateUsers, autoCreateMaintenanceProjects, syncMaintenanceCards, syncLegacyDocuments, syncNumberPools);
        Map<String, Object> analysis = new LinkedHashMap<>(remapper.analyze(dump, opts, fileName));
        String stagingId = stageBytes(actorId, fileName, bytes, dump.sha256());
        analysis.put("stagingId", stagingId);
        return analysis;
    }

    @PostMapping(value = "/execute", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> executeMultipart(
        @RequestPart(value = "file", required = false) MultipartFile file,
        @RequestParam(required = false) String stagingId,
        @RequestParam(required = false) String expectedSha256,
        @RequestParam(defaultValue = "true") boolean migrateUsers,
        @RequestParam(defaultValue = "true") boolean autoCreateMaintenanceProjects,
        @RequestParam(defaultValue = "true") boolean syncMaintenanceCards,
        @RequestParam(defaultValue = "true") boolean syncLegacyDocuments,
        @RequestParam(defaultValue = "true") boolean syncNumberPools,
        Authentication a
    ) {
        long actorId = requireAdmin(a);
        byte[] bytes;
        String fileName;
        boolean direct = file != null && !file.isEmpty();
        String stagedHash = null;
        if (direct) {
            bytes = readSqlFile(file);
            fileName = cleanFilename(file.getOriginalFilename());
        } else if (stagingId != null && !stagingId.isBlank()) {
            StagedSql entry = staged.get(stagingId.trim());
            if (entry == null || entry.ownerId() != actorId || entry.expiresAt().isBefore(Instant.now())) {
                if (entry != null && entry.ownerId() == actorId) removeStaged(entry.id());
                throw new ResponseStatusException(HttpStatus.GONE, "预检暂存文件已过期或不存在，请重新上传 SQL 文件");
            }
            if (expectedSha256 != null && !expectedSha256.isBlank() && !expectedSha256.equalsIgnoreCase(entry.sha256())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "文件校验摘要不一致，请重新上传预检");
            }
            stagedHash = entry.sha256();
            try (var input = Files.newInputStream(entry.filePath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                bytes = readBounded(input);
                fileName = entry.fileName();
            } catch (IOException e) {
                throw new ResponseStatusException(HttpStatus.GONE, "读取暂存 SQL 文件失败，请重新上传");
            }
        } else {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请先选择或拖入旧版数据库 .sql 文件");
        }

        LegacySqlParser.ParsedDump dump;
        try {
            dump = LegacySqlParser.parse(bytes);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }

        if ((stagedHash != null && !stagedHash.equalsIgnoreCase(dump.sha256()))
                || (expectedSha256 != null && !expectedSha256.isBlank() && !expectedSha256.equalsIgnoreCase(dump.sha256()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "文件校验摘要不一致，请重新上传预检");
        }

        var opts2 = new LegacySqlRemapper.MigrationOptions(
            migrateUsers, autoCreateMaintenanceProjects, syncMaintenanceCards, syncLegacyDocuments, syncNumberPools);
        Map<String, Object> result = remapper.execute(dump, opts2, actorId, fileName);
        if (!direct) {
            removeStaged(stagingId.trim());
        }
        return result;
    }

    private byte[] readSqlFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择非空的 .sql 数据库文件");
        }
        if (file.getSize() > MAX_SQL_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "SQL 文件不能超过 100MB");
        }
        String name = cleanFilename(file.getOriginalFilename()).toLowerCase(Locale.ROOT);
        if (!name.endsWith(".sql") && !name.endsWith(".txt")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "仅支持上传 .sql 导出的数据库脚本文件");
        }
        try (var input = file.getInputStream()) {
            return readBounded(input);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "无法读取上传的 SQL 文件");
        }
    }

    private byte[] readBounded(java.io.InputStream input) throws IOException {
        byte[] bytes = input.readNBytes((int) MAX_SQL_BYTES + 1);
        if (bytes.length > MAX_SQL_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "SQL 文件不能超过 100MB");
        }
        return bytes;
    }

    private String cleanFilename(String raw) {
        if (raw == null || raw.isBlank()) return "legacy.sql";
        String cleaned = raw.replace('\\', '/');
        int slash = cleaned.lastIndexOf('/');
        if (slash >= 0) cleaned = cleaned.substring(slash + 1);
        return cleaned.isBlank() ? "legacy.sql" : cleaned;
    }

    private synchronized String stageBytes(long ownerId, String fileName, byte[] bytes, String sha256) {
        evictExpiredAndExcess();
        String id = UUID.randomUUID().toString();
        try {
            Path dir = Paths.get(System.getProperty("java.io.tmpdir"), "zjerp-sql-staging");
            Files.createDirectories(dir);
            Path path = Files.createTempFile(dir, id, ".sql");
            try {
                Files.write(path, bytes);
            } catch (IOException e) {
                Files.deleteIfExists(path);
                throw e;
            }
            staged.put(id, new StagedSql(id, ownerId, fileName, path, sha256, Instant.now().plusSeconds(STAGING_TTL_SECONDS)));
            return id;
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "暂存 SQL 文件失败");
        }
    }

    private void removeStaged(String id) {
        StagedSql removed = staged.remove(id);
        if (removed != null) {
            try { Files.deleteIfExists(removed.filePath()); } catch (IOException ignored) {}
        }
    }

    private void evictExpiredAndExcess() {
        Instant now = Instant.now();
        List<String> expired = staged.values().stream()
            .filter(s -> s.expiresAt().isBefore(now))
            .map(StagedSql::id)
            .toList();
        expired.forEach(this::removeStaged);
        while (staged.size() >= MAX_STAGED_ENTRIES) {
            staged.values().stream()
                .min(Comparator.comparing(StagedSql::expiresAt))
                .map(StagedSql::id)
                .ifPresent(this::removeStaged);
        }
    }
}
