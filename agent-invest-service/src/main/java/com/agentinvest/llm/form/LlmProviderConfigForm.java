package com.agentinvest.llm.form;

import lombok.Data;

import java.math.BigDecimal;

/**
 * LLM 提供商配置表单
 * 用于接收前端创建/更新请求
 * 
 * <p><b>安全注意事项：</b></p>
 * <ul>
 *   <li>API Key 以明文形式传输，必须确保请求通过 HTTPS 加密传输</li>
 *   <li>服务端在保存前会对 API Key 进行加密处理</li>
 *   <li>日志中禁止记录完整的 API Key</li>
 * </ul>
 */
@Data
public class LlmProviderConfigForm {

    /**
     * 提供商名称
     */
    private String providerName;

    /**
     * 模型名称
     */
    private String modelName;

    /**
     * API Key（明文传输，保存时加密）
     * 
     * <p><b>安全警告：</b> 该字段包含敏感信息，传输必须使用 HTTPS</p>
     */
    private String apiKey;

    /**
     * API 基础 URL
     */
    private String baseUrl;

    /**
     * 温度参数（0-2）
     */
    private BigDecimal temperature;

    /**
     * 最大 Token 数
     */
    private Integer maxTokens;

    /**
     * 是否启用
     */
    private Boolean activeFlag;

    /**
     * 排序顺序
     */
    private Integer sortOrder;
}
