package com.agentinvest.news;

import com.agentinvest.agent.core.port.LlmProviderPort.RoutedInvocation;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.LlmInvocationTrace;
import com.agentinvest.agent.core.port.LlmUsageRecorderPort;
import com.agentinvest.agent.core.port.LlmUsageRecorderPort.RequestInvocationRecordCommand;
import com.agentinvest.agent.core.port.LlmUsageRecorderPort.TokenUsage;
import com.agentinvest.agent.infrastructure.agentscope.AgentScopeUsageMapper;
import com.agentinvest.analysis.AnalysisAdmissionService;
import com.agentinvest.agent.core.port.LlmProviderPort;
import com.agentinvest.agent.util.AgentConstants;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import io.micrometer.core.instrument.MeterRegistry;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 快讯 AI 分析服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MarketNewsAnalysisService {

    private final LlmProviderPort llmProviderPort;
    private final AnalysisAdmissionService admissionService;
    private final LlmUsageRecorderPort usageRecorder;
    private final MeterRegistry meterRegistry;

    @Value("${app.analysis.news-timeout:180s}")
    private Duration newsTimeout = Duration.ofSeconds(AgentConstants.LLM_STREAM_TIMEOUT_SECONDS);

    public String analyze(Long userId, String title, String content) {
        String safeTitle = title == null ? "" : title.trim();
        String safeContent = content == null ? "" : content.trim();
        if (safeTitle.isBlank()) {
            return "缺少快讯标题，无法分析。";
        }
        if (!llmProviderPort.hasAvailableModel()) {
            return llmProviderPort.setupUserHint();
        }
        admissionService.admit(userId);
        String systemPrompt = """
                你是一名A股盘中快讯分析师。
                请基于输入快讯给出可执行、精炼的研判结论，禁止空泛描述。
                输出必须为中文，并严格遵循以下格式：
                1) 事件解读：一句话
                2) 影响方向：利多/利空/中性 + 1句理由
                3) 影响范围：行业/板块/个股（最多3项）
                4) 交易关注点：最多3条短句
                全文控制在180字以内。
                """;
        String userPrompt = """
                快讯标题：%s
                快讯内容：%s
                """.formatted(safeTitle, safeContent);
        String requestId = UUID.randomUUID().toString();
        try {
            RoutedInvocation inv = llmProviderPort.resolveRoutedInvocation(null, AgentRole.RESEARCHER);
            List<Msg> messages = List.of(
                    Msg.builder().role(MsgRole.SYSTEM).textContent(systemPrompt).build(),
                    Msg.builder().role(MsgRole.USER).textContent(userPrompt).build()
            );
            return invoke(userId, requestId, inv, messages, systemPrompt + "\n" + userPrompt);
        } catch (RuntimeException ex) {
            log.warn("market_news_ai_analyze_failed requestId={} errorType={}",
                    requestId, ex.getClass().getSimpleName());
            return "AI 解读暂不可用，请稍后重试。";
        }
    }

    private String invoke(Long userId, String requestId, RoutedInvocation inv,
                          List<Msg> messages, String inputText) {
        LlmInvocationTrace trace = new LlmInvocationTrace();
        long startedAt = System.nanoTime();
        StringBuffer result = new StringBuffer();
        AtomicReference<TokenUsage> usage = new AtomicReference<>();
        String status = "FAILED";
        String errorType = null;
        try {
            // 路由模型已含韧性装饰器；额外包同步重试会绕过首个响应后禁止重试的保护。
            Flux.defer(() -> inv.model().stream(messages, null, null))
                    .doOnNext(resp -> {
                        if (resp.getUsage() != null) {
                            usage.set(AgentScopeUsageMapper.toTokenUsage(resp.getUsage()));
                        }
                        resp.getContent().forEach(block -> {
                            if (block instanceof TextBlock tb && tb.getText() != null) {
                                result.append(tb.getText());
                            }
                        });
                    })
                    .contextWrite(context -> context.put(LlmInvocationTrace.class, trace))
                    // 整个逻辑调用的等待上限，持续输出也不能无限延长请求。
                    .blockLast(newsTimeout);
            String text = result.toString().trim();
            status = text.isEmpty() ? "EMPTY" : "COMPLETED";
            return text.isEmpty() ? "暂无可用解读结果。" : text;
        } catch (RuntimeException ex) {
            errorType = ex.getClass().getSimpleName();
            throw ex;
        } finally {
            RequestInvocationRecordCommand command = new RequestInvocationRecordCommand(
                    userId, requestId, trace.callId(), trace.attempts(), trace.failedAttempts(),
                    inv.providerId(), inv.modelName(), inputText, result.toString(),
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt), status, errorType,
                    usage.get(), inv.fallbackUsed());
            recordUsage(command);
        }
    }

    private void recordUsage(RequestInvocationRecordCommand command) {
        try {
            usageRecorder.recordRequestInvocation(command);
        } catch (RuntimeException ex) {
            // 记账存储故障不能变成另一次模型请求，也不能覆盖已经得到的解读结果。
            log.warn("market_news_usage_record_failed requestId={} callId={} errorType={}",
                    command.requestId(), command.callId(), ex.getClass().getSimpleName());
            meterRegistry.counter("agentinvest.llm.usage_record_failures", "request_kind", "MARKET_NEWS").increment();
        }
    }
}
