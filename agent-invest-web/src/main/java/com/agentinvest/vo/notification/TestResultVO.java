package com.agentinvest.vo.notification;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class TestResultVO {
    private boolean success;
    private String message;
}
