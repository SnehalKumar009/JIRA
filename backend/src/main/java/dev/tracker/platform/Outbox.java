package dev.tracker.platform;

import java.util.Map;
import java.util.UUID;

/**
 * Records a side effect to perform later, in the caller's transaction (ADR-0007): it is kept if and
 * only if the change that caused it commits. Consumers (notifications, webhooks) arrive in P1.
 */
public interface Outbox {

    void publish(String eventType, String aggregateType, UUID aggregateId, Map<String, ?> payload);
}
