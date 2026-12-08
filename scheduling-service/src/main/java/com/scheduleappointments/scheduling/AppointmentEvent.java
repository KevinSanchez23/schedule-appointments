package com.scheduleappointments.scheduling;

import java.time.Instant;
import java.util.UUID;

/** Published to the "appointment-events" topic. Consumers keep their own copy of this record. */
public record AppointmentEvent(String type, UUID appointmentId, UUID professionalId, UUID clientId,
                               Instant startsAt, Instant endsAt) {

    public static final String TOPIC = "appointment-events";
    public static final String BOOKED = "AppointmentBooked";
    public static final String CANCELLED = "AppointmentCancelled";

    static AppointmentEvent of(String type, Appointment a) {
        return new AppointmentEvent(type, a.getId(), a.getProfessionalId(), a.getClientId(), a.getStartsAt(), a.getEndsAt());
    }
}
