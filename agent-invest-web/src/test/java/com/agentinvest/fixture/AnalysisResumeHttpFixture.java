package com.agentinvest.fixture;

import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.stp.StpUtil;
import com.agentinvest.agent.application.*;
import com.agentinvest.agent.core.model.*;
import com.agentinvest.agent.core.port.MemoryStorePort;
import com.agentinvest.analysis.*;
import com.agentinvest.analysis.entity.AnalysisSessionEntity;
import com.agentinvest.analysis.vo.AnalysisSessionVO;
import com.agentinvest.common.exception.GlobalExceptionHandler;
import com.agentinvest.common.monitor.RuntimeObservations;
import com.agentinvest.common.result.PageResult;
import com.agentinvest.common.result.Result;
import com.agentinvest.config.SaTokenConfig;
import com.agentinvest.config.SseHeartbeatScheduler;
import com.agentinvest.controller.AnalysisController;
import com.agentinvest.market.MarketDataService;
import com.agentinvest.market.access.MarketReadAdmissionService;
import com.agentinvest.mcp.McpToolResolver;
import com.agentinvest.skill.SkillDomainService;
import com.agentinvest.strategy.StrategyDomainService;
import com.agentinvest.watchlist.WatchlistDomainService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.context.annotation.*;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.net.InetAddress;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Local-only HTTP acceptance fixture, never component-scanned by the application.
 * Real MVC/Sa-Token/tickets/session/executor/resume code; controlled agent output,
 * in-memory persistence and admission counter. No provider, user DB or notification calls.
 */
@org.springframework.boot.test.context.TestConfiguration
@EnableWebMvc
@Import({SaTokenConfig.class, GlobalExceptionHandler.class})
public class AnalysisResumeHttpFixture {
    private final Map<String, AnalysisSession> live = new ConcurrentHashMap<>();
    private final Map<String, AnalysisSessionEntity> rows = new ConcurrentHashMap<>();
    private final Map<String, BlockingQueue<AgentMessage>> commands = new ConcurrentHashMap<>();
    private final AtomicInteger admissions = new AtomicInteger();
    private final AtomicInteger executions = new AtomicInteger();

    public static void main(String[] args) {
        SaManager.setConfig(new cn.dev33.satoken.config.SaTokenConfig()
                .setTokenName("Authorization").setIsReadCookie(false));
        SaManager.setSaTokenContext(new cn.dev33.satoken.spring.SaTokenContextForSpringInJakartaServlet());
        SpringApplication app = new SpringApplication(AnalysisResumeHttpFixture.class);
        app.setDefaultProperties(Map.of("spring.config.name", "analysis-resume-fixture"));
        app.run(args);
    }

