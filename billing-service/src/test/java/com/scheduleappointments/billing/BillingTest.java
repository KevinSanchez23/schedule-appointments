package com.scheduleappointments.billing;

import com.scheduleappointments.outbox.OutboxRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Real Postgres (Testcontainers). No Kafka: listeners and the outbox relay are off, events stay in the outbox table.
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:tc:postgresql:17:///billing",
        "spring.kafka.admin.auto-create=false",
        "spring.kafka.listener.auto-startup=false",
        "outbox.relay.enabled=false",
        "billing.price-per-hour-cents=5000"
})
class BillingTest {

    @Autowired
    AppointmentCompletedListener listener;

    @Autowired
    InvoiceRepository invoices;

    @Autowired
    OutboxRepository outbox;

    private static AppointmentEvent completed(UUID client, String email, Duration duration) {
        Instant start = Instant.parse("2027-01-10T10:00:00Z");
        return new AppointmentEvent(UUID.randomUUID(), "AppointmentCompleted", UUID.randomUUID(), UUID.randomUUID(),
                client, "Ana", email, start, start.plus(duration));
    }

    @Test
    void completedAppointmentIsChargedOnceEvenIfTheEventArrivesTwice() {
        UUID client = UUID.randomUUID();
        AppointmentEvent event = completed(client, "ana@example.com", Duration.ofHours(1));

        listener.on(event);
        listener.on(event); // redelivery

        List<Invoice> clientInvoices = invoices.findByClientIdOrderByCreatedAtDesc(client);
        assertEquals(1, clientInvoices.size());
        Invoice invoice = clientInvoices.getFirst();
        assertEquals(Invoice.Status.PAID, invoice.getStatus());
        assertEquals(5000, invoice.getAmountCents());
        assertEquals(List.of("PaymentSucceeded"), paymentTypesOf(invoice));
    }

    @Test
    void declinedCardIsRecordedAsFailedPayment() {
        UUID client = UUID.randomUUID();
        listener.on(completed(client, "declined-ana@example.com", Duration.ofMinutes(90)));

        Invoice invoice = invoices.findByClientIdOrderByCreatedAtDesc(client).getFirst();
        assertEquals(Invoice.Status.PAYMENT_FAILED, invoice.getStatus());
        assertEquals(7500, invoice.getAmountCents()); // 1.5 h at 50.00/h
        assertEquals(List.of("PaymentFailed"), paymentTypesOf(invoice));
    }

    @Test
    void otherAppointmentEventsAreIgnored() {
        UUID client = UUID.randomUUID();
        AppointmentEvent booked = completed(client, "ana@example.com", Duration.ofHours(1));
        listener.on(new AppointmentEvent(booked.eventId(), "AppointmentBooked", booked.appointmentId(), booked.professionalId(),
                client, "Ana", "ana@example.com", booked.startsAt(), booked.endsAt()));

        assertTrue(invoices.findByClientIdOrderByCreatedAtDesc(client).isEmpty());
    }

    private List<String> paymentTypesOf(Invoice invoice) {
        return outbox.findAll().stream()
                .filter(e -> e.getEventKey().equals(invoice.getId().toString()))
                .map(e -> e.getPayload().replaceAll(".*\"type\":\"([^\"]+)\".*", "$1"))
                .toList();
    }
}
