package com.agentinvest.research.workbench;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** 注册个股研究工作台配置。 */
@Configuration
@EnableConfigurationProperties(ResearchWorkbenchProperties.class)
public class ResearchWorkbenchConfiguration {}
