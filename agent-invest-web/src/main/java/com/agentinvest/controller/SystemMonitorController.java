package com.agentinvest.controller;

import com.agentinvest.common.result.Result;
import com.agentinvest.common.util.StpUtils;
import com.agentinvest.monitor.InfrastructureMonitorService;
import com.agentinvest.monitor.MonitorSnapshotLimiter;
import com.agentinvest.monitor.RuntimeMonitorService;
import com.agentinvest.vo.monitor.MonitorOverviewVO;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/system/monitor")
@RequiredArgsConstructor
public class SystemMonitorController {
    private final InfrastructureMonitorService monitorService;
    private final MonitorSnapshotLimiter snapshotLimiter;
    private final RuntimeMonitorService runtimeMonitor;

    @GetMapping("/overview")
    public ResponseEntity<Result<MonitorOverviewVO>> overview() {
        StpUtils.requireLogin();
        StpUtils.requireAdmin();
        snapshotLimiter.admit(StpUtils.getUserId());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Result.success(MonitorOverviewVO.from(monitorService.snapshot(), runtimeMonitor.snapshot())));
    }
}
