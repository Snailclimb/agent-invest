package com.agentinvest.alert;

import com.agentinvest.alert.entity.AlertEventEntity;
import com.agentinvest.alert.mapper.AlertEventMapper;
import com.agentinvest.common.exception.BusinessException;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AlertEventServiceTest {

    @BeforeAll
    static void initializeTableMetadata() {
        MapperBuilderAssistant assistant =
                new MapperBuilderAssistant(new MybatisConfiguration(), "AlertEventServiceTest");
        assistant.setCurrentNamespace(AlertEventMapper.class.getName());
        TableInfoHelper.initTableInfo(assistant, AlertEventEntity.class);
    }

    @Test
    void claimDeliveryRetry_matchesRetrySnapshotAndMovesLeaseAtomically() {
        AlertEventMapper mapper = mock(AlertEventMapper.class);
        TestableAlertEventService service = new TestableAlertEventService(mapper);
        AlertEventEntity event = new AlertEventEntity();
        event.setId(99L);
        event.setDelivered(false);
        event.setDeliveryRetryable(true);
        event.setDeliveryRetryCount(0);
        event.setNextDeliveryRetryAt(null);
        LocalDateTime leaseUntil = LocalDateTime.of(2025, 5, 7, 10, 5);
        when(mapper.update(isNull(), org.mockito.ArgumentMatchers.<Wrapper<AlertEventEntity>>any()))
                .thenReturn(1);

        assertThat(service.claimDeliveryRetry(event, leaseUntil, 3)).isTrue();

        LambdaUpdateWrapper<AlertEventEntity> wrapper = captureWrapper(mapper);
        assertThat(wrapper.getSqlSegment())
                .contains("delivery_retryable")
                .contains("delivery_retry_count")
                .contains("next_delivery_retry_at IS NULL");
        assertThat(event.getDeliveryRetryCount()).isEqualTo(1);
        assertThat(event.getNextDeliveryRetryAt()).isEqualTo(leaseUntil);
    }

    @Test
    void listDueDeliveryRetries_limitsQueryToRetryableRuleEvents() {
        AlertEventMapper mapper = mock(AlertEventMapper.class);
        TestableAlertEventService service = new TestableAlertEventService(mapper);
        AlertEventEntity event = new AlertEventEntity();
        when(mapper.selectList(org.mockito.ArgumentMatchers.<Wrapper<AlertEventEntity>>any()))
                .thenReturn(List.of(event));
        LocalDateTime now = LocalDateTime.of(2025, 5, 7, 10, 0);

        assertThat(service.listDueDeliveryRetries(now, now.minusMinutes(1), 3, 50))
                .containsExactly(event);

        LambdaQueryWrapper<AlertEventEntity> wrapper = captureQueryWrapper(mapper);
        assertThat(wrapper.getSqlSegment())
                .contains("rule_id IS NOT NULL")
                .contains("delivered")
                .contains("delivery_retryable")
                .contains("delivery_retry_count")
                .contains("next_delivery_retry_at");
    }

    @Test
    void claimDeliveryRetry_rejectsNonRetryableEventBeforeDatabaseCall() {
        AlertEventMapper mapper = mock(AlertEventMapper.class);
        TestableAlertEventService service = new TestableAlertEventService(mapper);
        AlertEventEntity event = new AlertEventEntity();
        event.setId(99L);
        event.setDelivered(false);
        event.setDeliveryRetryable(false);
        event.setDeliveryRetryCount(0);

        assertThat(service.claimDeliveryRetry(
                event, LocalDateTime.of(2025, 5, 7, 10, 5), 3)).isFalse();

        verifyNoInteractions(mapper);
    }

    @Test
    void claimDeliveryRetry_matchesExistingLeaseAndPreservesSnapshotWhenClaimFails() {
        AlertEventMapper mapper = mock(AlertEventMapper.class);
        TestableAlertEventService service = new TestableAlertEventService(mapper);
        AlertEventEntity event = new AlertEventEntity();
        event.setId(99L);
        event.setDelivered(false);
        event.setDeliveryRetryable(true);
        event.setDeliveryRetryCount(1);
        LocalDateTime previousLease = LocalDateTime.of(2025, 5, 7, 9, 59);
        LocalDateTime leaseUntil = LocalDateTime.of(2025, 5, 7, 10, 5);
        event.setNextDeliveryRetryAt(previousLease);
        when(mapper.update(isNull(), org.mockito.ArgumentMatchers.<Wrapper<AlertEventEntity>>any()))
                .thenReturn(0);

        assertThat(service.claimDeliveryRetry(event, leaseUntil, 3)).isFalse();

        LambdaUpdateWrapper<AlertEventEntity> wrapper = captureWrapper(mapper);
        assertThat(wrapper.getSqlSegment()).contains("next_delivery_retry_at =");
        assertThat(wrapper.getParamNameValuePairs()).containsValue(previousLease);
        assertThat(event.getDeliveryRetryCount()).isEqualTo(1);
        assertThat(event.getNextDeliveryRetryAt()).isEqualTo(previousLease);
    }

    @Test
    void rescheduleDeliveryRetry_updatesRetryStateSnapshot() {
        AlertEventMapper mapper = mock(AlertEventMapper.class);
        TestableAlertEventService service = new TestableAlertEventService(mapper);
        AlertEventEntity event = new AlertEventEntity();
        event.setId(99L);
        event.setDelivered(false);
        event.setDeliveryRetryable(true);
        event.setDeliveryRetryCount(1);
        LocalDateTime nextRetryAt = LocalDateTime.of(2025, 5, 7, 10, 1);
        when(mapper.update(isNull(), org.mockito.ArgumentMatchers.<Wrapper<AlertEventEntity>>any()))
                .thenReturn(1);

        assertThat(service.rescheduleDeliveryRetry(event, nextRetryAt, true)).isTrue();

        assertThat(event.getDeliveryRetryable()).isTrue();
        assertThat(event.getNextDeliveryRetryAt()).isEqualTo(nextRetryAt);
    }

    @Test
    void deleteOwnedEvent_deletesOnlyTheCurrentUsersRecord() {
        AlertEventMapper mapper = mock(AlertEventMapper.class);
        TestableAlertEventService service = new TestableAlertEventService(mapper);
        when(mapper.deleteOwnedById(42L, 99L)).thenReturn(1);

        service.deleteOwnedEvent(99L, 42L);

        verify(mapper).deleteOwnedById(42L, 99L);
    }

    @Test
    void deleteOwnedEvent_hidesMissingOrOtherUsersRecord() {
        AlertEventMapper mapper = mock(AlertEventMapper.class);
        TestableAlertEventService service = new TestableAlertEventService(mapper);
        when(mapper.deleteOwnedById(42L, 99L)).thenReturn(0);

        assertThatThrownBy(() -> service.deleteOwnedEvent(99L, 42L))
                .isInstanceOf(BusinessException.class)
                .hasMessage("通知记录不存在");
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private LambdaUpdateWrapper<AlertEventEntity> captureWrapper(AlertEventMapper mapper) {
        ArgumentCaptor<Wrapper<AlertEventEntity>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).update(isNull(), captor.capture());
        return (LambdaUpdateWrapper<AlertEventEntity>) captor.getValue();
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private LambdaQueryWrapper<AlertEventEntity> captureQueryWrapper(AlertEventMapper mapper) {
        ArgumentCaptor<Wrapper<AlertEventEntity>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectList(captor.capture());
        return (LambdaQueryWrapper<AlertEventEntity>) captor.getValue();
    }

    private static final class TestableAlertEventService extends AlertEventService {

        private TestableAlertEventService(AlertEventMapper mapper) {
            this.baseMapper = mapper;
        }
    }
}
