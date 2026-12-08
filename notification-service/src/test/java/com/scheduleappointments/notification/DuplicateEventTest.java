package com.scheduleappointments.notification;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mail.MailSendException;
import org.springframework.mail.MailSender;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

// Real Postgres (Testcontainers) for processed_event; no Kafka and no mail server
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:tc:postgresql:17:///notifications",
        "spring.kafka.admin.auto-create=false",
        "spring.kafka.listener.auto-startup=false",
        "management.health.mail.enabled=false" // MailSender is a mock, there is no real mail server to check
})
class DuplicateEventTest {

    @Autowired
    AppointmentEmailListener listener;

    @Autowired
    ProcessedEventRepository processed;

    @MockitoBean
    MailSender mailSender;

    @Test
    void redeliveredEventSendsOnlyOneEmail() {
        AppointmentEvent event = AppointmentEmailListenerTest.event("AppointmentBooked", "ana@example.com");

        listener.on(event);
        listener.on(event); // same eventId, as if Kafka delivered it again

        verify(mailSender, times(1)).send(any(SimpleMailMessage.class));
    }

    @Test
    void eventIsNotMarkedProcessedWhenTheEmailFails() {
        AppointmentEvent event = AppointmentEmailListenerTest.event("AppointmentBooked", "ana@example.com");
        doThrow(new MailSendException("SMTP down")).when(mailSender).send(any(SimpleMailMessage.class));

        assertThrows(MailSendException.class, () -> listener.on(event));

        // so the retry (or a later redelivery) still sends it
        assertFalse(processed.existsById(event.eventId()));
    }
}
