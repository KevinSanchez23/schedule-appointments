package com.scheduleappointments.outbox;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Sends pending outbox events to Kafka in order. Delivery is at-least-once: if the app dies after sending
 * but before marking an event as published, it is sent again, so consumers must be idempotent.
 *
 * With several instances only one relays at a time (JobLock). Splitting the rows between instances
 * (FOR UPDATE SKIP LOCKED) would be faster, but events of the same appointment could then be sent out of order.
 */
@ConditionalOnProperty(name = "outbox.relay.enabled", matchIfMissing = true)
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxRepository repository;
    private final JobLock lock;
    private final KafkaTemplate<String, String> kafka;
    private final Tracer tracer;
    private final Propagator propagator;

    public OutboxRelay(OutboxRepository repository, JobLock lock, KafkaTemplate<String, String> kafka,
                       ObjectProvider<Tracer> tracer, ObjectProvider<Propagator> propagator) {
        this.repository = repository;
        this.lock = lock;
        this.kafka = kafka;
        this.tracer = tracer.getIfAvailable(() -> Tracer.NOOP);
        this.propagator = propagator.getIfAvailable(() -> Propagator.NOOP);
    }

    @Scheduled(fixedDelayString = "${outbox.relay.poll-interval:500ms}")
    @Transactional
    public void publishPending() {
        if (!lock.tryAcquire("outbox-relay")) {
            return;
        }
        for (OutboxEvent event : repository.findTop100ByPublishedAtIsNullOrderByIdAsc()) {
            if (!publish(event)) {
                return; // stop here so later events don't overtake this one; the next run retries it
            }
            event.markPublished();
        }
    }

    private boolean publish(OutboxEvent event) {
        // Continue the trace of the request that created the event, so it shows up as one trace end to end
        Map<String, String> carrier = event.getTraceParent() == null ? Map.of() : Map.of("traceparent", event.getTraceParent());
        Span span = propagator.extract(carrier, Map::get).name("outbox publish " + event.getTopic()).start();
        try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
            kafka.send(event.getTopic(), event.getEventKey(), event.getPayload()).get(10, TimeUnit.SECONDS);
            return true;
        } catch (Exception e) {
            span.error(e);
            log.warn("Could not publish outbox event {}, will retry: {}", event.getId(), e.getMessage());
            return false;
        } finally {
            span.end();
        }
    }
}
