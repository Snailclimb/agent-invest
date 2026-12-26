package com.agentinvest.alert;

import com.agentinvest.alert.entity.AlertRuleEntity;
import com.agentinvest.alert.mapper.AlertRuleMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AlertRuleServiceTest {

    @BeforeAll
    static void initializeTableMetadata() {
        MapperBuilderAssistant assistant =
                new MapperBuilderAssistant(new MybatisConfiguration(), "AlertRuleServiceTest");
        assistant.setCurrentNamespace(AlertRuleMapper.class.getName());
        TableInfoHelper.initTableInfo(assistant, AlertRuleEntity.class);
    }

    @Test
    void markTriggeredIfEligible_matchesTheEvaluatedRuleVersion() {
        AlertRuleMapper mapper = mock(AlertRuleMapper.class);
        TestableAlertRuleService service = new TestableAlertRuleService(mapper);
        AlertRuleEntity rule = rule(false);
        rule.setUpdatedAt(LocalDateTime.of(2025, 5, 7, 9, 59));
        LocalDateTime now = LocalDateTime.of(2025, 5, 7, 10, 0);
        when(mapper.update(isNull(), org.mockito.ArgumentMatchers.<Wrapper<AlertRuleEntity>>any()))
                .thenReturn(1);

        boolean updated = service.markTriggeredIfEligible(rule, new BigDecimal("101"), now);

        assertThat(updated).isTrue();
        LambdaUpdateWrapper<AlertRuleEntity> wrapper = captureWrapper(mapper);
        assertThat(wrapper.getSqlSegment())
                .contains("updated_at =")
                .contains("triggered =");
        assertThat(wrapper.getParamNameValuePairs()).containsValue(rule.getUpdatedAt());
    }

    @Test
    void markTriggeredIfEligible_rejectsRuleWithoutPersistedVersion() {
        AlertRuleMapper mapper = mock(AlertRuleMapper.class);
        TestableAlertRuleService service = new TestableAlertRuleService(mapper);
        AlertRuleEntity rule = rule(true);
        rule.setUpdatedAt(null);
        LocalDateTime now = LocalDateTime.of(2025, 5, 7, 10, 0);

        assertThatThrownBy(() -> service.markTriggeredIfEligible(rule, new BigDecimal("101"), now))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("updatedAt");

        verifyNoInteractions(mapper);
    }

    @Test
    void markTriggeredIfEligible_usesDefaultCooldownForRepeatableRule() {
        AlertRuleMapper mapper = mock(AlertRuleMapper.class);
        TestableAlertRuleService service = new TestableAlertRuleService(mapper);
        AlertRuleEntity rule = rule(true);
        rule.setUpdatedAt(LocalDateTime.of(2025, 5, 7, 9, 0));
        rule.setCooldownMinutes(null);
        LocalDateTime now = LocalDateTime.of(2025, 5, 7, 10, 0);
        when(mapper.update(isNull(), org.mockito.ArgumentMatchers.<Wrapper<AlertRuleEntity>>any()))
                .thenReturn(1);

        assertThat(service.markTriggeredIfEligible(rule, new BigDecimal("101"), now)).isTrue();

        LambdaUpdateWrapper<AlertRuleEntity> wrapper = captureWrapper(mapper);
        assertThat(wrapper.getSqlSegment())
                .contains("triggered_at <=");
        assertThat(wrapper.getParamNameValuePairs()).containsValue(now.minusMinutes(30));
    }

    @Test
    void defaultCooldown_isPublishedAsTheSingleSharedDefault() throws NoSuchFieldException {
        int modifiers = AlertRuleEntity.class
                .getDeclaredField("DEFAULT_COOLDOWN_MINUTES")
                .getModifiers();

        assertThat(Modifier.isPublic(modifiers)).isTrue();
        assertThat(Modifier.isStatic(modifiers)).isTrue();
        assertThat(Modifier.isFinal(modifiers)).isTrue();
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private LambdaUpdateWrapper<AlertRuleEntity> captureWrapper(AlertRuleMapper mapper) {
        ArgumentCaptor<Wrapper<AlertRuleEntity>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).update(isNull(), captor.capture());
        return (LambdaUpdateWrapper<AlertRuleEntity>) captor.getValue();
    }

    private AlertRuleEntity rule(boolean repeatable) {
        AlertRuleEntity rule = new AlertRuleEntity();
        rule.setId(7L);
        rule.setRepeatable(repeatable);
        return rule;
    }

    private static final class TestableAlertRuleService extends AlertRuleService {

        private TestableAlertRuleService(AlertRuleMapper mapper) {
            this.baseMapper = mapper;
        }
    }
}
