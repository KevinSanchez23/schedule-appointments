package com.scheduleappointments.scheduling;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface AppointmentRepository extends JpaRepository<Appointment, UUID> {

    // id breaks ties (a cancelled and a new appointment can start at the same time), so pages never overlap or skip rows
    Page<Appointment> findByProfessionalIdOrderByStartsAtAscIdAsc(UUID professionalId, Pageable pageable);

    List<Appointment> findByStatusAndReminderSentFalseAndStartsAtBetween(Appointment.Status status, Instant from, Instant to);

    List<Appointment> findByStatusAndEndsAtLessThanEqual(Appointment.Status status, Instant time);
}
