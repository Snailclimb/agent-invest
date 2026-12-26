package com.agentinvest.market.calendar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.stock.crawler.model.TradingDayStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class MarketSessionServiceTest {

    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Shanghai");

    @Test
    void closedCalendarDayIsNeverTreatedAsTradingSession() {
        TradingCalendarCacheService calendar = mock(TradingCalendarCacheService.class);
        LocalDate holiday = LocalDate.of(2026, 10, 1);
        when(calendar.resolveLocal(holiday)).thenReturn(new TradingDayDecision(
                TradingDayStatus.CLOSED, "eastmoney-calendar", Instant.parse("2026-09-30T01:00:00Z")));
        MarketSessionService service = new MarketSessionService(calendar, Clock.system(MARKET_ZONE));

        boolean tradingSession = service.isTradingSession(
                Instant.parse("2026-10-01T02:00:00Z"));

        assertThat(tradingSession).isFalse();
    }

    @Test
    void openCalendarDayStillRespectsIntradayTradingHours() {
        TradingCalendarCacheService calendar = mock(TradingCalendarCacheService.class);
        LocalDate tradingDay = LocalDate.of(2026, 7, 10);
        when(calendar.resolveLocal(tradingDay)).thenReturn(new TradingDayDecision(
                TradingDayStatus.OPEN, "eastmoney-calendar", Instant.parse("2026-07-10T01:00:00Z")));
        MarketSessionService service = new MarketSessionService(calendar, Clock.system(MARKET_ZONE));

        assertThat(service.isTradingSession(Instant.parse("2026-07-10T02:00:00Z"))).isTrue();
        assertThat(service.isTradingSession(Instant.parse("2026-07-10T04:00:00Z"))).isFalse();
    }
}
