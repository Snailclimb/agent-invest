package com.agentinvest.market.quote;

import com.stock.crawler.model.StockQuote;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.EOFException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class EastMoneyIndexQuoteDataSourceTest {

    @Test
    void fetchesIndexQuotesFromEastMoneyUList() {
        AtomicReference<String> requestedUrl = new AtomicReference<>();
        EastMoneyIndexQuoteDataSource source = new EastMoneyIndexQuoteDataSource(url -> {
            requestedUrl.set(url);
            return """
                {
                  "data": {
                    "diff": [
                      {"f12":"000001","f13":1,"f14":"上证指数","f2":3967.13,"f3":1.36,"f4":53.42,
                       "f5":534812345,"f6":710012345678.9,"f15":3970.00,"f16":3910.00,"f17":3915.00,
                       "f18":3913.71,"f124":1784002800},
                      {"f12":"399001","f13":0,"f14":"深证成指","f2":14924.87,"f3":2.77,"f4":402.19,
                       "f5":698712345,"f6":912012345678.9,"f15":14950.00,"f16":14500.00,"f17":14560.00,
                       "f18":14522.68,"f124":1784002800},
                      {"f12":"399006","f13":0,"f14":"创业板指","f2":3851.14,"f3":3.43,"f4":127.69,
                       "f5":198712345,"f6":212012345678.9,"f15":3860.00,"f16":3700.00,"f17":3720.00,
                       "f18":3723.45,"f124":1784002800}
                    ]
                  }
                }
                """;
        });

        List<StockQuote> quotes = source.getRealTimeQuotes(List.of(
                "sh000001", "sz399001", "sz399006", "sh600519"));

        assertThat(requestedUrl.get()).contains("secids=1.000001,0.399001,0.399006");
        assertThat(requestedUrl.get()).doesNotContain("600519");
        assertThat(quotes).extracting(StockQuote::getCode)
                .containsExactly("sh000001", "sz399001", "sz399006");
        assertThat(quotes).extracting(StockQuote::getName)
                .containsExactly("上证指数", "深证成指", "创业板指");
        assertThat(quotes.get(0).getPrice()).isEqualByComparingTo(new BigDecimal("3967.13"));
        assertThat(quotes.get(0).getChangePercent()).isEqualByComparingTo(new BigDecimal("1.36"));
        assertThat(quotes.getFirst().getVolume()).isEqualTo(53_481_234_500L);
        assertThat(quotes.get(1).getPrice()).isEqualByComparingTo(new BigDecimal("14924.87"));
        assertThat(quotes.get(2).getPrice()).isEqualByComparingTo(new BigDecimal("3851.14"));
        assertThat(quotes).allSatisfy(quote -> assertThat(quote.getSource()).isEqualTo("EastMoneyIndex"));
    }

    @Test
    void ignoresEastMoneyRowsThatWereNotRequestedAsIndices() {
        AtomicReference<String> requestedUrl = new AtomicReference<>();
        EastMoneyIndexQuoteDataSource source = new EastMoneyIndexQuoteDataSource(url -> {
            requestedUrl.set(url);
            return """
                {"data":{"diff":[
                  {"f12":"000001","f13":0,"f14":"平安银行","f2":10.20,"f3":0.5,"f4":0.05,
                   "f5":1000,"f6":10000,"f15":10.30,"f16":10.10,"f17":10.15,"f18":10.15,"f124":1784002800}
                ]}}
                """;
        });

        List<StockQuote> quotes = source.getRealTimeQuotes(List.of("sz000001"));

        assertThat(quotes).isEmpty();
        assertThat(requestedUrl.get()).isNull();
    }

    @Test
    void disconnectSkipsFurtherRequestsUntilFirstRealCallAfterCooldown() {
        Clock clock = mock(Clock.class);
        Instant start = Instant.parse("2026-07-10T02:00:00Z");
        when(clock.instant()).thenReturn(start);
        AtomicInteger calls = new AtomicInteger();
        var source = new EastMoneyIndexQuoteDataSource(url -> {
            if (calls.incrementAndGet() == 1) {
                throw new ResourceAccessException("HTTP/1.1 header parser received no bytes");
            }
            return """
                    {"data":{"diff":[{"f12":"000001","f13":1,"f2":3967.13,"f3":1.36}]}}
                    """;
        }, new ObjectMapper(), clock);
        List<String> codes = List.of("sh000001");

        assertThat(source.getRealTimeQuotes(codes)).isEmpty();
        when(clock.instant()).thenReturn(start.plusSeconds(299));
        assertThat(source.isAvailable()).isFalse();
        assertThat(source.getRealTimeQuotes(codes)).isEmpty();
        assertThat(calls.get()).isOne();
        when(clock.instant()).thenReturn(start.plusSeconds(300));
        assertThat(source.isAvailable()).isTrue();
        assertThat(source.getRealTimeQuotes(codes)).extracting(StockQuote::getCode).containsExactly("sh000001");
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void truncatedResponseBodyAlsoTriggersCooldown() {
        var source = new EastMoneyIndexQuoteDataSource(url -> {
            throw new RestClientException("Error reading response", new EOFException());
        });
        assertThat(source.getRealTimeQuotes(List.of("sz399001"))).isEmpty();
        assertThat(source.isAvailable()).isFalse();
    }

    @Test
    void missingIndexIsNotATransportFailure() {
        var source = new EastMoneyIndexQuoteDataSource(url -> "{\"data\":{\"diff\":[]}}");
        assertThat(source.getRealTimeQuotes(List.of("sh000985"))).isEmpty();
        assertThat(source.isAvailable()).isTrue();
    }

    @Test
    void logsExpectedHttpFailureWithoutStacktrace(CapturedOutput output) {
        EastMoneyIndexQuoteDataSource source = new EastMoneyIndexQuoteDataSource(url -> {
            throw new HttpServerErrorException(
                    HttpStatus.BAD_GATEWAY,
                    "Bad Gateway",
                    "<html>Bad Gateway</html>".getBytes(StandardCharsets.UTF_8),
                    StandardCharsets.UTF_8);
        });

        List<StockQuote> quotes = source.getRealTimeQuotes(List.of("sh000001"));

        assertThat(quotes).isEmpty();
        assertThat(source.isAvailable()).isFalse();
        assertThat(output).contains("eastmoney_index_quote_failed codeCount=1");
        assertThat(output).contains("errorType=HttpServerErrorException");
        assertThat(output).doesNotContain("at org.springframework.web.client");
    }
}
