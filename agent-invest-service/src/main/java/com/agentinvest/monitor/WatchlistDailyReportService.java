package com.agentinvest.monitor;

import com.agentinvest.common.monitor.RuntimeObservations;
import com.agentinvest.common.monitor.RuntimeObservations.Signal;
import com.agentinvest.common.monitor.RuntimeObservations.Outcome;

import com.agentinvest.alert.AlertTriggerService;
import com.agentinvest.monitor.mapper.WatchlistDailyReportMapper;
import com.agentinvest.monitor.mapper.WatchlistDailyReportMapper.LatestView;
import com.agentinvest.notification.NotificationDispatchReport;
import com.agentinvest.notification.NotificationDispatcher;
import com.agentinvest.notification.event.NotificationEvent;
import com.agentinvest.user.UserService;
import com.agentinvest.user.entity.User;
import com.agentinvest.watchlist.entity.WatchlistStock;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stock.crawler.model.StockQuote;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Slf4j
@Service
@RequiredArgsConstructor
public class WatchlistDailyReportService {
    private RuntimeObservations observations;
    @org.springframework.beans.factory.annotation.Autowired
    void setObservations(RuntimeObservations observations) { this.observations = observations; }

    private static final String REPORT_LOCK_PREFIX = "monitor:watchlist:daily-report:";
    private static final int BOARD_SIZE = 3;

    private final UserService userService;
    private final WatchlistMonitorSupport monitorSupport;
    private final NotificationDispatcher notificationDispatcher;
    private final AlertTriggerService alertTriggerService;
    private final StringRedisTemplate redisTemplate;
    private final WatchlistDailyReportMapper dailyReportMapper;
    private final ScheduledNotificationPreferenceService preferenceService;

    @Scheduled(scheduler = "batchTaskScheduler",
            cron = "${app.monitor.watchlist-daily-report-cron:"
                    + WatchlistNotificationScheduleProperties.DEFAULT_DAILY_REPORT_CRON + "}",
            zone = "${app.monitor.zone:"
                    + WatchlistNotificationScheduleProperties.DEFAULT_ZONE + "}")
    public void sendDailyReports() {
        var observation = observations == null ? null : observations.start(Signal.DAILY_REPORT);
        Outcome status = Outcome.SUCCESS;
        try {
            LocalDate reportDate = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
            List<User> users = userService.list(new LambdaQueryWrapper<User>()
                    .eq(User::getStatus, "ACTIVE"));
            for (User user : users) {
                try {
                    sendDailyReportForUser(user, reportDate);
                } catch (RuntimeException ex) {
                    status = Outcome.PARTIAL;
                    log.warn("watchlist_daily_report_failed userId={} error={}", user.getId(), ex.getMessage(), ex);
                }
            }

        } catch (RuntimeException error) {
            status = Outcome.FAILED;
            throw error;
        } finally {
            if (observation != null) observation.finish(status);
        }
    }

    private void sendDailyReportForUser(User user, LocalDate reportDate) {
        if (!preferenceService.isEnabled(user.getId(), ScheduledNotificationTask.WATCHLIST_DAILY_REPORT)) {
            log.debug("watchlist_daily_report_skipped_disabled userId={}", user.getId());
            return;
        }

        List<WatchlistStock> stocks = monitorSupport.loadUserWatchlistStocks(user.getId());
        if (stocks.isEmpty()) {
            return;
        }

        List<StockQuote> quotes = monitorSupport.fetchQuotes(stocks);
        if (quotes.isEmpty()) {
            return;
        }

        QuoteBoards boards = rankBoards(quotes);
        Map<String, LatestView> latestViews = loadLatestViews(user.getId(), stocks, boards);
        String summary = buildSummary(reportDate, stocks.size(), quotes, boards, latestViews);
        String title = ScheduledNotificationTask.WATCHLIST_DAILY_REPORT.eventTitle();
        String lockKey = REPORT_LOCK_PREFIX + reportDate + ":" + user.getId();
        Boolean acquired = redisTemplate.opsForValue().setIfAbsent(lockKey, "1", Duration.ofHours(36));
        if (!Boolean.TRUE.equals(acquired)) {
            log.debug("watchlist_daily_report_skipped_duplicate userId={} date={}", user.getId(), reportDate);
            return;
        }

        NotificationDispatchReport deliveryReport = notificationDispatcher.dispatchDetailed(new NotificationEvent(
                user.getId(),
                "watchlist-report-" + reportDate + "-" + user.getId(),
                ScheduledNotificationTask.WATCHLIST_STOCK_CODE,
                ScheduledNotificationTask.WATCHLIST_STOCK_NAME,
                ScheduledNotificationTask.WATCHLIST_DAILY_REPORT.eventStatus(),
                summary,
                title,
                LocalDateTime.now(java.time.ZoneId.of("Asia/Shanghai"))
        ));
        alertTriggerService.recordMonitoringEvent(
                user.getId(),
                ScheduledNotificationTask.WATCHLIST_STOCK_CODE,
                ScheduledNotificationTask.WATCHLIST_STOCK_NAME,
                ScheduledNotificationTask.WATCHLIST_DAILY_REPORT.ruleType(),
                title,
                summary,
                "INFO",
                deliveryReport
        );
        log.info("watchlist_daily_report_sent userId={} stockCount={} quoteCount={}",
                user.getId(), stocks.size(), quotes.size());
    }

