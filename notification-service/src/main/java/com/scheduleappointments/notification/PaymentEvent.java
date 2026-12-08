package com.scheduleappointments.notification;

import java.util.UUID;

/** This service's copy of the event billing-service publishes. */
public record PaymentEvent(UUID eventId, String type, UUID invoiceId, UUID appointmentId, UUID clientId,
                           String clientName, String clientEmail, long amountCents, String currency) {
}
