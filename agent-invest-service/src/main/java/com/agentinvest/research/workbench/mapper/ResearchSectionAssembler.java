package com.agentinvest.research.workbench.mapper;

import com.agentinvest.research.workbench.model.ResearchSection;
import com.agentinvest.research.workbench.model.ResearchSectionStatus;
import com.agentinvest.research.workbench.model.ResearchSourceResult;
import com.agentinvest.research.workbench.model.ResearchSourceStatus;
import org.springframework.stereotype.Component;

import java.lang.reflect.Array;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** 将多个数据源状态归并为统一分区状态。 */
@Component
public class ResearchSectionAssembler {

  public ResearchSection assemble(List<ResearchSourceResult> sources, Object data) {
    boolean failed = sources.stream()
        .anyMatch(source -> source.status() == ResearchSourceStatus.FAILED);
    boolean usableData = hasContent(data);
    ResearchSectionStatus status;
    if (failed && !usableData) {
      status = ResearchSectionStatus.FAILED;
    } else if (failed) {
      status = ResearchSectionStatus.DEGRADED;
    } else if (!usableData) {
      status = ResearchSectionStatus.EMPTY;
    } else {
      status = ResearchSectionStatus.SUCCESS;
    }
    return new ResearchSection(status, data, List.copyOf(sources));
  }

  private boolean hasContent(Object value) {
    if (value == null) {
      return false;
    }
    if (value instanceof Collection<?> collection) {
      return !collection.isEmpty();
    }
    if (value instanceof Map<?, ?> map) {
      return map.values().stream().anyMatch(this::hasContent);
    }
    if (value.getClass().isArray()) {
      return Array.getLength(value) > 0;
    }
    return true;
  }
}
