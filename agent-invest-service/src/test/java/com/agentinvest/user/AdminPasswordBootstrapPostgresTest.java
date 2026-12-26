package com.agentinvest.user;

import cn.dev33.satoken.secure.BCrypt;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.env.MockEnvironment;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class AdminPasswordBootstrapPostgresTest {
    @Container
    static final GenericContainer<?> POSTGRES = new GenericContainer<>(DockerImageName.parse("postgres:16-alpine"))
            .withEnv("POSTGRES_PASSWORD", "fixture").withExposedPorts(5432)
            .waitingFor(org.testcontainers.containers.wait.strategy.Wait.forLogMessage(".*database system is ready to accept connections.*\\n", 2));

    @Test
    void migrationAndBootstrapAreSafeToRepeatAndPreserveChangedCredentials() {
        var db = new DriverManagerDataSource("jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(5432) + "/postgres", "postgres", "fixture");
        var root = java.nio.file.Path.of("").toAbsolutePath();
        while (!java.nio.file.Files.isDirectory(root.resolve("agent-invest-web"))) root = root.getParent();
        var migrations = root.resolve("agent-invest-web/src/main/resources/db/migration");
        new ResourceDatabasePopulator(new FileSystemResource(migrations.resolve("V1__init_schema.sql"))).execute(db);
        var upgrade = new ResourceDatabasePopulator(new FileSystemResource(migrations.resolve("V33__retire_seed_admin_password.sql")));
        var jdbc = JdbcClient.create(db);
        String query = "SELECT password_hash FROM \"user\" WHERE username='admin'";
        upgrade.execute(db);
        var env = new MockEnvironment();
        var bootstrap = new AdminPasswordBootstrap(jdbc, env);
        bootstrap.run(null);
        assertThat(jdbc.sql(query).query(String.class).single()).isEqualTo(AdminPasswordBootstrap.PENDING);

        String password = java.util.UUID.randomUUID().toString();
        env.setProperty("app.bootstrap.admin-password", password);
        bootstrap.run(null);
        String assigned = jdbc.sql(query).query(String.class).single();
        assertThat(BCrypt.checkpw(password, assigned)).isTrue();
        env.setProperty("app.bootstrap.admin-password", java.util.UUID.randomUUID().toString());
        upgrade.execute(db);
        bootstrap.run(null);
        assertThat(jdbc.sql(query).query(String.class).single()).isEqualTo(assigned);
    }
}
