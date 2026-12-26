package com.agentinvest.notification.event;

import com.agentinvest.notification.NotificationDispatcher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationEventListener {

    private final NotificationDispatcher dispatcher;

    @Async("notificationExecutor")
    @EventListener
    public void onNotificationEvent(NotificationEvent event) {
        log.info("notification_event_received sessionId={} status={}", event.sessionId(), event.sessionStatus());
        dispatcher.dispatch(event);
    }
}
