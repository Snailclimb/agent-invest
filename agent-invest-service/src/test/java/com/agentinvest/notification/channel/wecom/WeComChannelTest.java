package com.agentinvest.notification.channel.wecom;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WeComChannelTest {

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "null", "[]", "{}", "not-json",
            "{\"errcode\":0.5}", "{\"errcode\":false}",
            "{\"errcode\":\"0\"}", "{\"errcode\":4294967296}"
    })
    void malformedStatusCannotBeReportedAsSuccessfulDelivery(String response) {
        assertFalse(WeComChannel.parseResponse(response).success());
    }


    @Test
    void parseResponse_rejectsHttp200BusinessError() {
        assertFalse(WeComChannel.parseResponse("{\"errcode\":93000,\"errmsg\":\"invalid webhook\"}").success());
    }

    @Test
    void parseResponse_acceptsZeroErrcode() {
        assertTrue(WeComChannel.parseResponse("{\"errcode\":0,\"errmsg\":\"ok\"}").success());
    }
}
