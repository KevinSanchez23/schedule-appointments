package com.scheduleappointments.scheduling;

import com.scheduleappointments.outbox.JobLock;
import com.scheduleappointments.outbox.Outbox;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;

/** Emits AppointmentReminderDue once for each booked appointment starting within the next 24 hours. */
@Component
@ConditionalOnProperty(name = "reminders.enabled", matchIfMissing = true)
public class ReminderJob {

    static final Duration LEAD_TIME = Duration.ofHours(24);

    private final AppointmentRepository appointments;
    private final KnownUserRepository users;
    private final Outbox outbox;
    private final JobLock lock;

    public ReminderJob(AppointmentRepository appointments, KnownUserRepository users, Outbox outbox, JobLock lock) {
        this.appointments = appointments;
        this.users = users;
        this.outbox = outbox;
        this.lock = lock;
    }

    @Scheduled(fixedDelayString = "${reminders.check-interval:1m}")
    @Transactional
    public void sendDueReminders() {
        if (!lock.tryAcquire("reminder-job")) {
            return; // another instance is running it
        }
        Instant now = Instant.now();
        for (Appointment a : appointments.findByStatusAndReminderSentFalseAndStartsAtBetween(
                Appointment.Status.BOOKED, now, now.plus(LEAD_TIME))) {
            outbox.add(AppointmentEvent.TOPIC, a.getId().toString(),
                    AppointmentEvent.of(AppointmentEvent.REMINDER_DUE, a, users.findById(a.getClientId()).orElse(null)));
            a.markReminderSent();
        }
    }
}
