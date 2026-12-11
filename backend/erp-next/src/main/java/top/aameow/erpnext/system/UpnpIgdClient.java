package top.aameow.erpnext.system;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.*;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

/** Lightweight, zero-dependency UPnP IGD (SSDP + SOAP) client for router WAN port forwarding. */
public final class UpnpIgdClient {
    private static final String SSDP_ADDR = "239.255.255.250";
    private static final int SSDP_PORT = 1900;
    private static final List<String> SEARCH_TARGETS = List.of(
        "urn:schemas-upnp-org:device:InternetGatewayDevice:1",
        "urn:schemas-upnp-org:device:InternetGatewayDevice:2",
        "urn:schemas-upnp-org:service:WANIPConnection:1",
        "urn:schemas-upnp-org:service:WANPPPConnection:1"
    );
    private static final Set<String> WAN_SERVICES = Set.of(
        "urn:schemas-upnp-org:service:WANIPConnection:1",
        "urn:schemas-upnp-org:service:WANIPConnection:2",
        "urn:schemas-upnp-org:service:WANPPPConnection:1"
    );

    private final HttpClient http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(3))
        .build();

    public record GatewayInfo(
        String locationUrl,
        String controlUrl,
        String serviceType,
        String friendlyName,
        String modelName,
        String gatewayHost,
        String localIp
    ) {}

    public record MappingCheck(boolean active, String internalClient, int internalPort, int leaseDuration) {}

    public Optional<GatewayInfo> discoverGateway() throws IOException {
        Set<String> locations = discoverLocations();
        for (String location : locations) {
            try {
                Optional<GatewayInfo> gw = fetchAndParseDescription(location);
                if (gw.isPresent()) return gw;
            } catch (Exception ignored) {
                // Try next SSDP responder if multiple UPnP devices exist on the LAN
            }
        }
        return Optional.empty();
    }

    private Set<String> discoverLocations() throws IOException {
        Set<String> locations = new LinkedHashSet<>();
        List<InetAddress> localBindAddrs = listCandidateIpv4Addresses();
        if (localBindAddrs.isEmpty()) {
            probeSocket(null, locations);
            return locations;
        }
        for (InetAddress addr : localBindAddrs) {
            try {
                probeSocket(addr, locations);
                if (!locations.isEmpty()) break;
            } catch (IOException ignored) {
                // Continue probing remaining LAN interfaces
            }
        }
        return locations;
    }

    private void probeSocket(InetAddress bindAddr, Set<String> locations) throws IOException {
        InetAddress mcast = InetAddress.getByName(SSDP_ADDR);
        try (DatagramSocket socket = bindAddr == null
            ? new DatagramSocket()
            : new DatagramSocket(new InetSocketAddress(bindAddr, 0))) {
            socket.setSoTimeout(700);
            for (String st : SEARCH_TARGETS) {
                String msg = "M-SEARCH * HTTP/1.1\r\n"
                    + "HOST: 239.255.255.250:1900\r\n"
                    + "MAN: \"ssdp:discover\"\r\n"
                    + "MX: 1\r\n"
                    + "ST: " + st + "\r\n\r\n";
                byte[] payload = msg.getBytes(StandardCharsets.US_ASCII);
                socket.send(new DatagramPacket(payload, payload.length, mcast, SSDP_PORT));
            }
            byte[] buf = new byte[4096];
            long deadline = System.currentTimeMillis() + 1800L;
            while (System.currentTimeMillis() < deadline) {
                DatagramPacket packet = new DatagramPacket(buf, buf.length);
                try {
                    socket.receive(packet);
                    String text = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8);
                    String loc = extractHeader(text, "LOCATION");
                    if (loc != null && loc.toLowerCase(Locale.ROOT).startsWith("http")) {
                        locations.add(loc.trim());
                    }
                } catch (SocketTimeoutException e) {
                    break;
                }
            }
        }
    }

    private Optional<GatewayInfo> fetchAndParseDescription(String locationUrl) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(locationUrl))
            .timeout(Duration.ofSeconds(4))
            .GET()
            .build();
        HttpResponse<byte[]> resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            return Optional.empty();
        }
        Document doc = parseXmlSecure(resp.body());
        String friendlyName = firstTagText(doc, "friendlyName");
        String modelName = firstTagText(doc, "modelName");
        String urlBase = firstTagText(doc, "URLBase");
        URI baseUri = URI.create(urlBase != null && !urlBase.isBlank() ? urlBase.trim() : locationUrl);

        NodeList services = doc.getElementsByTagName("service");
        for (int i = 0; i < services.getLength(); i++) {
            if (!(services.item(i) instanceof Element el)) continue;
            String serviceType = childText(el, "serviceType");
            String controlPath = childText(el, "controlURL");
            if (serviceType != null && WAN_SERVICES.contains(serviceType.trim()) && controlPath != null && !controlPath.isBlank()) {
                URI controlUri = baseUri.resolve(controlPath.trim());
                String gatewayHost = controlUri.getHost();
                String localIp = resolveOutboundLocalIp(controlUri);
                return Optional.of(new GatewayInfo(
                    locationUrl,
                    controlUri.toString(),
                    serviceType.trim(),
                    friendlyName == null ? "UPnP 路由器" : friendlyName.trim(),
                    modelName == null ? "" : modelName.trim(),
                    gatewayHost == null ? "" : gatewayHost,
                    localIp
                ));
            }
        }
        return Optional.empty();
    }

    public String getExternalIpAddress(GatewayInfo gw) throws Exception {
        String body = "<u:GetExternalIPAddress xmlns:u=\"" + xmlEscape(gw.serviceType()) + "\"/>";
        String xml = soapCall(gw, "GetExternalIPAddress", body);
        Document doc = parseXmlSecure(xml.getBytes(StandardCharsets.UTF_8));
        return Optional.ofNullable(firstTagText(doc, "NewExternalIPAddress")).map(String::trim).orElse("");
    }

    public int addPortMapping(
        GatewayInfo gw,
        int externalPort,
        String internalClient,
        int internalPort,
        String protocol,
        String description,
        int leaseSeconds
    ) throws Exception {
        try {
            sendAddPortMapping(gw, externalPort, internalClient, internalPort, protocol, description, leaseSeconds);
            return leaseSeconds;
        } catch (UpnpSoapException ex) {
            // Error 725 = OnlyPermanentLeasesSupported on many consumer/ISP routers; retry with permanent lease 0.
            if (ex.errorCode() == 725 && leaseSeconds > 0) {
                sendAddPortMapping(gw, externalPort, internalClient, internalPort, protocol, description, 0);
                return 0;
            }
            throw ex;
        }
    }

    private void sendAddPortMapping(
        GatewayInfo gw,
        int externalPort,
        String internalClient,
        int internalPort,
        String protocol,
        String description,
        int leaseSeconds
    ) throws Exception {
        String body = "<u:AddPortMapping xmlns:u=\"" + xmlEscape(gw.serviceType()) + "\">"
            + "<NewRemoteHost></NewRemoteHost>"
            + "<NewExternalPort>" + externalPort + "</NewExternalPort>"
            + "<NewProtocol>" + xmlEscape(protocol) + "</NewProtocol>"
            + "<NewInternalPort>" + internalPort + "</NewInternalPort>"
            + "<NewInternalClient>" + xmlEscape(internalClient) + "</NewInternalClient>"
            + "<NewEnabled>1</NewEnabled>"
            + "<NewPortMappingDescription>" + xmlEscape(description) + "</NewPortMappingDescription>"
            + "<NewLeaseDuration>" + Math.max(0, leaseSeconds) + "</NewLeaseDuration>"
            + "</u:AddPortMapping>";
        soapCall(gw, "AddPortMapping", body);
    }

    public void deletePortMapping(GatewayInfo gw, int externalPort, String protocol) throws Exception {
        String body = "<u:DeletePortMapping xmlns:u=\"" + xmlEscape(gw.serviceType()) + "\">"
            + "<NewRemoteHost></NewRemoteHost>"
            + "<NewExternalPort>" + externalPort + "</NewExternalPort>"
            + "<NewProtocol>" + xmlEscape(protocol) + "</NewProtocol>"
            + "</u:DeletePortMapping>";
        soapCall(gw, "DeletePortMapping", body);
    }

    public Optional<MappingCheck> getSpecificPortMappingEntry(GatewayInfo gw, int externalPort, String protocol) {
        try {
            String body = "<u:GetSpecificPortMappingEntry xmlns:u=\"" + xmlEscape(gw.serviceType()) + "\">"
                + "<NewRemoteHost></NewRemoteHost>"
                + "<NewExternalPort>" + externalPort + "</NewExternalPort>"
                + "<NewProtocol>" + xmlEscape(protocol) + "</NewProtocol>"
                + "</u:GetSpecificPortMappingEntry>";
            String xml = soapCall(gw, "GetSpecificPortMappingEntry", body);
            Document doc = parseXmlSecure(xml.getBytes(StandardCharsets.UTF_8));
            String client = Optional.ofNullable(firstTagText(doc, "NewInternalClient")).orElse("");
            int iport = Integer.parseInt(Optional.ofNullable(firstTagText(doc, "NewInternalPort")).orElse("0"));
            int lease = Integer.parseInt(Optional.ofNullable(firstTagText(doc, "NewLeaseDuration")).orElse("0"));
            boolean enabled = "1".equals(firstTagText(doc, "NewEnabled")) || "true".equalsIgnoreCase(firstTagText(doc, "NewEnabled"));
            return Optional.of(new MappingCheck(enabled, client, iport, lease));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private String soapCall(GatewayInfo gw, String action, String bodyInnerXml) throws Exception {
        String envelope = "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
            + "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
            + "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">"
            + "<s:Body>" + bodyInnerXml + "</s:Body></s:Envelope>";
        HttpRequest req = HttpRequest.newBuilder(URI.create(gw.controlUrl()))
            .timeout(Duration.ofSeconds(5))
            .header("Content-Type", "text/xml; charset=\"utf-8\"")
            .header("SOAPAction", "\"" + gw.serviceType() + "#" + action + "\"")
            .POST(HttpRequest.BodyPublishers.ofString(envelope, StandardCharsets.UTF_8))
            .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
            return resp.body();
        }
        int errCode = -1;
        String errDesc = "HTTP " + resp.statusCode();
        try {
            Document doc = parseXmlSecure(resp.body().getBytes(StandardCharsets.UTF_8));
            String c = firstTagText(doc, "errorCode");
            String d = firstTagText(doc, "errorDescription");
            if (c != null && !c.isBlank()) errCode = Integer.parseInt(c.trim());
            if (d != null && !d.isBlank()) errDesc = d.trim();
        } catch (Exception ignored) {}
        throw new UpnpSoapException(errCode, action + " 失败（code=" + errCode + "）：" + errDesc);
    }

    public static List<Map<String, Object>> listLocalIpv4Interfaces() {
        List<Map<String, Object>> out = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface nif = ifaces.nextElement();
                if (!nif.isUp() || nif.isLoopback()) continue;
                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address v4 && !v4.isLoopbackAddress()) {
                        out.add(Map.of(
                            "interfaceName", nif.getName(),
                            "displayName", nif.getDisplayName(),
                            "ipAddress", v4.getHostAddress(),
                            "virtual", nif.isVirtual()
                        ));
                    }
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    private List<InetAddress> listCandidateIpv4Addresses() {
        List<InetAddress> addrs = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface nif = ifaces.nextElement();
                if (!nif.isUp() || nif.isLoopback() || !nif.supportsMulticast()) continue;
                Enumeration<InetAddress> inetAddrs = nif.getInetAddresses();
                while (inetAddrs.hasMoreElements()) {
                    InetAddress a = inetAddrs.nextElement();
                    if (a instanceof Inet4Address v4 && !v4.isLoopbackAddress()) {
                        addrs.add(v4);
                    }
                }
            }
        } catch (Exception ignored) {}
        return addrs;
    }

    private String resolveOutboundLocalIp(URI target) {
        try (Socket s = new Socket()) {
            int port = target.getPort() > 0 ? target.getPort() : 80;
            s.connect(new InetSocketAddress(target.getHost(), port), 1500);
            if (s.getLocalAddress() instanceof Inet4Address v4) {
                return v4.getHostAddress();
            }
        } catch (Exception ignored) {}
        List<Map<String, Object>> ifaces = listLocalIpv4Interfaces();
        return ifaces.isEmpty() ? "127.0.0.1" : Objects.toString(ifaces.get(0).get("ipAddress"), "127.0.0.1");
    }

    private Document parseXmlSecure(byte[] bytes) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        f.setFeature("http://xml.org/sax/features/external-general-entities", false);
        f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        f.setXIncludeAware(false);
        f.setExpandEntityReferences(false);
        f.setNamespaceAware(false);
        return f.newDocumentBuilder().parse(new ByteArrayInputStream(bytes));
    }

    private static String extractHeader(String msg, String name) {
        for (String line : msg.split("\\r?\\n")) {
            int idx = line.indexOf(':');
            if (idx > 0 && line.substring(0, idx).trim().equalsIgnoreCase(name)) {
                return line.substring(idx + 1).trim();
            }
        }
        return null;
    }

    private static String firstTagText(Document doc, String tag) {
        NodeList nodes = doc.getElementsByTagName(tag);
        if (nodes.getLength() == 0) return null;
        return nodes.item(0).getTextContent();
    }

    private static String childText(Element parent, String tag) {
        NodeList nodes = parent.getElementsByTagName(tag);
        if (nodes.getLength() == 0) return null;
        return nodes.item(0).getTextContent();
    }

    private static String xmlEscape(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;");
    }

    public static final class UpnpSoapException extends RuntimeException {
        private final int errorCode;
        public UpnpSoapException(int errorCode, String message) {
            super(message);
            this.errorCode = errorCode;
        }
        public int errorCode() { return errorCode; }
    }
}