    /**
     * 强弱榜各取 3 只，只计算一次，供观点查询和日报输出共用。
     * 两榜都从全体行情稳定排序得到：涨跌幅并列时保持输入顺序，所以弱榜不能直接反转强榜结果；
     * 涨跌幅相同的股票允许同时出现在两榜。
     */
    private QuoteBoards rankBoards(List<StockQuote> quotes) {
        List<StockQuote> strong = quotes.stream()
                .sorted(Comparator.comparing(StockQuote::getChangePercent).reversed())
                .limit(BOARD_SIZE)
                .toList();
        List<StockQuote> weak = quotes.stream()
                .sorted(Comparator.comparing(StockQuote::getChangePercent))
                .limit(BOARD_SIZE)
                .toList();
        return new QuoteBoards(strong, weak);
    }

    private String buildSummary(
            LocalDate reportDate,
            int watchlistCount,
            List<StockQuote> quotes,
            QuoteBoards boards,
            Map<String, LatestView> latestViews) {
        long upCount = quotes.stream().filter(q -> q.getChangePercent().compareTo(BigDecimal.ZERO) > 0).count();
        long downCount = quotes.stream().filter(q -> q.getChangePercent().compareTo(BigDecimal.ZERO) < 0).count();
        BigDecimal avgChange = quotes.stream()
                .map(StockQuote::getChangePercent)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(quotes.size()), 2, java.math.RoundingMode.HALF_UP);

        StringBuilder sb = new StringBuilder();
        sb.append(reportDate).append(" 自选股收盘日报\n");
        sb.append("覆盖 ").append(watchlistCount).append(" 只自选股，成功获取 ").append(quotes.size()).append(" 只行情。\n");
        sb.append("上涨 ").append(upCount).append(" 只，下跌 ").append(downCount)
                .append(" 只，平均涨跌幅 ").append(monitorSupport.formatPercent(avgChange)).append("。\n");

        sb.append("\n表现较强：\n");
        boards.strong().forEach(q -> appendQuoteLine(sb, q, latestViews));

        sb.append("\n表现较弱：\n");
        boards.weak().forEach(q -> appendQuoteLine(sb, q, latestViews));

        return sb.toString();
    }

    private void appendQuoteLine(StringBuilder sb, StockQuote quote, Map<String, LatestView> latestViews) {
        LatestView view = latestViews.get(normalizeCode(quote.getCode()));
        sb.append("- ")
                .append(quote.getName() == null || quote.getName().isBlank() ? quote.getCode() : quote.getName())
                .append("(").append(quote.getCode()).append(")")
                .append("：").append(monitorSupport.formatPercent(quote.getChangePercent()))
                .append("，收盘/现价 ").append(monitorSupport.formatPrice(quote.getPrice()))
                .append(formatLatestView(view))
                .append("\n");
    }

    /**
     * 只为强弱榜上的代码查询观点，且必须与当前用户自选代码有交集，一次最多 6 个代码，交集为空时不查库。
     * 代码统一按 trim + 小写比较，与自选代码的规范化方式一致。
     */
    private Map<String, LatestView> loadLatestViews(Long userId, List<WatchlistStock> stocks, QuoteBoards boards) {
        Set<String> watchlistCodes = stocks.stream()
                .map(WatchlistStock::getStockCode)
                .filter(Objects::nonNull)
                .map(this::normalizeCode)
                .filter(code -> !code.isBlank())
                .collect(Collectors.toSet());
        List<String> boardCodes = Stream.concat(boards.strong().stream(), boards.weak().stream())
                .map(StockQuote::getCode)
                .filter(Objects::nonNull)
                .map(this::normalizeCode)
                .filter(code -> !code.isBlank() && watchlistCodes.contains(code))
                .distinct()
                .toList();
        if (boardCodes.isEmpty()) {
            return Map.of();
        }
        Map<String, LatestView> latestViews = new HashMap<>();
        for (LatestView view : dailyReportMapper.selectLatestViews(userId, boardCodes)) {
            latestViews.putIfAbsent(normalizeCode(view.stockCode()), view);
        }
        return latestViews;
    }

    private String formatLatestView(LatestView view) {
        if (view == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("，最近观点 ").append(stanceLabel(view.stance()));
        if (view.action() != null && !view.action().isBlank()) {
            sb.append("/").append(view.action());
        }
        if (view.verificationStatus() != null) {
            sb.append("，验证 ").append(verificationStatusLabel(view.verificationStatus()));
            if (view.returnPct() != null) {
                sb.append(" ").append(monitorSupport.formatPercent(view.returnPct()));
            }
        }
        return sb.toString();
    }

    private String stanceLabel(String stance) {
        return switch (stance == null ? "" : stance) {
            case "BULLISH" -> "看多";
            case "BEARISH" -> "看空";
            case "NEUTRAL" -> "中性";
            default -> "-";
        };
    }

    private String verificationStatusLabel(String status) {
        return switch (status == null ? "" : status) {
            case "VERIFIED" -> "已验证";
            case "PENDING" -> "待验证";
            case "SKIPPED" -> "数据不足";
            case "FAILED" -> "异常";
            default -> "-";
        };
    }

    private String normalizeCode(String code) {
        return code == null ? "" : code.trim().toLowerCase();
    }

    private record QuoteBoards(List<StockQuote> strong, List<StockQuote> weak) {}
}
