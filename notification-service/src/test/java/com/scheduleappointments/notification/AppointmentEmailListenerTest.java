package com.scheduleappointments.notification;

import org.junit.jupiter.api.Test;
import org.springframework.mail.SimpleMailMessage;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AppointmentEmailListenerTest {

    static AppointmentEvent event(String type, String clientEmail) {
        Instant start = Instant.parse("2027-01-10T10:00:00Z");
        return new AppointmentEvent(UUID.randomUUID(), type, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "Ana", clientEmail, start, start.plusSeconds(3600));
    }

    @Test
    void bookedEventBuildsConfirmationEmailToTheClient() {
        SimpleMailMessage email = AppointmentEmailListener.toEmail(event("AppointmentBooked", "ana@example.com"));

        assertEquals("Your appointment is confirmed", email.getSubject());
        assertArrayEquals(new String[]{"ana@example.com"}, email.getTo());
        assertTrue(email.getText().startsWith("Hi Ana,"));
        assertTrue(email.getText().contains("2027-01-10T10:00:00Z"));
    }

    @Test
    void eachEventTypeHasItsOwnSubject() {
        assertEquals("Your appointment was cancelled", subjectOf("AppointmentCancelled"));
        assertEquals("Your appointment was rescheduled", subjectOf("AppointmentRescheduled"));
        assertEquals("Reminder: your appointment is coming up", subjectOf("AppointmentReminderDue"));
    }

    @Test
    void unknownEventIsIgnored() {
        assertNull(AppointmentEmailListener.toEmail(event("SomethingElse", "ana@example.com")));
    }

    @Test
    void eventWithoutClientEmailIsIgnored() {
        assertNull(AppointmentEmailListener.toEmail(event("AppointmentBooked", null)));
    }

    private static String subjectOf(String type) {
        return AppointmentEmailListener.toEmail(event(type, "ana@example.com")).getSubject();
    }
}
