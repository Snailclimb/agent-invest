package com.agentinvest.monitor;

import java.util.Map;

/** Read-only probe. Messages are fixed descriptions; never return driver exceptions or URLs. */
public interface InfrastructureProbe {
    String id();
    String label();
    ProbeResult check();

    record ProbeResult(String status, String code, String scope, Map<String, Long> measurements) {
        public ProbeResult {
            measurements = Map.copyOf(measurements);
        }
    }
}
