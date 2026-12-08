package com.scheduleappointments.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;

/**
 * Published events are only kept for a while (to see what was sent), otherwise outbox_event grows forever.
 * Pending events are never deleted, however old: they still have to reach Kafka.
 */
@ConditionalOnProperty(name = "outbox.cleanup.enabled", matchIfMissing = true)
public class OutboxCleanup {

    private static final Logger log = LoggerFactory.getLogger(OutboxCleanup.class);

    private final OutboxRepository repository;
    private final Duration retention;

    public OutboxCleanup(OutboxRepository repository, @Value("${outbox.cleanup.retention:7d}") Duration retention) {
        this.repository = repository;
        this.retention = retention;
    }

    // No JobLock: two instances deleting the same rows at once is harmless
    @Scheduled(fixedDelayString = "${outbox.cleanup.interval:1h}")
    @Transactional
    public void deleteOldPublishedEvents() {
        int deleted = repository.deletePublishedBefore(Instant.now().minus(retention));
        if (deleted > 0) {
            log.info("Deleted {} outbox events published more than {} ago", deleted, retention);
        }
    }
}
