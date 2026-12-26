package com.agentinvest.market.calendar;

import com.stock.crawler.model.TradingDayStatus;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import org.springframework.stereotype.Service;

/** Resolves whether the A-share market is currently in a trading session. */
@Service
public class MarketSessionService {

    public static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Shanghai");

    private final TradingCalendarCacheService tradingCalendarCacheService;
    private final Clock clock;

    public MarketSessionService(
            TradingCalendarCacheService tradingCalendarCacheService,
            Clock clock) {
        this.tradingCalendarCacheService = tradingCalendarCacheService;
        this.clock = clock;
    }

    public boolean isTradingSessionNow() {
        return isTradingSession(Instant.now(clock));
    }

    public boolean isTradingSession(Instant instant) {
        return isTradingSession(instant.atZone(MARKET_ZONE).toLocalDateTime());
    }

    public boolean isTradingSession(LocalDateTime marketTime) {
        return isTradingDay(marketTime.toLocalDate())
                && isWithinTradingHours(marketTime.toLocalTime());
    }

    public boolean isTradingDay(Instant instant) {
        return isTradingDay(instant.atZone(MARKET_ZONE).toLocalDate());
    }

    public boolean isTradingDay(java.time.LocalDate date) {
        TradingDayDecision decision = tradingCalendarCacheService == null
                ? new TradingDayDecision(TradingDayStatus.UNKNOWN, "calendar:unavailable", null)
                : tradingCalendarCacheService.resolveLocal(date);
        if (decision.status() == TradingDayStatus.CLOSED) {
            return false;
        }
        if (decision.status() == TradingDayStatus.OPEN) {
            return true;
        }
        return isWeekday(date);
    }

    private boolean isWeekday(java.time.LocalDate date) {
        DayOfWeek day = date.getDayOfWeek();
        return day != DayOfWeek.SATURDAY && day != DayOfWeek.SUNDAY;
    }

    private boolean isWithinTradingHours(LocalTime time) {
        boolean morning = !time.isBefore(LocalTime.of(9, 30))
                && !time.isAfter(LocalTime.of(11, 30));
        boolean afternoon = !time.isBefore(LocalTime.of(13, 0))
                && !time.isAfter(LocalTime.of(15, 5));
        return morning || afternoon;
    }
}
