package com.scheduleappointments.user;

import java.util.UUID;

/** Published to the "user-events" topic. Consumers keep their own copy of this record. */
public record UserEvent(UUID eventId, String type, UUID userId, String name, String email, String role) {

    public static final String TOPIC = "user-events";
    public static final String REGISTERED = "UserRegistered";

    static UserEvent registered(User u) {
        return new UserEvent(UUID.randomUUID(), REGISTERED, u.getId(), u.getName(), u.getEmail(), u.getRole().name());
    }
}
