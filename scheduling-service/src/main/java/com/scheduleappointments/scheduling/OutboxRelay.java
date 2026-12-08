package com.scheduleappointments.scheduling;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.concurrent.TimeUnit;

/**
 * Sends pending outbox events to Kafka in order. Delivery is at-least-once: if the app dies after sending
 * but before marking an event as published, it is sent again, so consumers must be idempotent.
 */
// shortcut: assumes a single instance of the service; with several, add row locking (FOR UPDATE SKIP LOCKED)
@Component
@ConditionalOnProperty(name = "outbox.relay.enabled", matchIfMissing = true)
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxRepository repository;
    private final KafkaTemplate<String, String> kafka;

    public OutboxRelay(OutboxRepository repository, KafkaTemplate<String, String> kafka) {
        this.repository = repository;
        this.kafka = kafka;
    }

    @Scheduled(fixedDelayString = "${outbox.relay.poll-interval:500ms}")
    @Transactional
    public void publishPending() {
        for (OutboxEvent event : repository.findTop100ByPublishedAtIsNullOrderByIdAsc()) {
            try {
                kafka.send(event.getTopic(), event.getEventKey(), event.getPayload()).get(10, TimeUnit.SECONDS);
            } catch (Exception e) {
                // Stop here so later events don't overtake this one; the next run retries it
                log.warn("Could not publish outbox event {}, will retry: {}", event.getId(), e.getMessage());
                return;
            }
            event.markPublished();
        }
    }
}
