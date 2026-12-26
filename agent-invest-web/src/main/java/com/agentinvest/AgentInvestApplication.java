package com.agentinvest;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * AgentInvest 应用入口
 */
@SpringBootApplication
@EnableAsync
@EnableScheduling
@MapperScan({
        "com.agentinvest.analysis.mapper",
        "com.agentinvest.analysis.verification.mapper",
        "com.agentinvest.strategy.mapper",
        "com.agentinvest.llm.mapper",
        "com.agentinvest.user.mapper",
        "com.agentinvest.watchlist.mapper",
        "com.agentinvest.market.mapper",
        "com.agentinvest.agent.infrastructure.persistence.mapper",
        "com.agentinvest.research.mapper",
        "com.agentinvest.service.mapper",
        "com.agentinvest.notification.persistence",
        "com.agentinvest.monitor.mapper",
        "com.agentinvest.skill.mapper",
        "com.agentinvest.alert.mapper",
        "com.agentinvest.news.mapper",
        "com.agentinvest.mcp.mapper"
})
public class AgentInvestApplication {

    public static void main(String[] args) {
        // 画像、数据中心和其余东财请求分别限速，同一主机共享时段。可用 -D 分别关闭。
        System.getProperties().putIfAbsent("stockcrawler.eastmoney.separatePush2Throttle", "true");
        System.getProperties().putIfAbsent("stockcrawler.eastmoney.separateDatacenterThrottle", "true");
        SpringApplication.run(AgentInvestApplication.class, args);
    }
}
