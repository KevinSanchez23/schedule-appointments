package com.scheduleappointments.billing;

import org.springframework.stereotype.Component;

import java.util.UUID;

/** Simulated card processor. */
// shortcut: no real provider; emails starting with "declined" are refused so failures are easy to try out.
// Replace with a real provider's SDK (in test mode first) when payments become real.
@Component
public class PaymentGateway {

    /**
     * idempotencyKey: real providers accept one so that retrying the same charge never charges twice.
     * We pass the appointment id, since each appointment is charged once.
     */
    public boolean charge(UUID idempotencyKey, String clientEmail, long amountCents, String currency) {
        return clientEmail != null && !clientEmail.startsWith("declined");
    }
}
