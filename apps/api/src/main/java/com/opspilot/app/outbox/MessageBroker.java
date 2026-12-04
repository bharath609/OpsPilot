package com.opspilot.app.outbox;

import com.opspilot.common.outbox.OutboxEvent;

/** Transport abstraction. The relay is the only component that publishes. */
public interface MessageBroker {

    void publish(OutboxEvent event);
}
