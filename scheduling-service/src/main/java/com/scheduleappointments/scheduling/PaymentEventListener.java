package com.scheduleappointments.scheduling;

import com.scheduleappointments.outbox.Outbox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * The compensating step of the booking saga: an appointment whose payment failed is cancelled, which frees the slot
 * and tells the client (AppointmentCancelled). billing-service has nothing to refund for it.
 */
@Component
public class PaymentEventListener {

    /** This service's copy of the event billing-service publishes. */
    public record PaymentEvent(UUID eventId, String type, UUID invoiceId, UUID appointmentId, UUID clientId,
                               String clientName, String clientEmail, long amountCents, String currency) {
    }

    private static final Logger log = LoggerFactory.getLogger(PaymentEventListener.class);

    private final AppointmentRepository appointments;
    private final KnownUserRepository users;
    private final Outbox outbox;

    public PaymentEventListener(AppointmentRepository appointments, KnownUserRepository users, Outbox outbox) {
        this.appointments = appointments;
        this.users = users;
        this.outbox = outbox;
    }

    @KafkaListener(topics = KafkaConfig.BILLING_EVENTS)
    @Transactional
    public void on(PaymentEvent event) {
        if (!"PaymentFailed".equals(event.type())) {
            return;
        }
        // Only if still booked: a redelivered event, or a client who already cancelled, changes nothing
        appointments.findById(event.appointmentId())
                .filter(a -> a.getStatus() == Appointment.Status.BOOKED)
                .ifPresent(a -> {
                    a.cancel();
                    outbox.add(AppointmentEvent.TOPIC, a.getId().toString(), AppointmentEvent.of(
                            AppointmentEvent.CANCELLED, a, users.findById(a.getClientId()).orElse(null)));
                    log.info("Cancelled appointment {}: payment failed (invoice {})", a.getId(), event.invoiceId());
                });
    }
}
