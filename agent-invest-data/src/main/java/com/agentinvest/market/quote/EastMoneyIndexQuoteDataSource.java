package com.agentinvest.market.quote;

import com.agentinvest.security.OutboundHttpClientFactory;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stock.crawler.datasource.MarketDataSource;
import com.stock.crawler.model.KLineData;
import com.stock.crawler.model.StockQuote;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * EastMoney quote source dedicated to broad market indices.
 */
@Slf4j
public final class EastMoneyIndexQuoteDataSource implements MarketDataSource {

    static final String SOURCE_NAME = "EastMoneyIndex";
    private static final Pattern INDEX_CODE = Pattern.compile("sh000[0-9]{3}|sz399[0-9]{3}");
    private static final Duration FAILURE_COOLDOWN = Duration.ofMinutes(5);
    private static final String QUOTE_URL =
            "https://push2.eastmoney.com/api/qt/ulist.np/get"
                    + "?fltt=2&fields=f12,f13,f14,f2,f3,f4,f5,f6,f15,f16,f17,f18,f124"
                    + "&secids=%s";
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Shanghai");

    private final BodyFetcher bodyFetcher;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private volatile Instant retryAt = Instant.MIN;

    public EastMoneyIndexQuoteDataSource(
            OutboundHttpClientFactory httpClientFactory,
            ObjectMapper objectMapper) {
        this(buildRestClientFetcher(httpClientFactory), objectMapper);
    }

    EastMoneyIndexQuoteDataSource(BodyFetcher bodyFetcher) {
        this(bodyFetcher, new ObjectMapper());
    }

    EastMoneyIndexQuoteDataSource(BodyFetcher bodyFetcher, ObjectMapper objectMapper) {
        this(bodyFetcher, objectMapper, Clock.systemUTC());
    }

