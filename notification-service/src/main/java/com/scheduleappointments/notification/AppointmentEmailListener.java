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
            log.info("Ignoring event type {}", event.type());
            return;
        }
        mailSender.send(email);
        log.info("Sent {} email for appointment {}", event.type(), event.appointmentId());
    }

    static SimpleMailMessage toEmail(AppointmentEvent event) {
        String subject = switch (event.type()) {
            case "AppointmentBooked" -> "Your appointment is confirmed";
            case "AppointmentCancelled" -> "Your appointment was cancelled";
            default -> null;
        };
        if (subject == null) {
            return null;
        }
        SimpleMailMessage email = new SimpleMailMessage();
        email.setFrom("no-reply@schedule-appointments.local");
        // shortcut: fake address built from the client id; phase 3 uses the real email from user-service
        email.setTo("client-" + event.clientId() + "@schedule-appointments.local");
        email.setSubject(subject);
        email.setText("""
                %s

                Appointment: %s
                From: %s
                To:   %s (UTC)
                """.formatted(subject, event.appointmentId(), event.startsAt(), event.endsAt()));
        return email;
    }
}
