package com.scheduleappointments.scheduling;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface AppointmentRepository extends JpaRepository<Appointment, UUID> {

    List<Appointment> findByProfessionalIdOrderByStartsAt(UUID professionalId);

    List<Appointment> findByStatusAndReminderSentFalseAndStartsAtBetween(Appointment.Status status, Instant from, Instant to);

    List<Appointment> findByStatusAndEndsAtLessThanEqual(Appointment.Status status, Instant time);
}
