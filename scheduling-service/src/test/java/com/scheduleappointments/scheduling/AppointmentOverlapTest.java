package com.scheduleappointments.scheduling;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

// Runs against a real Postgres in Docker (Testcontainers JDBC URL)
// This test only touches the DB: skip creating Kafka topics so startup doesn't wait for a broker
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:tc:postgresql:17:///scheduling",
        "spring.kafka.admin.auto-create=false"
})
class AppointmentOverlapTest {

    @Autowired
    AppointmentRepository repository;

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
}
