package com.agentinvest.news.vo;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor(staticName = "of")
public class NewsSearchTestResultVO {

    private Boolean success;

    private String message;

    private Integer resultCount;
}
