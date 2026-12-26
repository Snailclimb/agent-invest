package com.agentinvest.market;

import com.agentinvest.market.kline.KLineCacheEntry;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.stock.crawler.model.KLineData;
import com.stock.crawler.model.TechnicalIndicators;
import com.stock.crawler.model.MarketNewsItem;
import com.stock.crawler.model.MarketHotBoard;
import com.stock.crawler.model.MarketHotItem;
import java.beans.Introspector;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MarketSnapshotIsolationTest {
    @Test
    void newsSnapshotsDetachNestedCrawlerObjectsAndKeepRedisJsonCompatible() throws Exception {
        var news = populated(MarketNewsItem.class);
        var board = populated(MarketHotBoard.class);
        var items = new ArrayList<>(List.of(news));
        var boards = new ArrayList<>(List.of(board));
        var snapshot = new MarketNewsService.MarketNewsSnapshot(Instant.now(), items, boards);
        var overview = new MarketNewsService.MarketNewsOverviewSnapshot("READY", snapshot.asOf(), items);
        assertThat(snapshot.items().getFirst()).usingRecursiveComparison().isEqualTo(news);
        assertThat(snapshot.boards().getFirst()).usingRecursiveComparison().isEqualTo(board);
        assertThat(overview.items().getFirst()).usingRecursiveComparison().isEqualTo(news);

        news.setTitle("changed input");
        board.getItems().getFirst().setTitle("changed nested input");
        board.setBoardName("changed board");
        items.clear();
        boards.clear();
        snapshot.items().getFirst().setTitle("changed output");
        snapshot.boards().getFirst().getItems().getFirst().setTitle("changed nested output");
        overview.items().getFirst().setTitle("changed overview");

        assertThat(snapshot.items().getFirst().getTitle()).isEqualTo("title");
        assertThat(snapshot.boards().getFirst().getBoardName()).isEqualTo("boardName");
        assertThat(snapshot.boards().getFirst().getItems().getFirst().getTitle()).isEqualTo("title");
        assertThat(overview.items().getFirst().getTitle()).isEqualTo("title");
        assertThatThrownBy(() -> snapshot.items().clear()).isInstanceOf(UnsupportedOperationException.class);
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        var restored = mapper.readValue(mapper.writeValueAsString(snapshot), MarketNewsService.MarketNewsSnapshot.class);
        assertThat(restored).usingRecursiveComparison().isEqualTo(snapshot);
    }

    @Test
    void absentNewsAndBoardsRemainEmpty() {
        var snapshot = new MarketNewsService.MarketNewsSnapshot(null, null, null);
        assertThat(snapshot.items()).isEmpty();
        assertThat(snapshot.boards()).isEmpty();
        assertThat(new MarketNewsService.MarketNewsOverviewSnapshot("UNAVAILABLE", null, null).items()).isEmpty();
    }

    @Test
    void cacheOwnsItsRowsAndReturnedRowsCannotChangeCachedPrices() throws Exception {
        KLineData row = populated(KLineData.class);
        List<KLineData> rows = new ArrayList<>(List.of(row));
        Instant fetchedAt = Instant.parse("2026-10-06T06:00:00Z");
        KLineCacheEntry entry = new KLineCacheEntry(rows, "test", fetchedAt);
        assertThat(entry.data().getFirst()).usingRecursiveComparison().isEqualTo(row);

        row.setClose(BigDecimal.ZERO);
        rows.clear();
        List<KLineData> returned = entry.data();
        returned.getFirst().setClose(BigDecimal.ONE);
        assertThatThrownBy(returned::clear).isInstanceOf(UnsupportedOperationException.class);

        assertThat(entry.data().getFirst().getClose()).isEqualByComparingTo("12.34");
        assertThat(entry.fetchedAt()).isEqualTo(fetchedAt);
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        KLineCacheEntry restored = mapper.readValue(mapper.writeValueAsString(entry), KLineCacheEntry.class);
        assertThat(restored).usingRecursiveComparison().isEqualTo(entry);
    }

    @Test
    void indicatorsPreserveEveryPropertyAndDetachBothInputAndOutput() throws Exception {
        TechnicalIndicators indicators = populated(TechnicalIndicators.class);
        var result = TechnicalIndicatorResult.success(indicators, 60, 60, 35, false, "test", indicators.getDate());
        assertThat(result.indicators()).usingRecursiveComparison().isEqualTo(indicators);
        indicators.setMacdDif(BigDecimal.ZERO);
        result.indicators().setMacdDif(BigDecimal.ONE);

        assertThat(result.indicators().getMacdDif()).isEqualByComparingTo("12.34");
        assertThat(result.status()).isEqualTo(TechnicalIndicatorResult.Status.SUCCESS);
    }

    @Test
    void absentDataKeepsItsExistingMeaning() {
        assertThat(TechnicalIndicatorResult.noData(60, 35, false, "test", null).indicators()).isNull();
        assertThat(new KLineCacheEntry(null, "test", null).data()).isNull();
        assertThat(new KLineCacheEntry(List.of(), "test", null).data()).isEmpty();
    }

    // 遍历爬虫模型的全部可写属性；依赖新增字段时，复制遗漏会使比较失败。
    private static <T> T populated(Class<T> type) throws Exception {
        T bean = type.getConstructor().newInstance();
        for (var property : Introspector.getBeanInfo(type, Object.class).getPropertyDescriptors()) {
            if (property.getWriteMethod() == null) continue;
            Class<?> fieldType = property.getPropertyType();
            Object value;
            if (fieldType == String.class) value = property.getName();
            else if (fieldType == BigDecimal.class) value = new BigDecimal("12.34");
            else if (fieldType == Long.class) value = 1234L;
            else if (fieldType == Integer.class) value = 7;
            else if (type == MarketHotBoard.class && fieldType == List.class) value = List.of(populated(MarketHotItem.class));
            else if (fieldType == LocalDate.class) value = LocalDate.of(2026, 10, 6);
            else if (fieldType.isEnum()) value = fieldType.getEnumConstants()[1];
            else throw new AssertionError("Uncovered property: " + property.getName());
            property.getWriteMethod().invoke(bean, value);
        }
        return bean;
    }
}
