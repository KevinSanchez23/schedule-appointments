package com.scheduleappointments.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.mail.MailSender;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class AppointmentEmailListener {

    static final String TOPIC = "appointment-events";

    private static final Logger log = LoggerFactory.getLogger(AppointmentEmailListener.class);

    private final MailSender mailSender;
    private final ProcessedEventRepository processed;

    public AppointmentEmailListener(MailSender mailSender, ProcessedEventRepository processed) {
        this.mailSender = mailSender;
        this.processed = processed;
    }

    /**
     * Idempotent: the event id is recorded in the same transaction, so a redelivered event sends no second email.
     * If sending fails, the transaction rolls back and the error handler retries (then the DLT).
     */
    @KafkaListener(topics = TOPIC)
    @Transactional
    public void on(AppointmentEvent event) {
        if (processed.existsById(event.eventId())) {
            log.info("Skipping duplicate event {}", event.eventId());
            return;
        }
        SimpleMailMessage email = toEmail(event);
        if (email == null) {
            log.info("Skipping {} for appointment {} (unknown type or no client email)", event.type(), event.appointmentId());
        } else {
            mailSender.send(email);
            log.info("Sent {} email for appointment {}", event.type(), event.appointmentId());
        }
        processed.save(new ProcessedEvent(event.eventId()));
    }

    /** Returns null when there is nothing to send. */
    static SimpleMailMessage toEmail(AppointmentEvent event) {
        String subject = switch (event.type()) {
            case "AppointmentBooked" -> "Your appointment is confirmed";
            case "AppointmentCancelled" -> "Your appointment was cancelled";
            case "AppointmentRescheduled" -> "Your appointment was rescheduled";
            case "AppointmentReminderDue" -> "Reminder: your appointment is coming up";
            default -> null;
        };
        // clientEmail is missing for appointments booked before user-service existed
        if (subject == null || event.clientEmail() == null) {
            return null;
        }
        SimpleMailMessage email = new SimpleMailMessage();
        email.setFrom("no-reply@schedule-appointments.local");
        email.setTo(event.clientEmail());
        email.setSubject(subject);
        email.setText("""
                Hi %s,

                %s.

                Appointment: %s
                From: %s
                To:   %s (UTC)
                """.formatted(event.clientName(), subject, event.appointmentId(), event.startsAt(), event.endsAt()));
        return email;
    }
}
