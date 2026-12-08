package com.scheduleappointments.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.mail.MailSender;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.stereotype.Component;

@Component
public class AppointmentEmailListener {

    private static final Logger log = LoggerFactory.getLogger(AppointmentEmailListener.class);

    private final MailSender mailSender;

    public AppointmentEmailListener(MailSender mailSender) {
        this.mailSender = mailSender;
    }

    @KafkaListener(topics = "appointment-events")
    public void on(AppointmentEvent event) {
        SimpleMailMessage email = toEmail(event);
        if (email == null) {
            log.info("Skipping {} for appointment {} (unknown type or no client email)", event.type(), event.appointmentId());
            return;
        }
        mailSender.send(email);
        log.info("Sent {} email for appointment {}", event.type(), event.appointmentId());
    }

    /** Returns null when there is nothing to send. */
    static SimpleMailMessage toEmail(AppointmentEvent event) {
        String subject = switch (event.type()) {
            case "AppointmentBooked" -> "Your appointment is confirmed";
            case "AppointmentCancelled" -> "Your appointment was cancelled";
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
