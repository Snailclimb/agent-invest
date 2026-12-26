package com.agentinvest.agent.core.model;

import com.agentinvest.agent.util.MarkdownOutputNormalizer;
import com.agentinvest.agent.util.StreamMarkdownNormalizer;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * SSE 推送消息
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class AgentMessage implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 消息类型
     */
    private MessageType type;

    private long sequence;

    /**
     * Agent 角色
     */
    private AgentRole role;

    /**
     * 消息内容
     */
    private String content;

    /** 中断正文，仅随角色失败返回，不代表最终答案。 */
    private String partialOutput;

    /**
     * 推理内容（思考过程）
     */
    private String reasoningContent;

    /**
     * 工具调用信息
     */
    private String toolCalls;

    /**
     * 状态
     */
    private AgentOutput.AgentStatus status;

    /**
     * 响应元数据
     */
    private ResponseMeta responseMeta;

    /**
     * 是否覆盖内容（true 时前端替换而非追加 content，用于最终答案或角色失败说明）
     */
    @Builder.Default
    private boolean contentOverride = false;

    /**
     * 时间戳
     */
    @Builder.Default
    private LocalDateTime timestamp = LocalDateTime.now();

    /**
     * 消息类型
     */
    public enum MessageType {
        AGENT_OUTPUT,       // Agent 输出
        AGENT_STATUS,       // Agent 状态变更
        AGENT_ERROR,        // Agent 错误
        SESSION_CANCELLED,  // 用户取消
        SESSION_COMPLETE,   // 会话完成
        TOOL_CALL           // 工具调用
    }

    /**
     * 响应元数据
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ResponseMeta implements Serializable {
        private String finishReason;
        private Integer inputTokens;
        private Integer outputTokens;
    }

    // ==================== 工厂方法 ====================

    /**
     * 创建 Agent 输出消息（原始内容，不做规范化）
     */
    public static AgentMessage agentOutput(AgentRole role, String content) {
        return AgentMessage.builder()
                .type(MessageType.AGENT_OUTPUT)
                .role(role)
                .content(content)
                .status(AgentOutput.AgentStatus.RUNNING)
                .build();
    }

    /**
     * 创建流式 Agent 输出消息（使用流式规范化器处理增量内容）
     * <p>
     * 适用于 REASONING 事件的流式输出，通过规范化器维护上下文状态，
     * 确保 Markdown 格式在流式传输过程中正确渲染。
     *
     * @param role       Agent 角色
     * @param normalizer 流式规范化器实例（由调用方维护，确保同一 Agent 执行使用同一实例）
     * @param chunk      当前增量片段
     * @return 规范化后的 AgentMessage
     */
    public static AgentMessage streamOutput(AgentRole role, StreamMarkdownNormalizer normalizer, String chunk) {
        String normalized = normalizer != null ? normalizer.normalizeChunk(chunk) : chunk;
        return AgentMessage.builder()
                .type(MessageType.AGENT_OUTPUT)
                .role(role)
                .content(normalized)
                .status(AgentOutput.AgentStatus.RUNNING)
                .build();
    }

    /**
     * 创建最终回答消息（覆盖模式）
     * 前端收到后直接替换 content，而非流式追加，避免中间规划文本干扰最终答案展示
     */
    public static AgentMessage finalAnswer(AgentRole role, String content) {
        return AgentMessage.builder()
                .type(MessageType.AGENT_OUTPUT)
                .role(role)
                .content(MarkdownOutputNormalizer.normalize(content))
                .contentOverride(true)
                .build();
    }

    /**
     * 创建推理内容消息
     */
    public static AgentMessage reasoning(AgentRole role, String reasoning) {
        return AgentMessage.builder()
                .type(MessageType.AGENT_OUTPUT)
                .role(role)
                .reasoningContent(reasoning)
                .build();
    }

    /**
     * 创建工具调用消息
     */
    public static AgentMessage toolCall(AgentRole role, String toolCalls) {
        return AgentMessage.builder()
                .type(MessageType.TOOL_CALL)
                .role(role)
                .toolCalls(toolCalls)
                .build();
    }

    /**
     * 创建状态变更消息
     */
    public static AgentMessage status(AgentRole role, AgentOutput.AgentStatus status) {
        return AgentMessage.builder()
                .type(MessageType.AGENT_STATUS)
                .role(role)
                .status(status)
                .build();
    }

    public static AgentMessage cancelled() {
        return AgentMessage.builder().type(MessageType.SESSION_CANCELLED).build();
    }

    /**
     * 创建完成消息
     */
    public static AgentMessage complete() {
        return AgentMessage.builder()
                .type(MessageType.SESSION_COMPLETE)
                .responseMeta(ResponseMeta.builder().finishReason("stop").build())
                .build();
    }

    /**
     * 创建错误消息
     */
    public static AgentMessage error(AgentRole role, String error) {
        return AgentMessage.builder()
                .type(MessageType.AGENT_ERROR)
                .contentOverride(role != null)
                .role(role)
                .content(error)
                .status(AgentOutput.AgentStatus.FAILED)
                .build();
    }

    /**
     * 创建带状态变更的输出消息
     */
    public static AgentMessage outputWithStatus(AgentRole role, String content, AgentOutput.AgentStatus status) {
        return AgentMessage.builder()
                .type(MessageType.AGENT_OUTPUT)
                .role(role)
                .content(content)
                .status(status)
                .build();
    }
}
