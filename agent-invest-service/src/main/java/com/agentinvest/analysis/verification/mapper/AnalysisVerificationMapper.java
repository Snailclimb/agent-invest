package com.agentinvest.analysis.verification.mapper;

import com.agentinvest.analysis.verification.entity.AnalysisVerificationEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;

public interface AnalysisVerificationMapper extends BaseMapper<AnalysisVerificationEntity> {
    int updateResultIfCurrent(@Param("result") AnalysisVerificationEntity result,
                              @Param("expectedStatus") String expectedStatus,
                              @Param("expectedVersion") Long expectedVersion);
}
