package com.scheduleappointments.scheduling;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.Map;

/** Saves an event to be published. Must run inside the transaction of the change it describes. */
@Component
public class Outbox {

    private final OutboxRepository repository;
    private final JsonMapper json;
    private final Tracer tracer;
    private final Propagator propagator;

    public Outbox(OutboxRepository repository, JsonMapper json,
                  ObjectProvider<Tracer> tracer, ObjectProvider<Propagator> propagator) {
        this.repository = repository;
        this.json = json;
        // NOOP when tracing is off (e.g. in tests)
        this.tracer = tracer.getIfAvailable(() -> Tracer.NOOP);
        this.propagator = propagator.getIfAvailable(() -> Propagator.NOOP);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void add(String topic, String key, Object event) {
        repository.save(new OutboxEvent(topic, key, json.writeValueAsString(event), currentTraceParent()));
    }

    /** The current trace as a W3C "traceparent" value, so OutboxRelay can continue it later from another thread. */
    private String currentTraceParent() {
        Span span = tracer.currentSpan();
        if (span == null) {
            return null;
        }
        Map<String, String> headers = new HashMap<>();
        propagator.inject(span.context(), headers, Map::put);
        return headers.get("traceparent");
    }
}
