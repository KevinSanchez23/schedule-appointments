package com.scheduleappointments.scheduling;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class UserEventListener {

    /** This service's copy of the event user-service publishes. */
    public record UserEvent(UUID eventId, String type, UUID userId, String name, String email, String role) {
    }

    private final KnownUserRepository users;

    public UserEventListener(KnownUserRepository users) {
        this.users = users;
    }

    @KafkaListener(topics = KafkaConfig.USER_EVENTS)
    public void on(UserEvent event) {
        if ("UserRegistered".equals(event.type())) {
            // save() is an upsert by id, so a redelivered event is harmless
            users.save(new KnownUser(event.userId(), event.name(), event.email(), event.role()));
        }
    }
}
