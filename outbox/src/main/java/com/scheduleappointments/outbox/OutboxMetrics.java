package com.scheduleappointments.outbox;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;

/**
 * outbox_events_pending on /actuator/prometheus: events not yet sent to Kafka. Near zero normally;
 * if it keeps growing, the relay is stuck (Kafka down, or an event that can't be sent).
 */
public class OutboxMetrics implements MeterBinder {

    private final OutboxRepository repository;

    public OutboxMetrics(OutboxRepository repository) {
        this.repository = repository;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        // read on each scrape; cheap thanks to the partial index on unpublished events
        Gauge.builder("outbox.events.pending", repository, OutboxRepository::countByPublishedAtIsNull)
                .description("Outbox events waiting to be sent to Kafka")
                .register(registry);
    }
}
