package com.agentinvest.market;

import com.stock.crawler.model.MarketHotBoard;
import com.stock.crawler.model.MarketHotItem;
import com.stock.crawler.model.MarketNewsItem;
import java.util.List;

/** 隔离爬虫的可变模型，避免调用方修改共享新闻缓存中的条目。 */
final class MarketNewsSnapshotCopies {
    private MarketNewsSnapshotCopies() {}

    static List<MarketNewsItem> news(List<MarketNewsItem> items) {
        return items == null ? List.of() : items.stream()
                .map(item -> MarketNewsItem.builder()
                        .title(item.getTitle()).content(item.getContent()).time(item.getTime())
                        .url(item.getUrl()).source(item.getSource()).build())
                .toList();
    }

    static List<MarketHotBoard> boards(List<MarketHotBoard> boards) {
        return boards == null ? List.of() : boards.stream()
                .map(board -> MarketHotBoard.builder()
                        .boardId(board.getBoardId()).boardName(board.getBoardName())
                        .source(board.getSource()).updateTime(board.getUpdateTime())
                        .items(board.getItems() == null ? null : board.getItems().stream()
                                .map(MarketNewsSnapshotCopies::hotItem).toList())
                        .build())
                .toList();
    }

    private static MarketHotItem hotItem(MarketHotItem item) {
        return item == null ? null : MarketHotItem.builder()
                .rank(item.getRank()).title(item.getTitle()).subtitle(item.getSubtitle())
                .time(item.getTime()).heat(item.getHeat()).url(item.getUrl()).build();
    }
}
