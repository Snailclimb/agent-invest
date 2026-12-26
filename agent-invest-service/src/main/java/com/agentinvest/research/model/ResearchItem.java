package com.agentinvest.research.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ResearchItem {

    private String source;

    private String title;

    private String summary;

    private String url;

    private LocalDateTime publishedAt;

    private LocalDateTime fetchedAt;

    private String rawPayload;
}
