package com.agentinvest.research.workbench;

import com.agentinvest.research.workbench.mapper.ResearchEventMapper;
import com.stock.crawler.model.AnnouncementItem;
import com.stock.crawler.model.MarketNewsItem;
import com.stock.crawler.model.ResearchReport;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ResearchEventMapperTest {

  private final ResearchEventMapper mapper = new ResearchEventMapper();

  @Test
  void toData_keepsOnlyHttpLinksWithoutMutatingSourceObjects() {
    AnnouncementItem announcement = AnnouncementItem.builder()
        .title("公告")
        .url("javascript:alert(1)")
        .build();
    ResearchReport report = new ResearchReport();
    report.setTitle("研报");
    report.setEncodeUrl("https://example.com/report");
    MarketNewsItem news = MarketNewsItem.builder()
        .title("新闻")
        .url("file:///tmp/news")
        .build();

    var data = mapper.toData(List.of(announcement), List.of(report), List.of(news));

    assertThat(data.get("announcements").getFirst()).doesNotContainKey("url");
    assertThat(data.get("reports").getFirst())
        .containsEntry("encodeUrl", "https://example.com/report");
    assertThat(data.get("news").getFirst()).doesNotContainKey("url");
    assertThat(announcement.getUrl()).isEqualTo("javascript:alert(1)");
    assertThat(news.getUrl()).isEqualTo("file:///tmp/news");
  }
}
