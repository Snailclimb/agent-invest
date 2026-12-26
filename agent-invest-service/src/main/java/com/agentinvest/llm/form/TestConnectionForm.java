package com.agentinvest.llm.form;

import lombok.Data;

/**
 * 测试连接表单
 * 用于验证 LLM 提供商连接可用性
 */
@Data
public class TestConnectionForm {

    /**
     * 已保存配置的 Provider ID。
     * 编辑配置时可据此复用服务端加密保存的 API Key，避免前端回显密钥。
     */
    private String providerId;

    /**
     * API 基础 URL
     */
    private String baseUrl;

    /**
     * 模型名称
     */
    private String modelName;

    /**
     * API Key
     */
    private String apiKey;
}
