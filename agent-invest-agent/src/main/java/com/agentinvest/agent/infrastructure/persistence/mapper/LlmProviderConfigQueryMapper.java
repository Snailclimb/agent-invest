package com.agentinvest.agent.infrastructure.persistence.mapper;

import java.util.List;

public interface LlmProviderConfigQueryMapper {

    List<ProviderConfigRow> selectActiveProviders();

    record ProviderConfigRow(
            String providerId,
            String modelName,
            String apiKey,
            String baseUrl,
            Double temperature,
            Integer maxTokens
    ) {}
}
