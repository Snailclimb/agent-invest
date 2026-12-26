package com.agentinvest.security;

import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Outbound HTTP safety switches.
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "agentinvest.outbound-http")
public class OutboundHttpSecurityProperties {

    /**
     * Enable URL and resolved-address validation for user/config driven outbound HTTP calls.
     */
    private boolean enabled = true;

    /**
     * Allow RFC1918 / unique-local / carrier-grade private networks.
     */
    private boolean allowPrivateNetwork = false;

    /**
     * Allow localhost and loopback addresses.
     */
    private boolean allowLoopback = false;

    /**
     * Allow link-local addresses.
     */
    private boolean allowLinkLocal = false;

    /**
     * Hostnames that bypass host-level checks. Address-level RestClient filtering still follows
     * the network switches above, so allow loopback/private switches for local development hosts.
     */
    private List<String> allowedHosts = new ArrayList<>();

    /**
     * Host suffixes that bypass host-level checks, for example ".corp.example".
     */
    private List<String> allowedHostSuffixes = new ArrayList<>();
}
