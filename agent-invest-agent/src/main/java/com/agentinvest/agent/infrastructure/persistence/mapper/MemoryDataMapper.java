package com.agentinvest.agent.infrastructure.persistence.mapper;

import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface MemoryDataMapper {

    boolean isEligibleDecisionSource(@Param("userId") Long userId, @Param("stockCode") String stockCode,
                                     @Param("sessionId") String sessionId);

    List<String> recallKeyFacts(
            @Param("userId") Long userId,
            @Param("stockCode") String stockCode,
            @Param("query") String query,
            @Param("limit") Integer limit
    );

    List<String> recallSemanticKeyFacts(
            @Param("userId") Long userId,
            @Param("stockCode") String stockCode,
            @Param("embeddingLiteral") String embeddingLiteral,
            @Param("limit") Integer limit
    );

    List<String> loadSummary(@Param("userId") Long userId, @Param("stockCode") String stockCode);

    int insertRecentRound(
            @Param("userId") Long userId,
            @Param("stockCode") String stockCode,
            @Param("roundNumber") Integer roundNumber,
            @Param("sessionId") String sessionId,
            @Param("agentRole") String agentRole,
            @Param("coreThesis") String coreThesis,
            @Param("fullOutput") String fullOutput,
            @Param("createdAt") LocalDateTime createdAt
    );

    int cleanupRecentRounds(
            @Param("userId") Long userId,
            @Param("stockCode") String stockCode,
            @Param("keep") Integer keep
    );

    int insertKeyFactWithEmbedding(
            @Param("userId") Long userId,
            @Param("stockCode") String stockCode,
            @Param("content") String content,
            @Param("type") String type,
            @Param("sourceAgent") String sourceAgent,
            @Param("sourceSession") String sourceSession,
            @Param("importanceScore") Double importanceScore,
            @Param("embeddingLiteral") String embeddingLiteral,
            @Param("createdAt") LocalDateTime createdAt
    );

    int insertKeyFact(
            @Param("userId") Long userId,
            @Param("stockCode") String stockCode,
            @Param("content") String content,
            @Param("type") String type,
            @Param("sourceAgent") String sourceAgent,
            @Param("sourceSession") String sourceSession,
            @Param("importanceScore") Double importanceScore,
            @Param("createdAt") LocalDateTime createdAt
    );

    int cleanupKeyFacts(
            @Param("userId") Long userId,
            @Param("stockCode") String stockCode,
            @Param("keep") Integer keep
    );

    Integer countKeyFacts(@Param("userId") Long userId, @Param("stockCode") String stockCode);

    Integer countRecentRounds(@Param("userId") Long userId, @Param("stockCode") String stockCode);

    int upsertMemory(
            @Param("userId") Long userId,
            @Param("stockCode") String stockCode,
            @Param("summary") String summary,
            @Param("keyFactsCount") Integer keyFactsCount,
            @Param("roundsCount") Integer roundsCount,
            @Param("updatedAt") LocalDateTime updatedAt
    );

    Integer countEmbeddingColumn();
}
