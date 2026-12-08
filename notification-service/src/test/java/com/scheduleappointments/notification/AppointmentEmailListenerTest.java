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

    private static AppointmentEvent event(String type) {
        Instant start = Instant.parse("2027-01-10T10:00:00Z");
        return new AppointmentEvent(type, UUID.randomUUID(), UUID.randomUUID(),
                UUID.fromString("00000000-0000-0000-0000-000000000002"), start, start.plusSeconds(3600));
    }

    @Test
    void bookedEventBuildsConfirmationEmail() {
        SimpleMailMessage email = AppointmentEmailListener.toEmail(event("AppointmentBooked"));

        assertEquals("Your appointment is confirmed", email.getSubject());
        assertArrayEquals(new String[]{"client-00000000-0000-0000-0000-000000000002@schedule-appointments.local"}, email.getTo());
        assertTrue(email.getText().contains("2027-01-10T10:00:00Z"));
    }

    @Test
    void cancelledEventBuildsCancellationEmail() {
        assertEquals("Your appointment was cancelled", AppointmentEmailListener.toEmail(event("AppointmentCancelled")).getSubject());
    }

    @Test
    void unknownEventIsIgnored() {
        assertNull(AppointmentEmailListener.toEmail(event("SomethingElse")));
    }
}
