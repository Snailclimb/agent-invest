package com.agentinvest.controller;

import com.agentinvest.common.result.Result;
import com.agentinvest.common.util.StockCodeValidator;
import com.agentinvest.research.workbench.StockResearchWorkbenchService;
import com.agentinvest.research.workbench.model.ResearchSection;
import com.agentinvest.research.workbench.model.ResearchSectionType;
import com.agentinvest.research.workbench.model.ResearchSnapshot;
import com.agentinvest.vo.research.ResearchSectionVO;
import com.agentinvest.vo.research.ResearchSnapshotVO;
import com.agentinvest.vo.research.ResearchSourceVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 个股研究工作台接口。 */
@RestController
@RequiredArgsConstructor
public class ResearchWorkbenchController {

  private final StockResearchWorkbenchService workbenchService;

  @GetMapping("/api/market/stocks/{stockCode}/research-snapshot")
  public Result<ResearchSnapshotVO> getSnapshot(
      @PathVariable String stockCode,
      @RequestParam(required = false) String sections,
      @RequestParam(defaultValue = "false") boolean refresh,
      @RequestParam(defaultValue = "false") boolean background) {
    if (!StockCodeValidator.isValid(stockCode)) {
      throw new IllegalArgumentException("无效的股票代码格式: " + stockCode);
    }
    Set<ResearchSectionType> sectionTypes = ResearchSectionType.parse(sections);
    return Result.success(toVO(workbenchService.getSnapshot(stockCode, sectionTypes, refresh, background)));
  }

  private ResearchSnapshotVO toVO(ResearchSnapshot snapshot) {
    Map<String, ResearchSectionVO> sections = new LinkedHashMap<>();
    snapshot.sections().forEach((name, section) -> sections.put(name, toVO(section)));
    return new ResearchSnapshotVO(
        snapshot.stockCode(),
        snapshot.status(),
        snapshot.generatedAt(),
        Map.copyOf(sections));
  }

  private ResearchSectionVO toVO(ResearchSection section) {
    List<ResearchSourceVO> sources = section.sources().stream()
        .map(source -> new ResearchSourceVO(
            source.name(),
            source.status(),
            source.source(),
            source.fetchedAt(),
            source.elapsedMs(),
            source.stale(),
            source.failureType(),
            source.message()))
        .toList();
    return new ResearchSectionVO(section.status(), section.data(), sources);
  }
}
