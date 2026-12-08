package com.scheduleappointments.billing;

import java.time.Instant;
import java.util.UUID;

/** This service's copy of the event scheduling-service publishes. Only AppointmentBooked and AppointmentCancelled matter here. */
public record AppointmentEvent(UUID eventId, String type, UUID appointmentId, UUID professionalId, UUID clientId,
                               String clientName, String clientEmail, Instant startsAt, Instant endsAt) {
}
