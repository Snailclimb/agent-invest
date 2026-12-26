package com.agentinvest.security;

import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import java.net.IDN;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.http.client.InetAddressFilter;
import org.springframework.stereotype.Component;

/**
 * Validates outbound HTTP targets before they are used by LLM, MCP and news clients.
 */
@Component
@RequiredArgsConstructor
public class OutboundUrlValidator {

    private static final String HTTP = "http";
    private static final String HTTPS = "https";

    private final OutboundHttpSecurityProperties properties;

    public URI validateHttpUrl(String rawUrl, String usage) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, usage + " URL 不能为空");
        }
        URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (IllegalArgumentException ex) {
            throw forbidden(usage, "URL 格式非法");
        }
        return validateHttpUri(uri, usage);
    }

    public URI validateHttpUri(URI uri, String usage) {
        if (uri == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, usage + " URL 不能为空");
        }
        String scheme = uri.getScheme();
        if (!HTTP.equalsIgnoreCase(scheme) && !HTTPS.equalsIgnoreCase(scheme)) {
            throw forbidden(usage, "仅允许 http/https 协议");
        }
        String host = normalizeHost(uri.getHost());
        if (host == null || host.isBlank()) {
            throw forbidden(usage, "URL host 不能为空");
        }
        if (!properties.isEnabled() || isHostExplicitlyAllowed(host)) {
            return uri;
        }

        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException ex) {
            throw forbidden(usage, "host 无法解析: " + host);
        }
        if (addresses.length == 0) {
            throw forbidden(usage, "host 未解析到地址: " + host);
        }
        for (InetAddress address : addresses) {
            if (!isAddressAllowed(address)) {
                throw forbidden(usage, "目标地址不允许访问: " + address.getHostAddress());
            }
        }
        return uri;
    }

    public InetAddressFilter asInetAddressFilter() {
        if (!properties.isEnabled()) {
            return InetAddressFilter.all();
        }
        return InetAddressFilter.adapt(this::isAddressAllowed);
    }

    public boolean isAddressAllowed(InetAddress address) {
        if (address == null) {
            return false;
        }
        if (address.isAnyLocalAddress() || address.isMulticastAddress()) {
            return false;
        }
        if (address.isLoopbackAddress()) {
            return properties.isAllowLoopback();
        }
        if (address.isLinkLocalAddress()) {
            return properties.isAllowLinkLocal();
        }
        if (address.isSiteLocalAddress() || isIpv6UniqueLocal(address)) {
            return properties.isAllowPrivateNetwork();
        }
        return true;
    }

    private boolean isHostExplicitlyAllowed(String host) {
        String normalized = normalizeHost(host);
        if (normalized == null) {
            return false;
        }
        for (String allowedHost : safeList(properties.getAllowedHosts())) {
            if (normalized.equals(normalizeHost(allowedHost))) {
                return true;
            }
        }
        for (String suffix : safeList(properties.getAllowedHostSuffixes())) {
            String normalizedSuffix = normalizeHost(suffix);
            if (isAllowedHostSuffix(normalized, normalizedSuffix)) {
                return true;
            }
        }
        return false;
    }

    private boolean isAllowedHostSuffix(String normalizedHost, String normalizedSuffix) {
        if (normalizedSuffix == null) {
            return false;
        }
        String suffix = normalizedSuffix.startsWith(".")
                ? normalizedSuffix.substring(1)
                : normalizedSuffix;
        return normalizedHost.equals(suffix) || normalizedHost.endsWith("." + suffix);
    }

    private List<String> safeList(List<String> values) {
        return values != null ? values : List.of();
    }

    private String normalizeHost(String rawHost) {
        if (rawHost == null || rawHost.isBlank()) {
            return null;
        }
        String host = rawHost.trim();
        if (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        boolean suffix = host.startsWith(".");
        String value = suffix ? host.substring(1) : host;
        if (value.isBlank()) {
            return null;
        }
        if (value.indexOf(':') >= 0) {
            return value.toLowerCase(Locale.ROOT);
        }
        String normalized = IDN.toASCII(value).toLowerCase(Locale.ROOT);
        return suffix ? "." + normalized : normalized;
    }

    private boolean isIpv6UniqueLocal(InetAddress address) {
        byte[] bytes = address.getAddress();
        return bytes.length == 16 && (bytes[0] & 0xfe) == 0xfc;
    }

    private BusinessException forbidden(String usage, String reason) {
        return new BusinessException(ResultCode.OUTBOUND_URL_FORBIDDEN, usage + " 被出站安全策略阻断：" + reason);
    }
}
