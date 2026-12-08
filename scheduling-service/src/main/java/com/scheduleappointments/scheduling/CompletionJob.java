package com.scheduleappointments.scheduling;

import com.scheduleappointments.outbox.JobLock;
import com.scheduleappointments.outbox.Outbox;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/** Marks booked appointments whose time has passed as COMPLETED and emits AppointmentCompleted (billing charges it). */
@Component
@ConditionalOnProperty(name = "completion.enabled", matchIfMissing = true)
public class CompletionJob {

    private final AppointmentRepository appointments;
    private final KnownUserRepository users;
    private final Outbox outbox;
    private final JobLock lock;

    public CompletionJob(AppointmentRepository appointments, KnownUserRepository users, Outbox outbox, JobLock lock) {
        this.appointments = appointments;
        this.users = users;
        this.outbox = outbox;
        this.lock = lock;
    }

    @Scheduled(fixedDelayString = "${completion.check-interval:1m}")
    @Transactional
    public void completeFinishedAppointments() {
        if (!lock.tryAcquire("completion-job")) {
            return; // another instance is running it
        }
        for (Appointment a : appointments.findByStatusAndEndsAtLessThanEqual(Appointment.Status.BOOKED, Instant.now())) {
            a.complete();
            outbox.add(AppointmentEvent.TOPIC, a.getId().toString(),
                    AppointmentEvent.of(AppointmentEvent.COMPLETED, a, users.findById(a.getClientId()).orElse(null)));
        }
    }
}
