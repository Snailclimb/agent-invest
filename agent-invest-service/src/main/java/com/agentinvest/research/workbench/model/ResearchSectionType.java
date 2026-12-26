package com.agentinvest.research.workbench.model;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/** 工作台可查询分区。 */
public enum ResearchSectionType {
  QUOTE("quote"),
  PROFILE("profile"),
  PROFILE_BASIC("profile-basic"),
  PROFILE_CONCEPTS("profile-concepts"),
  FINANCIALS("financials"),
  FUND_FLOW("fund-flow"),
  OWNERSHIP("ownership"),
  EVENTS("events");

  private final String apiValue;

  ResearchSectionType(String apiValue) {
    this.apiValue = apiValue;
  }

  public String apiValue() {
    return apiValue;
  }

  /** 解析逗号分隔的 API 分区列表，缺省时返回行情分区。 */
  public static Set<ResearchSectionType> parse(String rawSections) {
    if (rawSections == null || rawSections.isBlank()) {
      return Set.of(QUOTE);
    }
    Set<ResearchSectionType> sections = new LinkedHashSet<>();
    Arrays.stream(rawSections.split(","))
        .map(String::trim)
        .filter(value -> !value.isBlank())
        .map(ResearchSectionType::fromApiValue)
        .forEach(sections::add);
    if (sections.isEmpty()) {
      return Set.of(QUOTE);
    }
    return Set.copyOf(sections);
  }

  private static ResearchSectionType fromApiValue(String value) {
    String normalized = value.toLowerCase(Locale.ROOT);
    return Arrays.stream(values())
        .filter(section -> section.apiValue.equals(normalized))
        .findFirst()
        .orElseThrow(() -> new IllegalArgumentException("不支持的研究分区: " + value));
  }
}
