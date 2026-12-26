package com.agentinvest.research.workbench.mapper;

import com.stock.crawler.model.AnnouncementItem;
import com.stock.crawler.model.MarketNewsItem;
import com.stock.crawler.model.ResearchReport;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 将外部事件模型转换为工作台安全字段。 */
@Component
public class ResearchEventMapper {

  public Map<String, List<Map<String, Object>>> toData(
      Object announcements,
      Object reports,
      Object news) {
    Map<String, List<Map<String, Object>>> data = new LinkedHashMap<>();
    data.put("announcements", items(announcements, AnnouncementItem.class).stream()
        .map(this::announcement)
        .toList());
    data.put("reports", items(reports, ResearchReport.class).stream()
        .map(this::report)
        .toList());
    data.put("news", items(news, MarketNewsItem.class).stream()
        .map(this::news)
        .toList());
    return data;
  }

  private Map<String, Object> announcement(AnnouncementItem item) {
    Map<String, Object> value = new LinkedHashMap<>();
    put(value, "title", item.getTitle());
    put(value, "type", item.getType());
    put(value, "date", item.getDate());
    putSafeUrl(value, "url", item.getUrl());
    return value;
  }

  private Map<String, Object> report(ResearchReport item) {
    Map<String, Object> value = new LinkedHashMap<>();
    put(value, "title", item.getTitle());
    put(value, "stockName", item.getStockName());
    put(value, "stockCode", item.getStockCode());
    put(value, "orgSName", item.getOrgSName());
    put(value, "publishDate", item.getPublishDate());
    put(value, "emRatingName", item.getEmRatingName());
    put(value, "researcher", item.getResearcher());
    put(value, "industry", item.getIndustry());
    putSafeUrl(value, "encodeUrl", item.getEncodeUrl());
    return value;
  }

  private Map<String, Object> news(MarketNewsItem item) {
    Map<String, Object> value = new LinkedHashMap<>();
    put(value, "title", item.getTitle());
    put(value, "content", item.getContent());
    put(value, "time", item.getTime());
    put(value, "source", item.getSource());
    putSafeUrl(value, "url", item.getUrl());
    return value;
  }

  private <T> List<T> items(Object value, Class<T> type) {
    if (!(value instanceof List<?> list)) {
      return List.of();
    }
    return list.stream().filter(type::isInstance).map(type::cast).toList();
  }

  private void put(Map<String, Object> target, String key, String value) {
    if (value != null && !value.isBlank()) {
      target.put(key, value);
    }
  }

  private void putSafeUrl(Map<String, Object> target, String key, String rawUrl) {
    String safeUrl = safeHttpUrl(rawUrl);
    if (safeUrl != null) {
      target.put(key, safeUrl);
    }
  }

  private String safeHttpUrl(String rawUrl) {
    if (rawUrl == null || rawUrl.isBlank()) {
      return null;
    }
    try {
      URI uri = URI.create(rawUrl.trim());
      String scheme = uri.getScheme();
      if (scheme == null) {
        return null;
      }
      String normalizedScheme = scheme.toLowerCase(Locale.ROOT);
      return uri.isAbsolute() && uri.getHost() != null
          && ("http".equals(normalizedScheme) || "https".equals(normalizedScheme))
          ? uri.toString()
          : null;
    } catch (IllegalArgumentException exception) {
      return null;
    }
  }
}
