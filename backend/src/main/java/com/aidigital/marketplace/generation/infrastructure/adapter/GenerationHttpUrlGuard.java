package com.aidigital.marketplace.generation.infrastructure.adapter;

import java.net.IDN;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.aidigital.marketplace.generation.config.GenerationProperties;
import com.aidigital.marketplace.shared.web.ApiException;
import com.aidigital.marketplace.shared.storage.PublicUploadStorage;

@Component
public class GenerationHttpUrlGuard {

    private static final Set<String> BLOCKED_HOSTS = Set.of(
            "localhost",
            "localhost.localdomain",
            "metadata",
            "metadata.google.internal",
            "metadata.goog");

    private final GenerationProperties properties;
    private final HostResolver resolver;

    @Autowired
    public GenerationHttpUrlGuard(GenerationProperties properties) {
        this(properties, InetAddress::getAllByName);
    }

    GenerationHttpUrlGuard(GenerationProperties properties, HostResolver resolver) {
        this.properties = properties;
        this.resolver = resolver;
    }

    public URI requireSafeHttpUrl(String raw) {
        return pin(raw).uri();
    }

    /**
     * Resolves the host once. Callers must connect only to the returned addresses
     * and keep the original host for the Host header and TLS SNI.
     */
    PinnedDestination pin(String raw) {
        if (raw == null || raw.isBlank()) {
            throw invalid("URL 为空");
        }
        URI uri;
        try {
            uri = URI.create(raw.trim());
        } catch (IllegalArgumentException ex) {
            throw invalid("URL 无效");
        }
        String scheme = uri.getScheme();
        if (scheme == null || (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme))) {
            throw invalid("只允许 http/https URL");
        }
        if (uri.getUserInfo() != null && !uri.getUserInfo().isBlank()) {
            throw forbidden("URL 不允许包含用户信息");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw invalid("URL 缺少主机");
        }
        if (properties.isHttpsOnly() && !"https".equalsIgnoreCase(scheme)) {
            throw forbidden("当前配置要求 HTTPS");
        }
        String host = normalizeHost(uri.getHost());
        boolean allowPrivate = properties.isAllowPrivateAddresses();
        if (!allowPrivate && BLOCKED_HOSTS.contains(host)) {
            throw forbidden("不允许指向环回、内网或云元数据");
        }
        InetAddress[] addresses;
        try {
            addresses = resolver.resolve(host);
        } catch (UnknownHostException ex) {
            throw invalid("无法解析主机");
        }
        if (addresses == null || addresses.length == 0) {
            throw invalid("无法解析主机");
        }
        if (addresses.length > 16) {
            throw invalid("主机地址过多");
        }
        List<InetAddress> pinned = new ArrayList<>();
        for (InetAddress address : addresses) {
            if (address == null || isBlockedAddress(address, allowPrivate)) {
                throw forbidden("不允许指向环回、内网或云元数据");
            }
            pinned.add(address);
        }
        int port = uri.getPort() >= 0 ? uri.getPort() : defaultPort(scheme);
        return new PinnedDestination(uri, host, port, List.copyOf(pinned));
    }

    public boolean isSafeAssetUrl(String raw) {
        if (PublicUploadStorage.isPublicUploadUrl(raw)) {
            return true;
        }
        try {
            requireSafeHttpUrl(raw);
            return raw.length() <= 1024;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private static int defaultPort(String scheme) {
        return "https".equalsIgnoreCase(scheme) ? 443 : 80;
    }

    private static String normalizeHost(String host) {
        String value = host.trim().toLowerCase(Locale.ROOT);
        while (value.endsWith(".")) {
            value = value.substring(0, value.length() - 1);
        }
        if (value.startsWith("[") && value.endsWith("]")) {
            value = value.substring(1, value.length() - 1);
        }
        return IDN.toASCII(value, IDN.USE_STD3_ASCII_RULES).toLowerCase(Locale.ROOT);
    }

    static boolean isBlockedAddress(InetAddress address, boolean allowPrivate) {
        InetAddress addr = unwrapIpv4Mapped(address);
        if (allowPrivate) {
            return false;
        }
        if (addr.isAnyLocalAddress() || addr.isLinkLocalAddress() || addr.isMulticastAddress()) {
            return true;
        }
        if (addr.isLoopbackAddress() || addr.isSiteLocalAddress()) {
            return true;
        }
        byte[] bytes = addr.getAddress();
        if (bytes.length == 4) {
            int a = bytes[0] & 0xff;
            int b = bytes[1] & 0xff;
            int c = bytes[2] & 0xff;
            if (a == 0 || a == 10 || a == 127 || (a == 169 && b == 254)
                    || (a == 172 && b >= 16 && b <= 31) || (a == 192 && b == 168)
                    || (a == 100 && b >= 64 && b <= 127) || (a == 192 && b == 0 && c == 0)
                    || (a == 192 && b == 0 && c == 2) || (a == 198 && b == 51 && c == 100)
                    || (a == 203 && b == 0 && c == 113) || (a == 198 && (b == 18 || b == 19))
                    || a >= 224) {
                return true;
            }
        }
        return bytes.length == 16 && (bytes[0] & 0xfe) == 0xfc;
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

    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_URL_INVALID", message);
    }

    private static ApiException forbidden(String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "GENERATION_URL_FORBIDDEN", message);
    }

    @FunctionalInterface
    interface HostResolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    record PinnedDestination(URI uri, String host, int port, List<InetAddress> addresses) {}
}
