package com.agentinvest.config;

import cn.dev33.satoken.stp.StpLogic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Sa-Token 1.46 / Jackson 3 使用独立登录域，不读取旧版不兼容的会话对象。
 * 升级后所有用户重新登录一次；不删除旧 Redis 数据，不更改 Authorization 传输协议。
 * 不可在滚动部署中同时保留旧登录域的服务实例。
 */
@Configuration
public class AuthSessionVersionConfig {
    @Bean
    public StpLogic stpLogic() {
        return new StpLogic("agentinvest-login-v2");
    }
}
