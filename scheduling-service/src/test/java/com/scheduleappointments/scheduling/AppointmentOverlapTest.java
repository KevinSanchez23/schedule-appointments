package com.scheduleappointments.scheduling;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

// Runs against a real Postgres in Docker (Testcontainers JDBC URL).
// No Kafka here: topic creation and listeners are off, and the KafkaTemplate is a mock.
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:tc:postgresql:17:///scheduling",
        "spring.kafka.admin.auto-create=false",
        "spring.kafka.listener.auto-startup=false"
})
class AppointmentOverlapTest {

    @Autowired
    AppointmentRepository repository;

    @Autowired
    AppointmentController controller;

    @Autowired
    UserEventListener userEventListener;

    @MockitoBean
    KafkaTemplate<String, AppointmentEvent> kafka;

    @Test
    void overlappingBookingIsRejectedUntilTheFirstIsCancelled() {
        UUID professional = UUID.randomUUID();
        Instant t10 = Instant.parse("2027-01-10T10:00:00Z");

        Appointment first = repository.saveAndFlush(
                new Appointment(professional, UUID.randomUUID(), t10, t10.plusSeconds(3600)));

        // 10:30-11:30 overlaps 10:00-11:00
        assertThrows(DataIntegrityViolationException.class, () -> repository.saveAndFlush(
                new Appointment(professional, UUID.randomUUID(), t10.plusSeconds(1800), t10.plusSeconds(5400))));

        // back-to-back (11:00-12:00) is fine: ranges are [start, end)
        assertDoesNotThrow(() -> repository.saveAndFlush(
                new Appointment(professional, UUID.randomUUID(), t10.plusSeconds(3600), t10.plusSeconds(7200))));

        // another professional at the same time is fine
        assertDoesNotThrow(() -> repository.saveAndFlush(
                new Appointment(UUID.randomUUID(), UUID.randomUUID(), t10, t10.plusSeconds(3600))));

        first.cancel();
        repository.saveAndFlush(first);
        assertDoesNotThrow(() -> repository.saveAndFlush(
                new Appointment(professional, UUID.randomUUID(), t10.plusSeconds(1800), t10.plusSeconds(3000))));
    }

    @Test
    void bookingRequiresKnownProfessionalAndClient() {
        UUID professional = UUID.randomUUID();
        UUID client = UUID.randomUUID();
        Instant t = Instant.parse("2027-03-01T09:00:00Z");
        var request = new AppointmentController.BookRequest(professional, client, t, t.plusSeconds(1800));

        // nobody registered yet
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, () -> controller.book(request)).getStatusCode());

        userEventListener.on(new UserEventListener.UserEvent("UserRegistered", professional, "Pro", "pro@example.com", "PROFESSIONAL"));
        userEventListener.on(new UserEventListener.UserEvent("UserRegistered", client, "Ana", "ana@example.com", "CLIENT"));

        // roles swapped: the client is not a professional
        var swapped = new AppointmentController.BookRequest(client, professional, t, t.plusSeconds(1800));
        assertThrows(ResponseStatusException.class, () -> controller.book(swapped));

        Appointment booked = controller.book(request);
        verify(kafka).send(eq(AppointmentEvent.TOPIC), eq(booked.getId().toString()),
                argThat(e -> "ana@example.com".equals(e.clientEmail()) && AppointmentEvent.BOOKED.equals(e.type())));
    }
}
