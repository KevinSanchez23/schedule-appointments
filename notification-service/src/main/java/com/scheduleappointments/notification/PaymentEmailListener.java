package com.scheduleappointments.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.mail.MailSender;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

@Component
public class PaymentEmailListener {

    static final String TOPIC = "billing-events";

    private static final Logger log = LoggerFactory.getLogger(PaymentEmailListener.class);

    private final MailSender mailSender;
    private final ProcessedEventRepository processed;

    public PaymentEmailListener(MailSender mailSender, ProcessedEventRepository processed) {
        this.mailSender = mailSender;
        this.processed = processed;
    }

    /** Idempotent like AppointmentEmailListener: the event id is recorded in the same transaction as the send. */
    @KafkaListener(topics = TOPIC)
    @Transactional
    public void on(PaymentEvent event) {
        if (processed.existsById(event.eventId())) {
            log.info("Skipping duplicate event {}", event.eventId());
            return;
        }
        SimpleMailMessage email = toEmail(event);
        if (email != null) {
            mailSender.send(email);
            log.info("Sent {} email for invoice {}", event.type(), event.invoiceId());
        }
        processed.save(new ProcessedEvent(event.eventId()));
    }

    /** Returns null when there is nothing to send. */
    static SimpleMailMessage toEmail(PaymentEvent event) {
        String amount = BigDecimal.valueOf(event.amountCents(), 2).toPlainString() + " " + event.currency();
        String[] subjectAndBody = switch (event.type()) {
            case "PaymentSucceeded" -> new String[]{"Payment received",
                    "We charged " + amount + " for your appointment. Thank you!"};
            case "PaymentFailed" -> new String[]{"Payment failed",
                    "We could not charge " + amount + ", so your appointment was cancelled. "
                            + "Please book again with another payment method."};
            case "PaymentRefunded" -> new String[]{"Refund issued",
                    "Your appointment was cancelled and we refunded " + amount + "."};
            default -> null;
        };
        if (subjectAndBody == null || event.clientEmail() == null) {
            return null;
        }
        SimpleMailMessage email = new SimpleMailMessage();
        email.setFrom("no-reply@schedule-appointments.local");
        email.setTo(event.clientEmail());
        email.setSubject(subjectAndBody[0]);
        email.setText("""
                Hi %s,

                %s

                Invoice: %s
                Appointment: %s
                """.formatted(event.clientName(), subjectAndBody[1], event.invoiceId(), event.appointmentId()));
        return email;
    }
}
