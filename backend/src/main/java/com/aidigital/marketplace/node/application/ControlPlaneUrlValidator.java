package com.aidigital.marketplace.node.application;

import java.net.IDN;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.aidigital.marketplace.node.config.NodeProperties;
import com.aidigital.marketplace.shared.web.ApiException;

/**
 * Blocks node control-plane URLs that resolve to loopback, private, link-local
 * or cloud-metadata targets. Production requires HTTPS.
 */
@Component
public class ControlPlaneUrlValidator {

    private static final Set<String> BLOCKED_HOSTS = Set.of(
            "localhost",
            "localhost.localdomain",
            "metadata",
            "metadata.google.internal",
            "metadata.goog",
            "kubernetes",
            "kubernetes.default",
            "kubernetes.default.svc",
            "kubernetes.default.svc.cluster.local");

    private static final List<String> BLOCKED_HOST_SUFFIXES = List.of(
            ".localhost",
            ".local",
            ".internal",
            ".intranet",
            ".lan",
            ".corp",
            ".home");

    private final NodeProperties properties;
    private final boolean production;
    private final ControlPlaneDnsResolver dnsResolver;

    @Autowired
    public ControlPlaneUrlValidator(
            NodeProperties properties,
            @Value("${app.runtime.production:false}") boolean production) {
        this(properties, production, InetAddress::getAllByName);
    }

    ControlPlaneUrlValidator(NodeProperties properties, boolean production, ControlPlaneDnsResolver dnsResolver) {
        this.properties = properties;
        this.production = production;
        this.dnsResolver = dnsResolver;
    }

    public String normalizeControlPlaneBaseUrl(String raw) {
        URI uri = parse(raw);
        assertSafe(uri);
        return origin(uri);
    }

    public void assertSafeControlPlaneUrl(String raw) {
        assertSafe(parse(raw));
    }

    private URI parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw invalid();
        }
        URI uri;
        try {
            uri = URI.create(raw.trim());
        } catch (IllegalArgumentException ex) {
            throw invalid();
        }
        String scheme = uri.getScheme();
        if (scheme == null
                || (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme))) {
            throw invalid();
        }
        if (uri.getUserInfo() != null && !uri.getUserInfo().isBlank()) {
            throw forbidden("2S-UI 地址不允许包含用户信息");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw invalid();
        }
        if (uri.getHost().indexOf('%') >= 0) {
            throw invalid();
        }
        return uri;
    }

    private void assertSafe(URI uri) {
        boolean httpsOnly = production || properties.isHttpsOnly();
        if (httpsOnly && !"https".equalsIgnoreCase(uri.getScheme())) {
            throw forbidden("生产环境 2S-UI 地址必须使用 HTTPS");
        }
        String host = normalizeHost(uri.getHost());
        if (isBlockedHostname(host)) {
            throw forbidden("2S-UI 地址不允许指向环回、内网或云元数据");
        }
        List<String> allowed = allowedHosts();
        if (!allowed.isEmpty() && !allowed.contains(host)) {
            throw forbidden("2S-UI 地址不在允许的域名列表中");
        }
        InetAddress[] addresses;
        try {
            addresses = dnsResolver.resolve(host);
        } catch (UnknownHostException ex) {
            throw invalid();
        }
        if (addresses == null || addresses.length == 0) {
            throw invalid();
        }
        boolean allowPrivate = properties.isAllowPrivateAddresses() && !production;
        for (InetAddress address : addresses) {
            if (isBlockedAddress(address, allowPrivate)) {
                throw forbidden("2S-UI 地址不允许指向环回、内网或云元数据");
            }
        }
    }

    private static String origin(URI uri) {
        try {
            return URI.create(uri.getScheme().toLowerCase(Locale.ROOT) + "://" + uri.getRawAuthority()).toString();
        } catch (IllegalArgumentException ex) {
            throw invalid();
        }
    }

    private static String normalizeHost(String host) {
        String value = host.trim().toLowerCase(Locale.ROOT);
        while (value.endsWith(".")) {
            value = value.substring(0, value.length() - 1);
        }
        if (value.startsWith("[") && value.endsWith("]")) {
            value = value.substring(1, value.length() - 1);
        }
        try {
            return IDN.toASCII(value, IDN.USE_STD3_ASCII_RULES).toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException ex) {
            throw invalid();
        }
    }

    private static boolean isBlockedHostname(String host) {
        if (BLOCKED_HOSTS.contains(host)) {
            return true;
        }
        for (String suffix : BLOCKED_HOST_SUFFIXES) {
            if (host.endsWith(suffix)) {
                return true;
            }
        }
        return false;
    }

    static boolean isBlockedAddress(InetAddress address, boolean allowPrivate) {
        InetAddress addr = unwrapIpv4Mapped(address);
        if (addr.isAnyLocalAddress() || addr.isLinkLocalAddress() || addr.isMulticastAddress()) {
            return true;
        }
        if (!allowPrivate && (addr.isLoopbackAddress() || addr.isSiteLocalAddress())) {
            return true;
        }
        byte[] bytes = addr.getAddress();
        if (bytes.length == 4) {
            int a = bytes[0] & 0xff;
            int b = bytes[1] & 0xff;
            int c = bytes[2] & 0xff;
            if (a == 0) {
                return true;
            }
            if (a == 100 && b >= 64 && b <= 127) {
                return !allowPrivate;
            }
            if (a == 192 && b == 0 && c == 0) {
                return true;
            }
            if (a == 192 && b == 0 && c == 2) {
                return true;
            }
            if (a == 198 && b == 51 && c == 100) {
                return true;
            }
            if (a == 203 && b == 0 && c == 113) {
                return true;
            }
            if (a == 198 && (b == 18 || b == 19)) {
                return true;
            }
            if (a >= 240) {
                return true;
            }
        }
        if (bytes.length == 16 && (bytes[0] & 0xfe) == 0xfc) {
            return !allowPrivate;
        }
        return false;
    }

    private static InetAddress unwrapIpv4Mapped(InetAddress address) {
        if (address instanceof Inet6Address inet6) {
            byte[] bytes = inet6.getAddress();
            boolean mapped = true;
            for (int i = 0; i < 10; i++) {
                if (bytes[i] != 0) {
                    mapped = false;
                    break;
                }
            }
            if (mapped && bytes[10] == (byte) 0xff && bytes[11] == (byte) 0xff) {
                try {
                    return Inet4Address.getByAddress(new byte[] {bytes[12], bytes[13], bytes[14], bytes[15]});
                } catch (UnknownHostException ignored) {
                    return address;
                }
            }
        }
        return address;
    }

    private List<String> allowedHosts() {
        String raw = properties.getAllowedHosts();
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .map(ControlPlaneUrlValidator::normalizeHost)
                .toList();
    }

    private static ApiException invalid() {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "NODE_BASE_URL_INVALID", "2S-UI 地址无效");
    }

    private static ApiException forbidden(String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "NODE_CONTROL_PLANE_URL_FORBIDDEN", message);
    }
}
