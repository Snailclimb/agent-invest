package com.agentinvest.research.workbench;

import com.agentinvest.research.workbench.mapper.ResearchSectionAssembler;
import com.agentinvest.research.workbench.model.ResearchFailureType;
import com.agentinvest.research.workbench.model.ResearchSection;
import com.agentinvest.research.workbench.model.ResearchSectionStatus;
import com.agentinvest.research.workbench.model.ResearchSourceResult;
import com.agentinvest.research.workbench.model.ResearchSourceStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ResearchSectionAssemblerTest {

  private final ResearchSectionAssembler assembler = new ResearchSectionAssembler();

  @Test
  void assemble_returnsEmptyOnlyWhenEverySourceSucceededWithoutData() {
    ResearchSourceResult empty = source("financials", ResearchSourceStatus.EMPTY, List.of(), null);

    ResearchSection section = assembler.assemble(List.of(empty), List.of());

    assertThat(section.status()).isEqualTo(ResearchSectionStatus.EMPTY);
  }

  @Test
  void assemble_returnsDegradedWhenUsableDataAndFailureCoexist() {
    ResearchSourceResult success = source(
        "stock-basic", ResearchSourceStatus.SUCCESS, Map.of("name", "贵州茅台"), null);
    ResearchSourceResult failure = source(
        "concepts", ResearchSourceStatus.FAILED, null, ResearchFailureType.UPSTREAM);

    ResearchSection section = assembler.assemble(
        List.of(success, failure), Map.of("basic", success.data()));

    assertThat(section.status()).isEqualTo(ResearchSectionStatus.DEGRADED);
    assertThat(section.data()).isEqualTo(Map.of("basic", success.data()));
  }

  @Test
  void assemble_returnsFailedWhenNoUsableDataAndAnySourceFailed() {
    ResearchSourceResult empty = source("announcements", ResearchSourceStatus.EMPTY, List.of(), null);
    ResearchSourceResult failure = source(
        "news", ResearchSourceStatus.FAILED, null, ResearchFailureType.TIMEOUT);

    ResearchSection section = assembler.assemble(
        List.of(empty, failure), Map.of("announcements", List.of()));

    assertThat(section.status()).isEqualTo(ResearchSectionStatus.FAILED);
  }

  private ResearchSourceResult source(
      String name,
      ResearchSourceStatus status,
      Object data,
      ResearchFailureType failureType) {
    return new ResearchSourceResult(
        name,
        status,
        name + ":test",
        Instant.parse("2026-07-11T02:30:00Z"),
        10L,
        false,
        failureType,
        status == ResearchSourceStatus.FAILED ? "failed" : "OK",
        data);
  }
}
