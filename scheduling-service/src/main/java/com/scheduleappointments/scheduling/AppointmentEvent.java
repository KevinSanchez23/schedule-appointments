package com.scheduleappointments.scheduling;

import java.time.Instant;
import java.util.UUID;

/**
 * Published to the "appointment-events" topic. Consumers keep their own copy of this record.
 * Carries the client's name and email so consumers don't need to look the user up.
 */
public record AppointmentEvent(String type, UUID appointmentId, UUID professionalId, UUID clientId,
                               String clientName, String clientEmail, Instant startsAt, Instant endsAt) {

    public static final String TOPIC = "appointment-events";
    public static final String BOOKED = "AppointmentBooked";
    public static final String CANCELLED = "AppointmentCancelled";

    /** client may be null for appointments booked before users existed (phase 2). */
    static AppointmentEvent of(String type, Appointment a, KnownUser client) {
        return new AppointmentEvent(type, a.getId(), a.getProfessionalId(), a.getClientId(),
                client == null ? null : client.getName(), client == null ? null : client.getEmail(),
                a.getStartsAt(), a.getEndsAt());
    }
}
