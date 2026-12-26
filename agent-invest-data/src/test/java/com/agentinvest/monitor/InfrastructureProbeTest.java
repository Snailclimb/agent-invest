package com.agentinvest.monitor;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class InfrastructureProbeTest {
    @Test
    void databaseBusinessReadFailureIsDegradedAndConnectionClosed() throws Exception {
        var source = mock(DataSource.class); var connection = mock(Connection.class);
        var statement = mock(Statement.class); var result = mock(ResultSet.class);
        when(source.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.executeQuery("SELECT 1")).thenReturn(result);
        when(result.next()).thenReturn(true); when(result.getInt(1)).thenReturn(1);
        when(statement.executeQuery("SELECT id FROM \"user\" LIMIT 1")).thenThrow(new SQLException("secret url"));
        var snapshot = new PostgresProbe(source).check();
        assertEquals("DEGRADED", snapshot.status()); assertEquals("BUSINESS_READ_FAILED", snapshot.code());
        assertFalse(snapshot.toString().contains("secret"));
        verify(connection).close(); verify(statement).setQueryTimeout(3);
    }
    @Test
    void redisOnlyPingsAndCloses() {
        var factory = mock(RedisConnectionFactory.class); var connection = mock(RedisConnection.class);
        when(factory.getConnection()).thenReturn(connection); when(connection.ping()).thenReturn("PONG");
        assertEquals("UP", new RedisProbe(factory).check().status());
        verify(connection).ping(); verify(connection).close(); verifyNoMoreInteractions(connection);
        when(factory.getConnection()).thenThrow(new IllegalStateException("redis-password"));
        assertEquals("PING_FAILED", new RedisProbe(factory).check().code());
    }
}
