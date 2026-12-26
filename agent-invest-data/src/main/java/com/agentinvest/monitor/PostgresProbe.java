package com.agentinvest.monitor;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Component
public class PostgresProbe implements InfrastructureProbe {
    private final DataSource dataSource;

    public PostgresProbe(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override public String id() { return "postgresql"; }
    @Override public String label() { return "PostgreSQL"; }

    @Override
    public ProbeResult check() {
        Map<String, Long> values = new LinkedHashMap<>();
        if (dataSource instanceof HikariDataSource hikari) {
            var pool = hikari.getHikariPoolMXBean();
            if (pool != null) {
                values.put("active", (long) pool.getActiveConnections());
                values.put("idle", (long) pool.getIdleConnections());
                values.put("pending", (long) pool.getThreadsAwaitingConnection());
                values.put("max", (long) hikari.getMaximumPoolSize());
            }
        }
        String phase = "CONNECTION_FAILED";
        long start = System.nanoTime();
        try (var connection = dataSource.getConnection()) {
            values.put("connectionMs", elapsed(start));
            phase = "QUERY_FAILED";
            try (var statement = connection.createStatement()) {
                statement.setQueryTimeout(3);
                long queryStart = System.nanoTime();
                try (var result = statement.executeQuery("SELECT 1")) {
                    if (!result.next() || result.getInt(1) != 1) {
                        return new ProbeResult("DOWN", phase, "连接与只读查询", values);
                    }
                }
                values.put("queryMs", elapsed(queryStart));
                phase = "BUSINESS_READ_FAILED";
                // Fixed query: proves table permission even for an empty table, returns no user data.
                try (var ignored = statement.executeQuery("SELECT id FROM \"user\" LIMIT 1")) {
                    return new ProbeResult("UP", "OK", "连接、SELECT 1 与用户表只读权限；未验证写入", values);
                }
            }
        } catch (SQLException exception) {
            String status = "BUSINESS_READ_FAILED".equals(phase) ? "DEGRADED" : "DOWN";
            return new ProbeResult(status, phase, "应用连接池只读检查；未验证写入", values);
        }
    }

    private static long elapsed(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }
}
