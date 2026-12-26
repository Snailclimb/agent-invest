package com.agentinvest.mcp.mapper;

import com.agentinvest.mcp.entity.McpServerConfigEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

public interface McpServerConfigMapper extends BaseMapper<McpServerConfigEntity> {

    @Update("""
            UPDATE mcp_server_config
            SET allowed_tools = CASE
                    WHEN #{allowed} THEN CASE
                        WHEN COALESCE(allowed_tools, '[]'::jsonb)
                                @> jsonb_build_array(CAST(#{toolName} AS text))
                        THEN COALESCE(allowed_tools, '[]'::jsonb)
                        ELSE COALESCE(allowed_tools, '[]'::jsonb)
                                || jsonb_build_array(CAST(#{toolName} AS text))
                    END
                    ELSE COALESCE(allowed_tools, '[]'::jsonb) - CAST(#{toolName} AS text)
                END,
                updated_at = CURRENT_TIMESTAMP
            WHERE id = #{id} AND user_id = #{userId}
            """)
    int updateToolPermission(
            @Param("id") Long id,
            @Param("userId") Long userId,
            @Param("toolName") String toolName,
            @Param("allowed") boolean allowed);

    @Select("""
            SELECT EXISTS(
                SELECT 1
                FROM mcp_server_config
                WHERE id = #{id}
                  AND user_id = #{userId}
                  AND enabled = TRUE
                  AND COALESCE(allowed_tools, '[]'::jsonb)
                        @> jsonb_build_array(CAST(#{toolName} AS text))
            )
            """)
    boolean isToolAllowed(
            @Param("id") Long id,
            @Param("userId") Long userId,
            @Param("toolName") String toolName);
}
