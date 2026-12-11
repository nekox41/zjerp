package top.aameow.erpnext.system;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/** Manages UPnP IGD port forwarding lifecycle, DB-backed settings, and periodic lease renewal. */
@Service
public class UpnpPortForwardingService {
    private static final String SETTING_KEY = "upnp_config";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final JdbcTemplate jdbc;
    private final UpnpIgdClient client = new UpnpIgdClient();

    private volatile Config config;
    private volatile String status = "idle";
    private volatile String statusMessage = "等待检查 UPnP 网关";
    private volatile String externalIp = "";
    private volatile String localIp = "";
    private volatile String gatewayName = "";
    private volatile String gatewayModel = "";
    private volatile String gatewayHost = "";
    private volatile String controlUrl = "";
    private volatile String serviceType = "";
    private volatile int activeLeaseSeconds = 0;
    private volatile Instant lastAttemptAt;
    private volatile Instant lastSuccessAt;
    private volatile String lastError = "";

    public UpnpPortForwardingService(
        JdbcTemplate jdbc,
        @Value("${erp.upnp.enabled:true}") boolean enabled,
        @Value("${erp.upnp.external-port:8089}") int externalPort,
        @Value("${erp.upnp.internal-port:8089}") int internalPort,
        @Value("${erp.upnp.protocol:TCP}") String protocol,
        @Value("${erp.upnp.lease-seconds:3600}") int leaseSeconds,
        @Value("${erp.upnp.description:ZJERP-Next}") String description
    ) {
        this.jdbc = jdbc;
        this.config = new Config(enabled, externalPort, internalPort, normalizeProto(protocol), Math.max(0, leaseSeconds), normalizeDesc(description));
    }

