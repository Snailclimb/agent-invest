package com.agentinvest.monitor;

import com.agentinvest.common.monitor.RuntimeObservations;
import com.agentinvest.common.monitor.RuntimeObservations.Signal;
import com.agentinvest.common.monitor.RuntimeObservations.Outcome;

import com.agentinvest.alert.AlertTriggerService;
import com.agentinvest.market.MarketDataService;
import com.agentinvest.market.calendar.TradingCalendarCacheService;
import com.agentinvest.notification.NotificationDispatchReport;
import com.agentinvest.notification.NotificationDispatcher;
import com.agentinvest.notification.event.NotificationEvent;
import com.agentinvest.user.UserService;
import com.agentinvest.user.entity.User;
import com.agentinvest.watchlist.entity.WatchlistStock;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stock.crawler.model.KLineData;
import com.stock.crawler.model.TradingDayStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class WatchlistPreOpenRiskScanService {
    private RuntimeObservations observations;
    @org.springframework.beans.factory.annotation.Autowired
    void setObservations(RuntimeObservations observations) { this.observations = observations; }

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final String SCAN_LOCK_PREFIX = "monitor:watchlist:pre-open-risk:";
    private static final int MIN_KLINE_ROWS = 20;
    private static final BigDecimal ZERO = BigDecimal.ZERO;
    /** 配置为 - 即关闭补跑（Spring 约定的 CRON_DISABLED）。 */
    private static final String DEFAULT_RETRY_CRON = "0 10,20 9 * * MON-FRI";
    private static final LocalTime RETRY_FIRST_WINDOW_START = LocalTime.of(9, 10);
    private static final LocalTime RETRY_SECOND_WINDOW_START = LocalTime.of(9, 20);
    private static final LocalTime RETRY_DEADLINE = LocalTime.of(9, 30);
    private static final int RETRY_LAST_WINDOW = 2;

    private final UserService userService;
    private final WatchlistMonitorSupport monitorSupport;
    private final MarketDataService marketDataService;
    private final NotificationDispatcher notificationDispatcher;
    private final AlertTriggerService alertTriggerService;
    private final StringRedisTemplate redisTemplate;
    private final ScheduledNotificationPreferenceService preferenceService;
    private final Clock clock;
    private final TradingCalendarCacheService tradingCalendarCacheService;
    private final WatchlistPreOpenRiskRetryQueue retryQueue;

    @Scheduled(scheduler = "batchTaskScheduler",
            cron = "${app.monitor.watchlist-pre-open-risk-cron:"
                    + WatchlistNotificationScheduleProperties.DEFAULT_RISK_SCAN_CRON + "}",
            zone = "${app.monitor.zone:"
                    + WatchlistNotificationScheduleProperties.DEFAULT_ZONE + "}")
    public void scanPreOpenRisks() {
        var observation = observations == null ? null : observations.start(Signal.PREOPEN);
        Outcome status = Outcome.SUCCESS;
        try {
            LocalDate scanDate = now().toLocalDate();
            List<User> users = userService.list(new LambdaQueryWrapper<User>()
                    .eq(User::getStatus, "ACTIVE"));
            for (User user : users) {
                try {
                    if (scanPreOpenRisksForUser(user, scanDate) > 0) {
                        status = Outcome.PARTIAL;
                    }
                } catch (RuntimeException ex) {
                    status = Outcome.PARTIAL;
                    log.warn("watchlist_pre_open_risk_scan_failed userId={} error={}",
                            user.getId(), ex.getMessage(), ex);
                }
            }

        } catch (RuntimeException | Error error) {
            status = Outcome.FAILED;
            throw error;
        } finally {
            if (observation != null) observation.finish(status);
        }
    }

    /**
     * 补跑主任务里全股未分析的用户。不在补跑时段、非交易日或没有待补用户都属于空轮：
     * 不记观测，避免覆盖主任务留下的 PREOPEN 结果。处理过程中到了 09:30 即停止后续用户。
     */
    @Scheduled(scheduler = "batchTaskScheduler",
            cron = "${app.monitor.watchlist-pre-open-risk-retry-cron:" + DEFAULT_RETRY_CRON + "}",
            zone = "Asia/Shanghai")
    public void retryPreOpenRisks() {
        LocalDateTime now = now();
        int window = retryWindow(now);
        if (window == 0) {
            return;
        }
        LocalDate scanDate = now.toLocalDate();
        // 只有日历确认的交易日才补，UNKNOWN / CLOSED 跳过
        if (tradingCalendarCacheService.resolveLocal(scanDate).status() != TradingDayStatus.OPEN) {
            return;
        }
        Set<String> pendingUserIds = retryQueue.pendingUserIds(scanDate);
        if (pendingUserIds.isEmpty()) {
            return;
        }

        RuntimeObservations.Ticket observation = null;
        Outcome status = Outcome.SUCCESS;
        try {
            for (String pendingUserId : pendingUserIds) {
                // 逐个用户前再校验一次：跨日或已到 09:30 就停止后续用户
                LocalDateTime checkTime = now();
                if (!beforeRetryDeadline(scanDate, checkTime)) {
                    log.warn("watchlist_pre_open_risk_retry_stopped_deadline date={} time={}", scanDate, checkTime);
                    status = Outcome.PARTIAL;
                    break;
                }
                // 名额已被其他节点占用：由占用的节点负责处理和上报
                if (!retryQueue.tryAcquireSlot(pendingUserId, scanDate, window)) {
                    log.debug("watchlist_pre_open_risk_retry_skipped_slot userId={} window={}",
                            pendingUserId, window);
                    continue;
                }
                // 本节点确实处理了用户才开始记观测，名额全被占用时这一轮等同空轮。
                if (observation == null) {
                    observation = observations == null ? null : observations.start(Signal.PREOPEN);
                }
                try {
                    if (retryPreOpenRisksForUser(
                            Long.valueOf(pendingUserId), scanDate, window == RETRY_LAST_WINDOW)) {
                        status = Outcome.PARTIAL;
                    }
                } catch (RuntimeException ex) {
                    status = Outcome.PARTIAL;
                    log.warn("watchlist_pre_open_risk_retry_failed userId={} error={}",
                            pendingUserId, ex.getMessage(), ex);
                }
            }

        } catch (RuntimeException | Error error) {
            status = Outcome.FAILED;
            throw error;
        } finally {
            if (observation != null) observation.finish(status);
        }
    }

    /**
     * @return 未分析的股票数，大于 0 表示本次只覆盖了该用户的部分自选股
     */
    private int scanPreOpenRisksForUser(User user, LocalDate scanDate) {
        if (!preferenceService.isEnabled(user.getId(), ScheduledNotificationTask.WATCHLIST_RISK_SCAN)) {
            log.debug("watchlist_pre_open_risk_scan_skipped_disabled userId={}", user.getId());
            return 0;
        }

        List<WatchlistStock> stocks = monitorSupport.loadUserWatchlistStocks(user.getId());
        if (stocks.isEmpty()) {
            return 0;
        }

        List<RiskSignal> analyzed = analyzeStocks(user, stocks);
        int unanalyzedCount = stocks.size() - analyzed.size();
        if (analyzed.isEmpty()) {
            // 全部未分析：不申请锁、不通知、不记事件，登记到当日待补集合后等 09:10 / 09:20 补跑。
            retryQueue.enqueue(String.valueOf(user.getId()), scanDate, pendingTtl(scanDate));
            log.warn("watchlist_pre_open_risk_scan_skipped_unanalyzed userId={} stockCount={}",
                    user.getId(), stocks.size());
            return unanalyzedCount;
        }
        // 部分成功或零风险都照常发送，不进入待补集合。
        sendRiskScan(user, scanDate, stocks, analyzed, ScanTrigger.MAIN);
        return unanalyzedCount;
    }

    /**
     * @return true 表示补跑后该用户仍有未分析股票，本轮观测只能记 PARTIAL
     */
    private boolean retryPreOpenRisksForUser(Long userId, LocalDate scanDate, boolean lastRound) {
        RetryResult result = RetryResult.RETRY;
        try {
            result = retryScanForUser(userId, scanDate);
            return result != RetryResult.DONE;
        } finally {
            // 依然全失败或处理异常的留给下一轮；最后一轮无论结果都移除，不跨日残留。
            if (result != RetryResult.RETRY || lastRound) {
                retryQueue.remove(String.valueOf(userId), scanDate);
            }
        }
    }

    /**
     * 补跑前逐项复核：已发送、用户停用、关闭偏好或清空自选都视为无需再补。
     *
     * @return DONE 无需再补；PARTIAL 部分恢复且已发送；RETRY 仍然全部未分析
     */
    private RetryResult retryScanForUser(Long userId, LocalDate scanDate) {
        if (Boolean.TRUE.equals(redisTemplate.hasKey(scanLockKey(userId, scanDate)))) {
            log.debug("watchlist_pre_open_risk_retry_skipped_sent userId={} date={}", userId, scanDate);
            return RetryResult.DONE;
        }
        User user = userService.getById(userId);
        if (user == null || !"ACTIVE".equals(user.getStatus())) {
            log.debug("watchlist_pre_open_risk_retry_skipped_inactive userId={}", userId);
            return RetryResult.DONE;
        }
        if (!preferenceService.isEnabled(userId, ScheduledNotificationTask.WATCHLIST_RISK_SCAN)) {
            log.debug("watchlist_pre_open_risk_retry_skipped_disabled userId={}", userId);
            return RetryResult.DONE;
        }
        List<WatchlistStock> stocks = monitorSupport.loadUserWatchlistStocks(userId);
        if (stocks.isEmpty()) {
            log.debug("watchlist_pre_open_risk_retry_skipped_empty userId={}", userId);
            return RetryResult.DONE;
        }

        List<RiskSignal> analyzed = analyzeStocks(user, stocks);
        if (analyzed.isEmpty()) {
            log.warn("watchlist_pre_open_risk_retry_still_unanalyzed userId={} stockCount={}",
                    userId, stocks.size());
            return RetryResult.RETRY;
        }
        // 发送前再校验一次：跨日或已到 09:30 不再补发。
        LocalDateTime sendTime = now();
        if (!beforeRetryDeadline(scanDate, sendTime)) {
            log.warn("watchlist_pre_open_risk_retry_skipped_deadline userId={} date={} sendTime={}",
                    userId, scanDate, sendTime);
            return RetryResult.RETRY;
        }
        if (!sendRiskScan(user, scanDate, stocks, analyzed, ScanTrigger.RETRY)) {
            return RetryResult.PARTIAL;
        }
        return analyzed.size() < stocks.size() ? RetryResult.PARTIAL : RetryResult.DONE;
    }

    /** 与 scanDate 同日且早于 09:30 才允许补发。 */
    private static boolean beforeRetryDeadline(LocalDate scanDate, LocalDateTime time) {
        return scanDate.equals(time.toLocalDate()) && time.isBefore(scanDate.atTime(RETRY_DEADLINE));
    }

    /** 补跑单个用户的结果：DONE 无需再补，PARTIAL 部分恢复或拿锁后越过截止时间，RETRY 仍然全部未分析。 */
    private enum RetryResult { DONE, PARTIAL, RETRY }

    /** 触发来源：补跑获取发送锁后仍需复核截止时间，主扫描保持原行为。 */
    private enum ScanTrigger {
        MAIN("main", false),
        RETRY("retry", true);

        private final String label;
        private final boolean enforceRetryDeadline;

        ScanTrigger(String label, boolean enforceRetryDeadline) {
            this.label = label;
            this.enforceRetryDeadline = enforceRetryDeadline;
        }
    }

    /**
     * 按评分排序、生成摘要，并以 18 小时用户日期发送锁去重后发送通知、记录事件；主任务和补跑共用。
     *
     * @return false 表示补跑获取发送锁后已跨过当日 09:30 截止时间，放弃发送且保留已获发送锁
     */
    private boolean sendRiskScan(
            User user, LocalDate scanDate, List<WatchlistStock> stocks, List<RiskSignal> analyzed, ScanTrigger trigger) {
        List<RiskSignal> signals = analyzed.stream()
                .filter(signal -> signal.score() > 0)
                .sorted(Comparator.comparingInt(RiskSignal::score).reversed()
                        .thenComparing(RiskSignal::drawdown20, Comparator.nullsLast(BigDecimal::compareTo)))
                .toList();

        String summary = buildSummary(scanDate, stocks.size(), analyzed.size(), signals);
        String title = ScheduledNotificationTask.WATCHLIST_RISK_SCAN.eventTitle();
        Boolean acquired = redisTemplate.opsForValue()
                .setIfAbsent(scanLockKey(user.getId(), scanDate), "1", Duration.ofHours(18));
        if (!Boolean.TRUE.equals(acquired)) {
            log.debug("watchlist_pre_open_risk_scan_skipped_duplicate userId={} date={}", user.getId(), scanDate);
            return true;
        }
        LocalDateTime sendTime = now();
        if (trigger.enforceRetryDeadline && !beforeRetryDeadline(scanDate, sendTime)) {
            log.warn("watchlist_pre_open_risk_retry_skipped_deadline_after_lock userId={} date={} sendTime={}",
                    user.getId(), scanDate, sendTime);
            return false;
        }

        NotificationDispatchReport deliveryReport = notificationDispatcher.dispatchDetailed(new NotificationEvent(
                user.getId(),
                "watchlist-risk-scan-" + scanDate + "-" + user.getId(),
                ScheduledNotificationTask.WATCHLIST_STOCK_CODE,
                ScheduledNotificationTask.WATCHLIST_STOCK_NAME,
                ScheduledNotificationTask.WATCHLIST_RISK_SCAN.eventStatus(),
                summary,
                title,
                sendTime
        ));
        alertTriggerService.recordMonitoringEvent(
                user.getId(),
                ScheduledNotificationTask.WATCHLIST_STOCK_CODE,
                ScheduledNotificationTask.WATCHLIST_STOCK_NAME,
                ScheduledNotificationTask.WATCHLIST_RISK_SCAN.ruleType(),
                title,
                summary,
                resolveSeverity(signals),
                deliveryReport
        );
        log.info("watchlist_pre_open_risk_scan_sent trigger={} userId={} stockCount={} analyzedCount={} signalCount={}",
                trigger.label, user.getId(), stocks.size(), analyzed.size(), signals.size());
        return true;
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock.withZone(ZONE));
    }

    private static String scanLockKey(Long userId, LocalDate scanDate) {
        return SCAN_LOCK_PREFIX + scanDate + ":" + userId;
    }

    /** 待补集合保留到当日结束后一小时。 */
    private Duration pendingTtl(LocalDate scanDate) {
        return Duration.between(now(), scanDate.plusDays(1).atStartOfDay()).plusHours(1);
    }

    /**
     * @return 0 表示不在补跑时段；1 为 09:10–09:20，2 为 09:20–09:30
     */
    private static int retryWindow(LocalDateTime time) {
        LocalTime localTime = time.toLocalTime();
        if (localTime.isBefore(RETRY_FIRST_WINDOW_START) || !localTime.isBefore(RETRY_DEADLINE)) {
            return 0;
        }
        return localTime.isBefore(RETRY_SECOND_WINDOW_START) ? 1 : 2;
    }

    /**
     * 逐股分析并隔离单股失败：K 线查询异常或有效日 K 不足只把该股票计为未分析，不影响其余股票。
     */
    private List<RiskSignal> analyzeStocks(User user, List<WatchlistStock> stocks) {
        List<RiskSignal> analyzed = new ArrayList<>();
        for (WatchlistStock stock : stocks) {
            RiskSignal signal;
            try {
                signal = analyzeStock(stock);
            } catch (RuntimeException ex) {
                log.warn("watchlist_pre_open_risk_scan_stock_failed userId={} stockCode={} errorType={}",
                        user.getId(), stock.getStockCode(), ex.getClass().getSimpleName());
                continue;
            }
            if (signal == null) {
                log.debug("watchlist_pre_open_risk_scan_stock_unanalyzed userId={} stockCode={}",
                        user.getId(), stock.getStockCode());
                continue;
            }
            analyzed.add(signal);
        }
        return List.copyOf(analyzed);
    }

    /**
     * @return 风险信号；有效日 K 不足 {@link #MIN_KLINE_ROWS} 根时返回 null
     */
    private RiskSignal analyzeStock(WatchlistStock stock) {
        List<KLineData> fetched = marketDataService.getKLineData(stock.getStockCode(), "day", 80);
        if (fetched == null || fetched.isEmpty()) {
            return null;
        }
        List<KLineData> klines = fetched.stream()
                .filter(k -> k != null && k.getDate() != null && k.getClose() != null)
                .sorted(Comparator.comparing(KLineData::getDate))
                .toList();
        if (klines.size() < MIN_KLINE_ROWS) {
            return null;
        }

        KLineData latest = klines.getLast();
        BigDecimal close = latest.getClose();
        BigDecimal dayChange = latest.getChangePercent() != null
                ? latest.getChangePercent()
                : returnBetween(klines, klines.size() - 2, klines.size() - 1);
        BigDecimal fiveDayChange = returnBetween(klines, klines.size() - 6, klines.size() - 1);
        BigDecimal ma20 = averageClose(klines, 20);
        BigDecimal high20 = highClose(klines, 20);
        BigDecimal drawdown20 = percentChange(close, high20);
        BigDecimal volumeRatio = volumeRatio(klines, 5);
        BigDecimal volatility20 = averageAbsChange(klines, 20);

        int score = 0;
        List<String> reasons = new ArrayList<>();
        if (dayChange != null && dayChange.compareTo(BigDecimal.valueOf(-5)) <= 0) {
            score += 3;
            reasons.add("前一交易日大跌 " + monitorSupport.formatPercent(dayChange));
        } else if (dayChange != null && dayChange.compareTo(BigDecimal.valueOf(-3)) <= 0) {
            score += 2;
            reasons.add("前一交易日跌幅较大 " + monitorSupport.formatPercent(dayChange));
        }
        if (fiveDayChange != null && fiveDayChange.compareTo(BigDecimal.valueOf(-8)) <= 0) {
            score += 3;
            reasons.add("5 日累计走弱 " + monitorSupport.formatPercent(fiveDayChange));
        } else if (fiveDayChange != null && fiveDayChange.compareTo(BigDecimal.valueOf(-5)) <= 0) {
            score += 2;
            reasons.add("5 日回撤 " + monitorSupport.formatPercent(fiveDayChange));
        }
        if (drawdown20 != null && drawdown20.compareTo(BigDecimal.valueOf(-15)) <= 0) {
            score += 3;
            reasons.add("距 20 日高点回撤 " + monitorSupport.formatPercent(drawdown20));
        } else if (drawdown20 != null && drawdown20.compareTo(BigDecimal.valueOf(-10)) <= 0) {
            score += 2;
            reasons.add("20 日回撤偏深 " + monitorSupport.formatPercent(drawdown20));
        }
        if (ma20 != null && close.compareTo(ma20) < 0) {
            score += 1;
            reasons.add("收盘价低于 20 日均线");
        }
        if (volumeRatio != null && volumeRatio.compareTo(BigDecimal.valueOf(2)) >= 0
                && dayChange != null && dayChange.compareTo(ZERO) < 0) {
            score += 1;
            reasons.add("下跌放量 " + volumeRatio.setScale(2, RoundingMode.HALF_UP) + " 倍");
        }
        if (volatility20 != null && volatility20.compareTo(BigDecimal.valueOf(3.5)) >= 0) {
            score += 1;
            reasons.add("20 日波动偏高 " + monitorSupport.formatPercent(volatility20));
        }

        return new RiskSignal(
                stock.getStockCode(),
                stock.getStockName(),
                score,
                close,
                dayChange,
                fiveDayChange,
                drawdown20,
                volumeRatio,
                reasons
        );
    }

    private String buildSummary(LocalDate scanDate, int stockCount, int analyzedCount, List<RiskSignal> signals) {
        long highRiskCount = signals.stream().filter(signal -> signal.score() >= 5).count();
        long mediumRiskCount = signals.stream().filter(signal -> signal.score() >= 3 && signal.score() < 5).count();
        boolean partial = analyzedCount < stockCount;
        StringBuilder sb = new StringBuilder();
        sb.append(scanDate).append(" 自选股开盘前风险扫描\n");
        if (partial) {
            sb.append("自选股共 ").append(stockCount).append(" 只，已分析 ").append(analyzedCount)
                    .append(" 只，未分析 ").append(stockCount - analyzedCount).append(" 只。\n");
            sb.append("已分析的股票中，高风险 ").append(highRiskCount)
                    .append(" 只，中风险 ").append(mediumRiskCount).append(" 只。\n");
        } else {
            sb.append("覆盖 ").append(stockCount).append(" 只自选股，识别高风险 ")
                    .append(highRiskCount).append(" 只，中风险 ").append(mediumRiskCount).append(" 只。\n");
        }

        if (signals.isEmpty()) {
            sb.append("\n").append(partial
                    ? "已分析的股票中暂无明显风险信号。"
                    : "暂无明显风险信号，可按原计划观察盘中走势。");
            return sb.toString();
        }

        sb.append("\n风险靠前：\n");
        signals.stream().limit(8).forEach(signal -> sb
                .append("- ")
                .append(signal.stockName() == null || signal.stockName().isBlank()
                        ? signal.stockCode()
                        : signal.stockName())
                .append("(").append(signal.stockCode()).append(")")
                .append("：风险分 ").append(signal.score())
                .append("，收盘 ").append(monitorSupport.formatPrice(signal.close()))
                .append("，日涨跌 ").append(monitorSupport.formatPercent(signal.dayChange()))
                .append("，5 日 ").append(monitorSupport.formatPercent(signal.fiveDayChange()))
                .append("，20 日回撤 ").append(monitorSupport.formatPercent(signal.drawdown20()))
                .append("\n  触发：").append(String.join("；", signal.reasons()))
                .append("\n"));
        return sb.toString();
    }

    private String resolveSeverity(List<RiskSignal> signals) {
        if (signals.stream().anyMatch(signal -> signal.score() >= 5)) {
            return "HIGH";
        }
        if (signals.stream().anyMatch(signal -> signal.score() > 0)) {
            return "MEDIUM";
        }
        return "INFO";
    }

    private BigDecimal averageClose(List<KLineData> klines, int days) {
        List<KLineData> rows = tail(klines, days);
        if (rows.isEmpty()) {
            return null;
        }
        BigDecimal sum = rows.stream()
                .map(KLineData::getClose)
                .reduce(ZERO, BigDecimal::add);
        return sum.divide(BigDecimal.valueOf(rows.size()), 4, RoundingMode.HALF_UP);
    }

    private BigDecimal highClose(List<KLineData> klines, int days) {
        return tail(klines, days).stream()
                .map(KLineData::getClose)
                .max(BigDecimal::compareTo)
                .orElse(null);
    }

    private BigDecimal volumeRatio(List<KLineData> klines, int days) {
        if (klines.size() <= days) {
            return null;
        }
        KLineData latest = klines.getLast();
        if (latest.getVolume() == null || latest.getVolume() <= 0) {
            return null;
        }
        List<KLineData> previous = klines.subList(Math.max(0, klines.size() - 1 - days), klines.size() - 1);
        double avg = previous.stream()
                .filter(k -> k.getVolume() != null && k.getVolume() > 0)
                .mapToLong(KLineData::getVolume)
                .average()
                .orElse(0D);
        if (avg <= 0D) {
            return null;
        }
        return BigDecimal.valueOf(latest.getVolume()).divide(BigDecimal.valueOf(avg), 4, RoundingMode.HALF_UP);
    }

    private BigDecimal averageAbsChange(List<KLineData> klines, int days) {
        List<BigDecimal> changes = tail(klines, days).stream()
                .map(KLineData::getChangePercent)
                .filter(value -> value != null)
                .map(BigDecimal::abs)
                .toList();
        if (changes.isEmpty()) {
            return null;
        }
        BigDecimal sum = changes.stream().reduce(ZERO, BigDecimal::add);
        return sum.divide(BigDecimal.valueOf(changes.size()), 2, RoundingMode.HALF_UP);
    }

    private BigDecimal returnBetween(List<KLineData> klines, int fromIndex, int toIndex) {
        if (fromIndex < 0 || toIndex >= klines.size()) {
            return null;
        }
        return percentChange(klines.get(toIndex).getClose(), klines.get(fromIndex).getClose());
    }

    private BigDecimal percentChange(BigDecimal current, BigDecimal base) {
        if (current == null || base == null || base.compareTo(ZERO) == 0) {
            return null;
        }
        return current.subtract(base)
                .multiply(BigDecimal.valueOf(100))
                .divide(base, 2, RoundingMode.HALF_UP);
    }

    private List<KLineData> tail(List<KLineData> klines, int days) {
        return klines.subList(Math.max(0, klines.size() - days), klines.size());
    }

    private record RiskSignal(
            String stockCode,
            String stockName,
            int score,
            BigDecimal close,
            BigDecimal dayChange,
            BigDecimal fiveDayChange,
            BigDecimal drawdown20,
            BigDecimal volumeRatio,
            List<String> reasons
    ) {}
}
