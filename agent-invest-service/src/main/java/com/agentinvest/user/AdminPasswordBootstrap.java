package com.agentinvest.user;

import cn.dev33.satoken.secure.BCrypt;
import org.springframework.jdbc.core.simple.JdbcClient;
import java.nio.charset.StandardCharsets;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ApplicationArguments;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
public record AdminPasswordBootstrap(JdbcClient jdbc, Environment environment) implements ApplicationRunner {
    static final String PENDING = "!bootstrap-pending!";

    @Override
    public void run(ApplicationArguments arguments) {
        String password = environment.getProperty("app.bootstrap.admin-password");
        if (password == null || password.isBlank()) return;
        if (password.length() < 12 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("初始化管理员口令至少需要 12 个字符，UTF-8 长度上限为 72 字节");
        }
        jdbc.sql("""
                UPDATE "user" SET password_hash = ?, updated_at = CURRENT_TIMESTAMP
                WHERE username = 'admin' AND role = 'ADMIN' AND password_hash = ?
                """).params(BCrypt.hashpw(password), PENDING).update();
    }
}
