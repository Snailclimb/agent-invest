package com.agentinvest.monitor;

import com.agentinvest.monitor.entity.ScheduledNotificationPreferenceEntity;
import com.agentinvest.monitor.mapper.ScheduledNotificationPreferenceMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.util.Map;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ScheduledNotificationPreferenceServiceTest {

    @BeforeAll
    static void initializeTableMetadata() {
        // 纯 Mockito 测试不启动 MyBatis，显式注册 Lambda 条件所需的实体元数据。
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                ScheduledNotificationPreferenceEntity.class);
    }

    @Mock
    private ScheduledNotificationPreferenceMapper mapper;

    @Test
    @DisplayName("defaults to enabled when preference row is absent")
    void isEnabled_absentPreference_defaultsEnabled() {
        when(mapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(null);
        ScheduledNotificationPreferenceService service = new ScheduledNotificationPreferenceService(mapper);

        boolean enabled = service.isEnabled(1L, ScheduledNotificationTask.WATCHLIST_DAILY_REPORT);

        assertThat(enabled).isTrue();
    }

    @Test
    @DisplayName("upserts disabled preference")
    void setEnabled_absentPreference_insertsRow() {
        when(mapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(null);
        ScheduledNotificationPreferenceService service = new ScheduledNotificationPreferenceService(mapper);

        ScheduledNotificationPreferenceEntity saved = service.setEnabled(
                1L, ScheduledNotificationTask.WATCHLIST_RISK_SCAN, false);

        ArgumentCaptor<ScheduledNotificationPreferenceEntity> captor =
                ArgumentCaptor.forClass(ScheduledNotificationPreferenceEntity.class);
        verify(mapper).insert(captor.capture());
        assertThat(saved).isSameAs(captor.getValue());
        assertThat(captor.getValue()).satisfies(row -> {
            assertThat(row.getUserId()).isEqualTo(1L);
            assertThat(row.getTaskId()).isEqualTo("WATCHLIST_RISK_SCAN");
            assertThat(row.getEnabled()).isFalse();
        });
    }

    @Test
    @DisplayName("updates existing preference")
    void setEnabled_existingPreference_updatesRow() {
        ScheduledNotificationPreferenceEntity existing = new ScheduledNotificationPreferenceEntity();
        existing.setId(10L);
        existing.setUserId(1L);
        existing.setTaskId("WATCHLIST_DAILY_REPORT");
        existing.setEnabled(false);
        when(mapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(existing);
        ScheduledNotificationPreferenceService service = new ScheduledNotificationPreferenceService(mapper);

        ScheduledNotificationPreferenceEntity saved = service.setEnabled(
                1L, ScheduledNotificationTask.WATCHLIST_DAILY_REPORT, true);

        verify(mapper).updateById(existing);
        assertThat(saved.getId()).isEqualTo(10L);
        assertThat(saved.getEnabled()).isTrue();
    }

    @Test
    @DisplayName("returns two task preferences with missing rows defaulting to true")
    void getPreferences_missingRows_defaultEnabled() {
        ScheduledNotificationPreferenceEntity risk = new ScheduledNotificationPreferenceEntity();
        risk.setUserId(1L);
        risk.setTaskId("WATCHLIST_RISK_SCAN");
        risk.setEnabled(false);
        when(mapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(java.util.List.of(risk));
        ScheduledNotificationPreferenceService service = new ScheduledNotificationPreferenceService(mapper);

        Map<ScheduledNotificationTask, Boolean> preferences = service.getPreferences(1L);

        assertThat(preferences)
                .containsEntry(ScheduledNotificationTask.WATCHLIST_RISK_SCAN, false)
                .containsEntry(ScheduledNotificationTask.WATCHLIST_DAILY_REPORT, true);
    }
}
