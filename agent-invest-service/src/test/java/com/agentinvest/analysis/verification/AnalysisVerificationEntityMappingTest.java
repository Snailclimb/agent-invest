package com.agentinvest.analysis.verification;

import com.agentinvest.analysis.verification.entity.AnalysisVerificationEntity;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class AnalysisVerificationEntityMappingTest {

    @Test
    void errorMessage_allowsExplicitNullUpdatesAfterVerificationSucceeds() throws NoSuchFieldException {
        TableField mapping = AnalysisVerificationEntity.class
                .getDeclaredField("errorMessage")
                .getAnnotation(TableField.class);

        assertNotNull(mapping);
        assertEquals(FieldStrategy.ALWAYS, mapping.updateStrategy());
    }
}