    public record Config(
        boolean enabled,
        int externalPort,
        int internalPort,
        String protocol,
        int leaseSeconds,
        String description
    ) {}

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        loadPersistedConfig();
        if (!config.enabled()) {
            status = "disabled";
            statusMessage = "UPnP 自动端口转发已关闭";
            return;
        }
        status = "discovering";
        statusMessage = "正在局域网内搜索 UPnP 网关…";
        Thread t = new Thread(this::refreshMappingSafe, "zjerp-upnp-init");
        t.setDaemon(true);
        t.start();
    }

    @Scheduled(fixedDelay = 600_000, initialDelay = 600_000)
    public void renewLease() {
        if (config.enabled()) {
            refreshMappingSafe();
        }
    }

    public synchronized Map<String, Object> updateAndApply(Config next) {
        this.config = new Config(
            next.enabled(),
            validatePort(next.externalPort()),
            validatePort(next.internalPort()),
            normalizeProto(next.protocol()),
            Math.max(0, Math.min(86400, next.leaseSeconds())),
            normalizeDesc(next.description())
        );
        savePersistedConfig(this.config);
        if (this.config.enabled()) {
            return refreshMapping();
        } else {
            return unmapAndDisable();
        }
    }

    public synchronized Map<String, Object> refreshMapping() {
        lastAttemptAt = Instant.now();
        lastError = "";
        if (!config.enabled()) {
            status = "disabled";
            statusMessage = "UPnP 自动端口转发已停用";
            return getStatus();
        }
        try {
            Optional<UpnpIgdClient.GatewayInfo> maybeGw = client.discoverGateway();
            if (maybeGw.isEmpty()) {
                status = "no_gateway";
                externalIp = "";
                gatewayName = "";
                gatewayModel = "";
                gatewayHost = "";
                controlUrl = "";
                serviceType = "";
                localIp = firstLocalIp();
                statusMessage = "未发现支持 UPnP 的路由器网关（若运行在容器/WSL NAT 网络下，请使用宿主机网络或确认路由器已开启 UPnP）";
                return getStatus();
            }
            UpnpIgdClient.GatewayInfo gw = maybeGw.get();
            gatewayName = gw.friendlyName();
            gatewayModel = gw.modelName();
            gatewayHost = gw.gatewayHost();
            controlUrl = gw.controlUrl();
            serviceType = gw.serviceType();
            localIp = gw.localIp();

            String extIp = client.getExternalIpAddress(gw);
            externalIp = extIp;
            int grantedLease = client.addPortMapping(
                gw,
                config.externalPort(),
                gw.localIp(),
                config.internalPort(),
                config.protocol(),
                config.description(),
                config.leaseSeconds()
            );
            activeLeaseSeconds = grantedLease;
            status = "mapped";
            lastSuccessAt = Instant.now();
            statusMessage = extIp.isBlank()
                ? "UPnP 端口映射已建立（" + gw.localIp() + ":" + config.internalPort() + " ← :" + config.externalPort() + "）"
                : "已映射公网 IPv4：" + extIp + ":" + config.externalPort() + " → " + gw.localIp() + ":" + config.internalPort();
        } catch (Exception e) {
            status = "error";
            lastError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            statusMessage = "UPnP 映射失败：" + lastError;
        }
        return getStatus();
    }

    public synchronized Map<String, Object> unmapAndDisable() {
        lastAttemptAt = Instant.now();
        this.config = new Config(false, config.externalPort(), config.internalPort(), config.protocol(), config.leaseSeconds(), config.description());
        savePersistedConfig(this.config);
        try {
            Optional<UpnpIgdClient.GatewayInfo> maybeGw = client.discoverGateway();
            if (maybeGw.isPresent()) {
                client.deletePortMapping(maybeGw.get(), config.externalPort(), config.protocol());
            }
            lastError = "";
            status = "disabled";
            statusMessage = "已取消 UPnP 端口映射并停用自动转发";
        } catch (Exception e) {
            lastError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            status = "disabled";
            statusMessage = "已停用自动转发（清理映射时提示：" + lastError + "）";
        }
        return getStatus();
    }

    public Map<String, Object> getStatus() {
        Map<String, Object> out = new LinkedHashMap<>();
        Config c = this.config;
        out.put("enabled", c.enabled());
        out.put("status", status);
        out.put("statusMessage", statusMessage);
        out.put("externalIp", externalIp);
        out.put("externalPort", c.externalPort());
        out.put("internalIp", localIp.isBlank() ? firstLocalIp() : localIp);
        out.put("internalPort", c.internalPort());
        out.put("protocol", c.protocol());
        out.put("leaseSeconds", c.leaseSeconds());
        out.put("activeLeaseSeconds", activeLeaseSeconds);
        out.put("description", c.description());
        out.put("gatewayName", gatewayName);
        out.put("gatewayModel", gatewayModel);
        out.put("gatewayHost", gatewayHost);
        out.put("controlUrl", controlUrl);
        out.put("serviceType", serviceType);
        out.put("publicUrl", ("mapped".equals(status) && !externalIp.isBlank())
            ? ("http://" + externalIp + (c.externalPort() == 80 ? "" : ":" + c.externalPort()) + "/next.html")
            : "");
        out.put("lastAttemptAt", lastAttemptAt == null ? null : lastAttemptAt.toString());
        out.put("lastSuccessAt", lastSuccessAt == null ? null : lastSuccessAt.toString());
        out.put("lastError", lastError);
        return out;
    }

    private void refreshMappingSafe() {
        try {
            refreshMapping();
        } catch (Exception ignored) {}
    }

    private void loadPersistedConfig() {
        try {
            List<String> rows = jdbc.queryForList(
                "SELECT setting_value FROM erp_system_setting WHERE setting_key=?", String.class, SETTING_KEY);
            if (!rows.isEmpty()) {
                Config saved = JSON.readValue(rows.get(0), Config.class);
                this.config = new Config(
                    saved.enabled(),
                    validatePortOrFallback(saved.externalPort(), config.externalPort()),
                    validatePortOrFallback(saved.internalPort(), config.internalPort()),
                    normalizeProto(saved.protocol()),
                    Math.max(0, saved.leaseSeconds()),
                    normalizeDesc(saved.description())
                );
            }
        } catch (Exception ignored) {
            // Keep application.yml defaults if settings table isn't initialized yet (e.g. unit tests)
        }
    }

    private void savePersistedConfig(Config cfg) {
        try {
            String json = JSON.writeValueAsString(cfg);
            jdbc.update("""
                INSERT INTO erp_system_setting(setting_key, setting_value)
                VALUES(?,?)
                ON CONFLICT (setting_key)
                DO UPDATE SET setting_value=EXCLUDED.setting_value, updated_at=CURRENT_TIMESTAMP(3)
                """, SETTING_KEY, json);
        } catch (Exception ignored) {}
    }

    private static String firstLocalIp() {
        List<Map<String, Object>> ifaces = UpnpIgdClient.listLocalIpv4Interfaces();
        return ifaces.isEmpty() ? "127.0.0.1" : Objects.toString(ifaces.get(0).get("ipAddress"), "127.0.0.1");
    }

    private static int validatePort(int p) {
        if (p < 1 || p > 65535) throw new IllegalArgumentException("端口号必须在 1 到 65535 之间");
        return p;
    }

    private static int validatePortOrFallback(int p, int fallback) {
        return (p >= 1 && p <= 65535) ? p : fallback;
    }

    private static String normalizeProto(String raw) {
        return "UDP".equalsIgnoreCase(raw) ? "UDP" : "TCP";
    }

    private static String normalizeDesc(String raw) {
        if (raw == null || raw.isBlank()) return "ZJERP-Next";
        String t = raw.trim();
        return t.length() > 64 ? t.substring(0, 64) : t;
    }
}