    @Bean TomcatServletWebServerFactory server() throws Exception {
        var server = new TomcatServletWebServerFactory(18888);
        server.setAddress(InetAddress.getByName("127.0.0.1"));
        return server;
    }
    @Bean DispatcherServlet dispatcherServlet() { return new DispatcherServlet(); }
    @Bean com.agentinvest.agent.application.prompt.PromptTemplateManager prompts() {
        return mock(com.agentinvest.agent.application.prompt.PromptTemplateManager.class);
    }
    @Bean com.agentinvest.agent.core.port.LlmProviderPort models() {
        return mock(com.agentinvest.agent.core.port.LlmProviderPort.class);
    }
    @Bean MeterRegistry metrics() { return new SimpleMeterRegistry(); }
    @Bean RuntimeObservations observations(MeterRegistry metrics) { return new RuntimeObservations(metrics, 15, 1); }
    @Bean SseHeartbeatScheduler heartbeat() { return new SseHeartbeatScheduler(1000); }
    @Bean MarketReadAdmissionService marketAdmission() { return mock(MarketReadAdmissionService.class); }
    @Bean AnalysisTaskExecutor tasks(MeterRegistry metrics) { return new AnalysisTaskExecutor(new AnalysisCapacityProperties(), metrics); }
    @Bean AnalysisTicketService tickets() {
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class, RETURNS_DEEP_STUBS);
        Map<String, String> credentials = new ConcurrentHashMap<>();
        var values = redis.opsForValue();
        doAnswer(call -> { credentials.put(call.getArgument(0), call.getArgument(1)); return null; })
                .when(values).set(anyString(), any(), any(Duration.class));
        when(redis.execute(any(org.springframework.data.redis.core.script.RedisScript.class), anyList(), any()))
                .thenAnswer(call -> credentials.remove(((List<?>) call.getArgument(1)).getFirst(), call.getArgument(2)) ? 1L : 0L);
        return new AnalysisTicketService(redis);
    }
    @Bean AgentOrchestrator orchestrator() {
        var orchestrator = mock(AgentOrchestrator.class);
        when(orchestrator.createSession(any())).thenAnswer(call -> {
            AnalysisContext context = call.getArgument(0);
            var session = new AnalysisSession(context, 32, 100_000, Duration.ofMinutes(10), java.time.Clock.systemUTC());
            live.put(context.getSessionId(), session);
            commands.put(context.getSessionId(), new LinkedBlockingQueue<>());
            return session;
        });
        when(orchestrator.getSession(anyString())).thenAnswer(call -> live.get(call.getArgument(0)));
        doAnswer(call -> {
            AnalysisSession session = call.getArgument(0);
            executions.incrementAndGet();
            long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(3);
            while (System.nanoTime() < deadline) {
                session.getContext().checkExecutionBudget();
                AgentMessage event;
                try {
                    event = commands.get(session.getSessionId()).poll(100, TimeUnit.MILLISECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("fixture interrupted", interrupted);
                }
                if (event == null) continue;
                if (event.getType() == AgentMessage.MessageType.SESSION_COMPLETE) return null;
                session.broadcast(event);
            }
            throw new IllegalStateException("fixture timed out");
        }).when(orchestrator).execute(any());
        return orchestrator;
    }
    @Bean AnalysisSessionDomainService sessions() {
        var sessions = mock(AnalysisSessionDomainService.class);
        doAnswer(call -> {
            AnalysisContext c = call.getArgument(0);
            rows.put(c.getSessionId(), AnalysisSessionEntity.builder().id(c.getSessionId()).userId(c.getUserId())
                    .stockCode(c.getStockCode()).userQuery(c.getUserQuery()).analysisMode("PIPELINE")
                    .sessionStatus("CREATED").createdAt(LocalDateTime.now()).build());
            return null;
        }).when(sessions).createSession(any());
        when(sessions.markRunning(anyString())).thenAnswer(call -> {
            var row = rows.get(call.getArgument(0));
            synchronized (row) {
                if (!"CREATED".equals(row.getSessionStatus())) return false;
                row.setSessionStatus("RUNNING"); return true;
            }
        });
        when(sessions.markCompleted(any())).thenAnswer(call -> {
            AnalysisContext c = call.getArgument(0);
            var row = rows.get(c.getSessionId());
            row.setOutputs(Map.of("agentOutputs", Map.of("PORTFOLIO_MANAGER",
                    Map.of("status", "COMPLETED", "fullOutput", "固定最终结论"))));
            row.setSessionStatus("COMPLETED"); return true;
        });
        when(sessions.markCancelled(any())).thenAnswer(call -> {
            AnalysisContext c = call.getArgument(0);
            var row = rows.get(c.getSessionId());
            synchronized (row) {
                if (!Set.of("CREATED", "RUNNING").contains(row.getSessionStatus())) return false;
                row.setOutputs(Map.of("agentOutputs", c.getAgentOutputs()));
                row.setSessionStatus("CANCELLED");
                return true;
            }
        });
        when(sessions.getBySessionIdAndUser(anyString(), anyLong())).thenAnswer(call -> {
            var row = rows.get(call.getArgument(0));
            return row != null && row.getUserId().equals(call.getArgument(1)) ? row : null;
        });
        when(sessions.queryHistory(anyLong(), anyInt(), anyInt(), nullable(String.class), nullable(String.class), any(), any()))
                .thenAnswer(call -> {
                    Long user = call.getArgument(0); String stock = call.getArgument(3);
                    var list = rows.values().stream().filter(row -> row.getUserId().equals(user)
                            && (stock == null || stock.equals(row.getStockCode())))
                            .sorted(Comparator.comparing(AnalysisSessionEntity::getCreatedAt).reversed()).limit(1)
                            .map(row -> AnalysisSessionVO.builder().id(row.getId()).sessionStatus(row.getSessionStatus())
                                    .stockCode(row.getStockCode()).userQuery(row.getUserQuery()).analysisMode("PIPELINE")
                                    .outputs(row.getOutputs()).build()).toList();
                    return PageResult.of(1, 1, list.size(), list);
                });
        return sessions;
    }
    @Bean AnalysisResumeService resume(AgentOrchestrator orchestrator, AnalysisSessionDomainService sessions, AnalysisTicketService tickets) {
        return new AnalysisResumeService(orchestrator, sessions, tickets);
    }
    @Bean AnalysisExecutionService execution(AgentOrchestrator orchestrator, AnalysisSessionDomainService sessions,
            AnalysisTaskExecutor tasks, MeterRegistry metrics) {
        return new AnalysisExecutionService(orchestrator, sessions, mock(ExecutionEventPublisher.class),
                mock(MemoryStorePort.class), mock(McpToolResolver.class), tasks, new AnalysisBudgetProperties(), metrics);
    }
    @Bean AnalysisController analysis(AgentOrchestrator orchestrator, AnalysisSessionDomainService sessions,
            AnalysisExecutionService execution, AnalysisTicketService tickets, AnalysisResumeService resume) {
        var admission = mock(AnalysisAdmissionService.class);
        doAnswer(call -> { admissions.incrementAndGet(); return null; }).when(admission).admit(anyLong());
        var initiation = new AnalysisInitiationService(orchestrator, sessions, mock(StrategyDomainService.class),
                mock(MarketDataService.class), mock(WatchlistDomainService.class), admission, tickets);
        return new AnalysisController(orchestrator, sessions, execution, mock(AnalysisReportService.class),
                mock(AnalysisEvidenceQueryService.class), mock(SkillDomainService.class), initiation, tickets, resume);
    }

    record FixtureEvent(AgentMessage.MessageType type, AgentRole role, String content) {}

    @RestController
    class Controls {
        @PostMapping("/fixture/login") Result<Map<String, Object>> login(@RequestParam(defaultValue = "42") long user) {
            StpUtil.login(user);
            return Result.success(Map.of("token", StpUtil.getTokenValue(), "userId", user));
        }
        @GetMapping("/fixture/stats") Map<String, Object> stats() {
            return Map.of("admissions", admissions.get(), "executions", executions.get(),
                    "subscribers", live.values().stream().mapToInt(s -> s.getSubscribers().size()).sum());
        }
        @PostMapping("/fixture/{sessionId}/event") void event(@PathVariable String sessionId, @RequestBody FixtureEvent event) {
            commands.get(sessionId).add(AgentMessage.builder().type(event.type()).role(event.role()).content(event.content()).build());
        }
        @GetMapping("/fixture/latest") String latest() {
            return rows.values().stream().max(Comparator.comparing(AnalysisSessionEntity::getCreatedAt))
                    .map(AnalysisSessionEntity::getId).orElse("");
        }
    }
}
