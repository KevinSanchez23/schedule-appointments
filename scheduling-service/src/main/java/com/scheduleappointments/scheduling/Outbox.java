package com.scheduleappointments.scheduling;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Saves an event to be published. Must run inside the transaction of the change it describes. */
@Component
public class Outbox {

    private final OutboxRepository repository;
    private final JsonMapper json;

    public Outbox(OutboxRepository repository, JsonMapper json) {
        this.repository = repository;
        this.json = json;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void add(String topic, String key, Object event) {
        repository.save(new OutboxEvent(topic, key, json.writeValueAsString(event)));
    }
}
