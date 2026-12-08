package com.scheduleappointments.notification;

import org.junit.jupiter.api.Test;
import org.springframework.mail.SimpleMailMessage;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaymentEmailListenerTest {

    private static PaymentEvent event(String type, long cents) {
        return new PaymentEvent(UUID.randomUUID(), type, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "Ana", "ana@example.com", cents, "USD");
    }

    @Test
    void successfulPaymentShowsTheAmountWithTwoDecimals() {
        SimpleMailMessage email = PaymentEmailListener.toEmail(event("PaymentSucceeded", 7505));

        assertEquals("Payment received", email.getSubject());
        assertArrayEquals(new String[]{"ana@example.com"}, email.getTo());
        assertTrue(email.getText().contains("We charged 75.05 USD"));
    }

    @Test
    void failedPaymentSaysTheAppointmentWasCancelled() {
        SimpleMailMessage email = PaymentEmailListener.toEmail(event("PaymentFailed", 5000));

        assertEquals("Payment failed", email.getSubject());
        assertTrue(email.getText().contains("could not charge 50.00 USD, so your appointment was cancelled"));
    }

    @Test
    void refundShowsTheAmountGivenBack() {
        SimpleMailMessage email = PaymentEmailListener.toEmail(event("PaymentRefunded", 7500));

        assertEquals("Refund issued", email.getSubject());
        assertTrue(email.getText().contains("we refunded 75.00 USD"));
    }

    @Test
    void unknownTypeIsIgnored() {
        assertNull(PaymentEmailListener.toEmail(event("SomethingElse", 100)));
    }
}