    EastMoneyIndexQuoteDataSource(BodyFetcher bodyFetcher, ObjectMapper objectMapper, Clock clock) {
        this.bodyFetcher = Objects.requireNonNull(bodyFetcher, "bodyFetcher");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public String getName() {
        return SOURCE_NAME;
    }

    @Override
    public List<StockQuote> getRealTimeQuotes(List<String> stockCodes) {
        Map<String, String> requestedBySecId = resolveIndexSecIds(stockCodes);
        if (requestedBySecId.isEmpty() || !isAvailable()) {
            return List.of();
        }
        String url = String.format(QUOTE_URL, String.join(",", requestedBySecId.keySet()));
        try {
            String body = bodyFetcher.fetch(url);
            return parseQuotes(body, requestedBySecId);
        } catch (RuntimeException ex) {
            if (!Thread.currentThread().isInterrupted() && shouldBackOff(ex)) {
                startCooldown();
            }
            logQuoteFailure(requestedBySecId.size(), ex);
            return List.of();
        }
    }

    @Override
    public List<KLineData> getKLineData(String stockCode, String period, int days) {
        return List.of();
    }

    @Override
    public boolean supportsKLinePeriod(String period) {
        return false;
    }

    @Override
    public List<StockQuote> searchStock(String keyword) {
        return List.of();
    }

    @Override
    public boolean isAvailable() {
        return !clock.instant().isBefore(retryAt);
    }

    // Only this index endpoint backs off. Tencent is admitted separately by the quote pipeline.
    void startCooldown() {
        retryAt = clock.instant().plus(FAILURE_COOLDOWN);
    }

    @Override
    public int getPriority() {
        return -10;
    }

    private List<StockQuote> parseQuotes(String body, Map<String, String> requestedBySecId) {
        if (body == null || body.isBlank()) {
            return List.of();
        }
        try {
            JsonNode diff = objectMapper.readTree(body).path("data").path("diff");
            if (!diff.isArray()) {
                return List.of();
            }
            Map<String, StockQuote> quotesByCode = new LinkedHashMap<>();
            for (JsonNode row : diff) {
                StockQuote quote = parseQuote(row, requestedBySecId);
                if (quote != null) {
                    quotesByCode.putIfAbsent(quote.getCode(), quote);
                }
            }
            return requestedBySecId.values().stream()
                    .map(quotesByCode::get)
                    .filter(Objects::nonNull)
                    .toList();
        } catch (Exception ex) {
            log.warn("eastmoney_index_quote_parse_failed message={}", ex.getMessage(), ex);
            return List.of();
        }
    }

    private StockQuote parseQuote(JsonNode row, Map<String, String> requestedBySecId) {
        String secId = secIdFromRow(row);
        String code = requestedBySecId.get(secId);
        if (code == null) {
            return null;
        }
        BigDecimal price = decimal(row.path("f2"));
        BigDecimal changePercent = decimal(row.path("f3"));
        if (price == null || price.signum() <= 0 || changePercent == null) {
            return null;
        }
        return StockQuote.builder()
                .code(code)
                .name(text(row.path("f14")))
                .price(price)
                .preClose(decimal(row.path("f18")))
                .open(decimal(row.path("f17")))
                .high(decimal(row.path("f15")))
                .low(decimal(row.path("f16")))
                .volume(volumeInShares(row.path("f5")))
                .amount(decimal(row.path("f6")))
                .change(decimal(row.path("f4")))
                .changePercent(changePercent)
                .source(SOURCE_NAME)
                .time(providerTime(row.path("f124")))
                .build();
    }

    private void logQuoteFailure(int codeCount, RuntimeException ex) {
        if (isExpectedUpstreamFailure(ex)) {
            log.warn("eastmoney_index_quote_failed codeCount={} errorType={} message={}",
                    codeCount, ex.getClass().getSimpleName(), conciseMessage(ex));
            log.debug("eastmoney_index_quote_failed_stacktrace codeCount={}", codeCount, ex);
            return;
        }
        log.warn("eastmoney_index_quote_failed codeCount={} message={}",
                codeCount, ex.getMessage(), ex);
    }

    private boolean shouldBackOff(RuntimeException ex) {
        if (ex instanceof RestClientResponseException response) {
            return response.getStatusCode().is5xxServerError() || response.getStatusCode().value() == 429;
        }
        // A truncated body can fail after the headers have already been read.
        return ex instanceof ResourceAccessException || ex instanceof RestClientException && ex.getCause() instanceof IOException;
    }

    private boolean isExpectedUpstreamFailure(RuntimeException ex) {
        return ex instanceof RestClientResponseException || shouldBackOff(ex);
    }

    private String conciseMessage(RuntimeException ex) {
        if (ex instanceof RestClientResponseException responseException) {
            return responseException.getStatusCode().value() + " "
                    + responseException.getStatusText();
        }
        return ex.getMessage();
    }

    private Map<String, String> resolveIndexSecIds(List<String> stockCodes) {
        if (stockCodes == null || stockCodes.isEmpty()) {
            return Map.of();
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (String stockCode : stockCodes) {
            String code = normalize(stockCode);
            String secId = toIndexSecId(code);
            if (secId != null) {
                result.putIfAbsent(secId, code);
            }
        }
        return result;
    }

    static boolean isIndexCode(String code) {
        return INDEX_CODE.matcher(code).matches();
    }

    private String toIndexSecId(String code) {
        if (!isIndexCode(code)) return null;
        return (code.startsWith("sh") ? "1." : "0.") + code.substring(2);
    }

    private String secIdFromRow(JsonNode row) {
        String code = text(row.path("f12"));
        int market = row.path("f13").asInt(-1);
        if (code == null || code.length() != 6) {
            return "";
        }
        if (market == 1) {
            return "1." + code;
        }
        if (market == 0) {
            return "0." + code;
        }
        return "";
    }

    private static BodyFetcher buildRestClientFetcher(OutboundHttpClientFactory httpClientFactory) {
        RestClient client = httpClientFactory.restClient(Duration.ofMillis(800), Duration.ofSeconds(1));
        return url -> client.get()
                .uri(URI.create(url))
                .header(HttpHeaders.REFERER, "https://quote.eastmoney.com/")
                .retrieve()
                .body(String.class);
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase();
    }

    private String text(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        String value = node.asText();
        return value == null || value.isBlank() || "-".equals(value) ? null : value.trim();
    }

    private BigDecimal decimal(JsonNode node) {
        String value = text(node);
        if (value == null) {
            return null;
        }
        try {
            return new BigDecimal(value);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    // 东财指数 f5 为手，StockQuote 和腾讯行情统一使用股。
    private Long volumeInShares(JsonNode node) {
        Long lots = longValue(node);
        return lots == null || lots < 0 || lots > Long.MAX_VALUE / 100 ? null : lots * 100;
    }

    private Long longValue(JsonNode node) {
        String value = text(node);
        if (value == null) {
            return null;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private LocalDateTime providerTime(JsonNode node) {
        Long epochSeconds = longValue(node);
        if (epochSeconds == null || epochSeconds <= 0) {
            return null;
        }
        return LocalDateTime.ofInstant(Instant.ofEpochSecond(epochSeconds), MARKET_ZONE);
    }

    @FunctionalInterface
    interface BodyFetcher {
        String fetch(String url);
    }
}
