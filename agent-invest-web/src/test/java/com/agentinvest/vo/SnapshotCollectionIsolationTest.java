package com.agentinvest.vo;

import com.agentinvest.common.monitor.RuntimeObservations;
import com.agentinvest.research.workbench.model.ResearchSection;
import com.agentinvest.research.workbench.model.ResearchSectionStatus;
import com.agentinvest.research.workbench.model.ResearchSnapshot;
import com.agentinvest.research.workbench.model.ResearchSnapshotStatus;
import com.agentinvest.vo.monitor.MonitorOverviewVO;
import com.agentinvest.vo.research.ResearchSectionVO;
import com.agentinvest.vo.research.ResearchSnapshotVO;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SnapshotCollectionIsolationTest {
    @Test
    void researchSnapshotsPreserveSectionOrderAndDetachFromMutableInput() {
        var sections = new LinkedHashMap<String, ResearchSection>();
        var section = new ResearchSection(ResearchSectionStatus.EMPTY, null, List.of());
        sections.put("quote", section);
        sections.put("financial", section);
        var snapshot = new ResearchSnapshot("600519", ResearchSnapshotStatus.PARTIAL, null, sections);
        var responseSections = new LinkedHashMap<String, ResearchSectionVO>();
        snapshot.sections().forEach((key, value) -> responseSections.put(key,
                new ResearchSectionVO(value.status(), value.data(), List.of())));
        var response = new ResearchSnapshotVO("600519", snapshot.status(), null, responseSections);

        sections.clear();
        responseSections.clear();

        assertThat(snapshot.sections().keySet()).containsExactly("quote", "financial");
        assertThat(response.sections().keySet()).containsExactly("quote", "financial");
        assertThatThrownBy(() -> snapshot.sections().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> response.sections().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void monitoringResponseRetainsCapturedCountsAndMeasurements() {
        var counts = new LinkedHashMap<RuntimeObservations.Outcome, Long>();
        counts.put(RuntimeObservations.Outcome.SUCCESS, 2L);
        var snapshot = new RuntimeObservations.Snapshot("test", "test", "test", "ok", null, null,
                counts, null, null, 0, 0, 0, null, null);
        var measurements = new ArrayList<MonitorOverviewVO.MeasurementVO>();
        measurements.add(new MonitorOverviewVO.MeasurementVO("heap", "heap", 10.0, "bytes"));
        var resource = new MonitorOverviewVO.ResourceVO(null, measurements);
        var resources = new ArrayList<>(List.of(resource));
        var runtime = new MonitorOverviewVO.RuntimeVO(5, 1, null, null, null, List.of(), resources);

        counts.put(RuntimeObservations.Outcome.SUCCESS, 99L);
        measurements.clear();
        resources.clear();

        assertThat(snapshot.counts()).isEqualTo(Map.of(RuntimeObservations.Outcome.SUCCESS, 2L));
        assertThat(runtime.resources()).hasSize(1);
        assertThat(runtime.resources().getFirst().measurements()).hasSize(1);
        assertThatThrownBy(() -> snapshot.counts().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> resource.measurements().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
}
