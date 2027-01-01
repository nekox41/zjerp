package top.aameow.erpnext.system;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.auth.CurrentUser;
import top.aameow.erpnext.files.PrivateFileStorage;

import java.lang.management.ManagementFactory;
import java.net.InetAddress;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZonedDateTime;
import java.time.ZoneId;
import java.util.*;

@RestController
@RequestMapping("/api/system")
@PreAuthorize("hasAuthority('identity:write')")
public class SystemStatusController {
    private final JdbcTemplate jdbc;
    private final UpnpPortForwardingService upnp;
    private final PrivateFileStorage storage;

    public SystemStatusController(JdbcTemplate jdbc, UpnpPortForwardingService upnp, PrivateFileStorage storage) {
        this.jdbc = jdbc;
        this.upnp = upnp;
        this.storage = storage;
    }

    private void requireAdmin(Authentication a) {
        long id = ((CurrentUser) a.getPrincipal()).id();
        Integer count = jdbc.queryForObject(
            "SELECT COUNT(*) FROM erp_identity_role ir JOIN erp_role r ON r.id=ir.role_id JOIN erp_identity i ON i.id=ir.identity_id WHERE ir.identity_id=? AND r.code='admin' AND i.status='active'",
            Integer.class, id);
        if (count == null || count == 0) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅系统管理员可查看系统状态与配置 UPnP");
        }
    }

    @GetMapping("/status")
    public Map<String, Object> status(Authentication a) {
        requireAdmin(a);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("checkedAt", ZonedDateTime.now(ZoneId.of("Asia/Shanghai")).toString());
        out.put("upnp", upnp.getStatus());
        out.put("database", databaseStatus());
        out.put("runtime", runtimeStatus());
        return out;
    }

    @PostMapping("/upnp/refresh")
    public Map<String, Object> refreshUpnp(@RequestBody(required = false) Map<String, Object> body, Authentication a) {
        requireAdmin(a);
        if (body == null || body.isEmpty()) {
            return upnp.refreshMapping();
        }
        Map<String, Object> current = upnp.getStatus();
        String flag = Objects.toString(body.getOrDefault("enabled", current.get("enabled"))).strip();
        if (!"true".equalsIgnoreCase(flag) && !"false".equalsIgnoreCase(flag)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "启用状态必须为布尔值");
        }
        boolean enabled = Boolean.parseBoolean(flag);
        int extPort = parsePort(body.get("externalPort"), ((Number) current.get("externalPort")).intValue());
        int intPort = parsePort(body.get("internalPort"), ((Number) current.get("internalPort")).intValue());
        String proto = body.containsKey("protocol") ? Objects.toString(body.get("protocol"), "TCP") : Objects.toString(current.get("protocol"), "TCP");
        int lease = body.containsKey("leaseSeconds") ? parseNonNegInt(body.get("leaseSeconds"), 3600) : ((Number) current.get("leaseSeconds")).intValue();
        String desc = body.containsKey("description") ? Objects.toString(body.get("description"), "ZJERP-Next") : Objects.toString(current.get("description"), "ZJERP-Next");

        try {
            return upnp.updateAndApply(new UpnpPortForwardingService.Config(enabled, extPort, intPort, proto, lease, desc));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    @PostMapping("/upnp/unmap")
    public Map<String, Object> unmapUpnp(Authentication a) {
        requireAdmin(a);
        return upnp.unmapAndDisable();
    }

    private Map<String, Object> databaseStatus() {
        Map<String, Object> db = new LinkedHashMap<>();
        long t0 = System.nanoTime();
        try {
            Map<String, Object> info = jdbc.queryForMap("""
                SELECT current_database() AS db_name,
                       version() AS pg_version,
                       pg_database_size(current_database()) AS db_size_bytes,
                       pg_postmaster_start_time()::TEXT AS started_at,
                       (SELECT COUNT(*) FROM pg_stat_activity WHERE datname=current_database()) AS active_connections
                """);
            long latencyMs = Math.max(1L, (System.nanoTime() - t0) / 1_000_000L);
            db.put("status", "UP");
            db.put("latencyMs", latencyMs);
            db.put("databaseName", info.get("db_name"));
            db.put("version", Objects.toString(info.get("pg_version"), ""));
            db.put("sizeBytes", ((Number) info.get("db_size_bytes")).longValue());
            db.put("startedAt", Objects.toString(info.get("started_at"), ""));
            db.put("activeConnections", ((Number) info.get("active_connections")).longValue());

            Map<String, Object> counts = new LinkedHashMap<>();
            counts.put("identities", countTable("SELECT COUNT(*) FROM erp_identity"));
            counts.put("employees", countTable("SELECT COUNT(*) FROM erp_employee"));
            counts.put("partners", countTable("SELECT COUNT(*) FROM erp_partner"));
            counts.put("customers", countTable("SELECT COUNT(*) FROM erp_customer"));
            counts.put("contracts", countTable("SELECT COUNT(*) FROM erp_contract"));
            counts.put("projects", countTable("SELECT COUNT(*) FROM erp_project"));
            counts.put("maintenanceCards", countTable("SELECT COUNT(*) FROM erp_maintenance_card"));
            counts.put("files", countTable("SELECT COUNT(*) FROM erp_file_object"));
            counts.put("migrationRuns", countTable("SELECT COUNT(*) FROM erp_legacy_migration_run"));
            db.put("tableCounts", counts);
        } catch (Exception e) {
            db.put("status", "DOWN");
            db.put("error", "无法读取数据库状态");
        }
        return db;
    }

    private Map<String, Object> runtimeStatus() {
        Map<String, Object> rt = new LinkedHashMap<>();
        Runtime r = Runtime.getRuntime();
        long heapUsed = r.totalMemory() - r.freeMemory();
        long heapMax = r.maxMemory();
        rt.put("appStatus", "UP");
        rt.put("javaVersion", System.getProperty("java.version"));
        rt.put("osName", System.getProperty("os.name") + " " + System.getProperty("os.arch"));
        rt.put("timezone", TimeZone.getDefault().getID());
        rt.put("uptimeMs", ManagementFactory.getRuntimeMXBean().getUptime());
        rt.put("cpuCores", r.availableProcessors());
        rt.put("heapUsedBytes", heapUsed);
        rt.put("heapTotalBytes", r.totalMemory());
        rt.put("heapMaxBytes", heapMax);
        rt.put("networkInterfaces", UpnpIgdClient.listLocalIpv4Interfaces());

        try {
            rt.put("hostname", InetAddress.getLocalHost().getHostName());
        } catch (Exception e) {
            rt.put("hostname", "unknown");
        }

        Map<String, Object> disk = new LinkedHashMap<>();
        Path root = storage.rootPath();
        disk.put("storageRoot", root.toString());
        try {
            Files.createDirectories(root);
            FileStore store = Files.getFileStore(root);
            disk.put("usableBytes", store.getUsableSpace());
            disk.put("totalBytes", store.getTotalSpace());
            Long storedBytes = jdbc.queryForObject("SELECT COALESCE(SUM(byte_size),0) FROM erp_file_object", Long.class);
            disk.put("archivedFileBytes", storedBytes == null ? 0L : storedBytes);
        } catch (Exception e) {
            disk.put("error", "无法读取存储状态");
        }
        rt.put("storage", disk);
        return rt;
    }

    private long countTable(String sql) {
        Long v = jdbc.queryForObject(sql, Long.class);
        return v == null ? 0L : v;
    }

    private static int parsePort(Object raw, int fallback) {
        if (raw == null || raw.toString().isBlank()) return fallback;
        try {
            return Integer.parseInt(raw.toString().strip());
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "端口格式无效");
        }
    }

    private static int parseNonNegInt(Object raw, int fallback) {
        if (raw == null || raw.toString().isBlank()) return fallback;
        try {
            int seconds = Integer.parseInt(raw.toString().strip());
            if (seconds < 0) throw new NumberFormatException();
            return seconds;
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "租期秒数格式无效");
        }
    }
}
