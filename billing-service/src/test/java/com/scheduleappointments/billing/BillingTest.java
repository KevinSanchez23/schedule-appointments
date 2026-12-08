package com.scheduleappointments.billing;

import com.scheduleappointments.outbox.OutboxRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.oauth2.jwt.Jwt;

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
    AppointmentPaymentListener listener;

    @Autowired
    InvoiceRepository invoices;

    @Autowired
    OutboxRepository outbox;

    @Autowired
    InvoiceController controller;

    @Test
    void bookingIsChargedOnceEvenIfTheEventArrivesTwice() {
        AppointmentEvent booked = booked("ana@example.com", Duration.ofHours(1));

        listener.on(booked);
        listener.on(booked); // redelivery

        List<Invoice> clientInvoices = invoices.findByClientIdOrderByCreatedAtDescIdDesc(booked.clientId(), Pageable.unpaged()).getContent();
        assertEquals(1, clientInvoices.size());
        Invoice invoice = clientInvoices.getFirst();
        assertEquals(Invoice.Status.PAID, invoice.getStatus());
        assertEquals(5000, invoice.getAmountCents());
        assertEquals(List.of("PaymentSucceeded"), paymentTypesOf(invoice));
    }

    @Test
    void declinedCardIsRecordedAsFailedPayment() {
        AppointmentEvent booked = booked("declined-ana@example.com", Duration.ofMinutes(90));
        listener.on(booked);

        Invoice invoice = invoiceOf(booked);
        assertEquals(Invoice.Status.PAYMENT_FAILED, invoice.getStatus());
        assertEquals(7500, invoice.getAmountCents()); // 1.5 h at 50.00/h
        assertEquals(List.of("PaymentFailed"), paymentTypesOf(invoice)); // scheduling-service cancels the appointment
    }

    @Test
    void cancellingAPaidAppointmentRefundsItOnce() {
        AppointmentEvent booked = booked("ana@example.com", Duration.ofHours(1));
        listener.on(booked);

        AppointmentEvent cancelled = next(booked, "AppointmentCancelled");
        listener.on(cancelled);
        listener.on(cancelled); // redelivery

        Invoice invoice = invoiceOf(booked);
        assertEquals(Invoice.Status.REFUNDED, invoice.getStatus());
        assertEquals(List.of("PaymentSucceeded", "PaymentRefunded"), paymentTypesOf(invoice));
    }

    @Test
    void cancellationAfterAFailedPaymentHasNothingToRefund() {
        // the cancellation scheduling-service sends back after PaymentFailed (the compensating step)
        AppointmentEvent booked = booked("declined-ana@example.com", Duration.ofHours(1));
        listener.on(booked);
        listener.on(next(booked, "AppointmentCancelled"));

        Invoice invoice = invoiceOf(booked);
        assertEquals(Invoice.Status.PAYMENT_FAILED, invoice.getStatus());
        assertEquals(List.of("PaymentFailed"), paymentTypesOf(invoice));
    }

    @Test
    void otherAppointmentEventsChangeNothing() {
        AppointmentEvent booked = booked("ana@example.com", Duration.ofHours(1));
        listener.on(next(booked, "AppointmentCompleted")); // never booked here: no invoice is created
        assertTrue(invoices.findByAppointmentId(booked.appointmentId()).isEmpty());

        listener.on(booked);
        listener.on(next(booked, "AppointmentRescheduled")); // the price paid at booking stays
        assertEquals(List.of("PaymentSucceeded"), paymentTypesOf(invoiceOf(booked)));
    }

    @Test
    void clientsSeeOnlyTheirOwnInvoicesNewestFirstInPages() {
        UUID client = UUID.randomUUID();
        List<UUID> appointments = new java.util.ArrayList<>();
        for (int i = 0; i < 3; i++) {
            AppointmentEvent booked = forClient(client, booked("ana@example.com", Duration.ofHours(1)));
            listener.on(booked);
            appointments.add(booked.appointmentId());
        }
        listener.on(booked("someone-else@example.com", Duration.ofHours(1)));

        Jwt ana = Jwt.withTokenValue("test").header("alg", "RS256").subject(client.toString()).build();
        var first = controller.mine(ana, 0, 2);
        var second = controller.mine(ana, 1, 2);

        assertEquals(List.of(appointments.get(2), appointments.get(1)),
                first.getContent().stream().map(Invoice::getAppointmentId).toList());
        assertEquals(List.of(appointments.get(0)), second.getContent().stream().map(Invoice::getAppointmentId).toList());
        assertEquals(3, first.getMetadata().totalElements());
    }

    private static AppointmentEvent forClient(UUID client, AppointmentEvent e) {
        return new AppointmentEvent(e.eventId(), e.type(), e.appointmentId(), e.professionalId(), client,
                e.clientName(), e.clientEmail(), e.startsAt(), e.endsAt());
    }

    private static AppointmentEvent booked(String email, Duration duration) {
        Instant start = Instant.parse("2027-01-10T10:00:00Z");
        return new AppointmentEvent(UUID.randomUUID(), "AppointmentBooked", UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "Ana", email, start, start.plus(duration));
    }

    /** A later event of the same appointment. */
    private static AppointmentEvent next(AppointmentEvent e, String type) {
        return new AppointmentEvent(UUID.randomUUID(), type, e.appointmentId(), e.professionalId(), e.clientId(),
                e.clientName(), e.clientEmail(), e.startsAt(), e.endsAt());
    }

    private Invoice invoiceOf(AppointmentEvent event) {
        return invoices.findByAppointmentId(event.appointmentId()).orElseThrow();
    }

    private List<String> paymentTypesOf(Invoice invoice) {
        return outbox.findAll().stream()
                .filter(e -> e.getEventKey().equals(invoice.getId().toString()))
                .sorted((x, y) -> x.getId().compareTo(y.getId()))
                .map(e -> e.getPayload().replaceAll(".*\"type\":\"([^\"]+)\".*", "$1"))
                .toList();
    }
}
