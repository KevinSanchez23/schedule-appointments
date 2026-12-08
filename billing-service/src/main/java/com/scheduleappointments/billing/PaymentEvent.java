package com.scheduleappointments.billing;

import java.util.UUID;

/** Published to the "billing-events" topic. Consumers keep their own copy of this record. */
public record PaymentEvent(UUID eventId, String type, UUID invoiceId, UUID appointmentId, UUID clientId,
                           String clientName, String clientEmail, long amountCents, String currency) {

    public static final String TOPIC = "billing-events";
    public static final String SUCCEEDED = "PaymentSucceeded";
    public static final String FAILED = "PaymentFailed";
    public static final String REFUNDED = "PaymentRefunded";

    static PaymentEvent of(Invoice i) {
        String type = switch (i.getStatus()) {
            case PAID -> SUCCEEDED;
            case PAYMENT_FAILED -> FAILED;
            case REFUNDED -> REFUNDED;
        };
        return new PaymentEvent(UUID.randomUUID(), type, i.getId(), i.getAppointmentId(), i.getClientId(),
                i.getClientName(), i.getClientEmail(), i.getAmountCents(), i.getCurrency());
    }
}
