package com.scheduleappointments.scheduling;

import java.time.Instant;
import java.util.UUID;

/**
 * Published to the "appointment-events" topic. Consumers keep their own copy of this record.
 * Carries the client's name and email so consumers don't need to look the user up.
 * eventId is unique per event, so consumers can detect redeliveries.
 */
public record AppointmentEvent(UUID eventId, String type, UUID appointmentId, UUID professionalId, UUID clientId,
                               String clientName, String clientEmail, Instant startsAt, Instant endsAt) {

    public static final String TOPIC = "appointment-events";
    public static final String BOOKED = "AppointmentBooked";
    public static final String CANCELLED = "AppointmentCancelled";
    public static final String RESCHEDULED = "AppointmentRescheduled";
    public static final String REMINDER_DUE = "AppointmentReminderDue";
    public static final String COMPLETED = "AppointmentCompleted";

    /** client may be null for appointments booked before users existed (phase 2). */
    static AppointmentEvent of(String type, Appointment a, KnownUser client) {
        return new AppointmentEvent(UUID.randomUUID(), type, a.getId(), a.getProfessionalId(), a.getClientId(),
                client == null ? null : client.getName(), client == null ? null : client.getEmail(),
                a.getStartsAt(), a.getEndsAt());
    }
}
