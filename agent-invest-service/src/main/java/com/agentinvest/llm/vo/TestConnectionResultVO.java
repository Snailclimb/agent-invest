package com.agentinvest.llm.vo;

import lombok.Data;

/**
 * 测试连接结果
 */
@Data
public class TestConnectionResultVO {

    /**
     * 是否成功
     */
    private Boolean successFlag;

    /**
     * 结果消息
     */
    private String message;

    /**
     * 创建成功结果
     */
    public static TestConnectionResultVO success(String message) {
        TestConnectionResultVO result = new TestConnectionResultVO();
        result.setSuccessFlag(true);
        result.setMessage(message);
        return result;
    }

    /**
     * 创建失败结果
     */
    public static TestConnectionResultVO fail(String message) {
        TestConnectionResultVO result = new TestConnectionResultVO();
        result.setSuccessFlag(false);
        result.setMessage(message);
        return result;
    }
}
