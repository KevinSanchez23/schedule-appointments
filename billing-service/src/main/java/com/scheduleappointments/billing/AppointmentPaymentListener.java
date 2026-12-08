package com.scheduleappointments.billing;

import com.scheduleappointments.outbox.Outbox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;

/**
 * Billing's part of the booking saga: an appointment is paid when it is booked and refunded if it is cancelled.
 * If the charge fails, PaymentFailed makes scheduling-service cancel the appointment (the compensating step).
 */
@Component
public class AppointmentPaymentListener {

    static final String TOPIC = "appointment-events";

    private static final Logger log = LoggerFactory.getLogger(AppointmentPaymentListener.class);

    private final InvoiceRepository invoices;
    private final PaymentGateway payments;
    private final Outbox outbox;
    private final long pricePerHourCents;
    private final String currency;

    public AppointmentPaymentListener(InvoiceRepository invoices, PaymentGateway payments, Outbox outbox,
                                      @Value("${billing.price-per-hour-cents:5000}") long pricePerHourCents,
                                      @Value("${billing.currency:USD}") String currency) {
        this.invoices = invoices;
        this.payments = payments;
        this.outbox = outbox;
        this.pricePerHourCents = pricePerHourCents;
        this.currency = currency;
    }

    // Both events of an appointment have the same key (its id), so they arrive in order: the charge before the refund
    @KafkaListener(topics = TOPIC)
    @Transactional
    public void on(AppointmentEvent event) {
        switch (event.type()) {
            case "AppointmentBooked" -> charge(event);
            case "AppointmentCancelled" -> refund(event);
            default -> { } // rescheduling keeps the price paid at booking
        }
    }

    /** Charges each booking once: the invoice and its payment event are saved in one transaction. */
    private void charge(AppointmentEvent event) {
        if (invoices.existsByAppointmentId(event.appointmentId())) {
            log.info("Appointment {} already invoiced, skipping", event.appointmentId());
            return;
        }
        long amount = priceFor(Duration.between(event.startsAt(), event.endsAt()));
        boolean paid = payments.charge(event.appointmentId(), event.clientEmail(), amount, currency);
        Invoice invoice = invoices.save(new Invoice(event.appointmentId(), event.clientId(), event.clientName(),
                event.clientEmail(), amount, currency, paid ? Invoice.Status.PAID : Invoice.Status.PAYMENT_FAILED));
        outbox.add(PaymentEvent.TOPIC, invoice.getId().toString(), PaymentEvent.of(invoice));
        log.info("Invoice {} for appointment {}: {} {} cents, {}", invoice.getId(), event.appointmentId(),
                amount, currency, invoice.getStatus());
    }

    /** Only a paid invoice is refunded, once: a failed payment (or a redelivered cancellation) has nothing to give back. */
    private void refund(AppointmentEvent event) {
        invoices.findByAppointmentId(event.appointmentId())
                .filter(invoice -> invoice.getStatus() == Invoice.Status.PAID)
                .ifPresent(invoice -> {
                    payments.refund(invoice.getId(), invoice.getAmountCents(), invoice.getCurrency());
                    invoice.refund();
                    outbox.add(PaymentEvent.TOPIC, invoice.getId().toString(), PaymentEvent.of(invoice));
                    log.info("Refunded invoice {} for cancelled appointment {}", invoice.getId(), event.appointmentId());
                });
    }

    /** Price proportional to the duration, rounded down to whole cents. */
    long priceFor(Duration duration) {
        return pricePerHourCents * duration.toSeconds() / 3600;
    }
}
