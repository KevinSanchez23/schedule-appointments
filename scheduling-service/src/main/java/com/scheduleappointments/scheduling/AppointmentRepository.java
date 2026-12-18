package com.scheduleappointments.scheduling;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface AppointmentRepository extends JpaRepository<Appointment, UUID> {

    // id breaks ties (a cancelled and a new appointment can start at the same time), so pages never overlap or skip rows
    Page<Appointment> findByProfessionalIdAndStartsAtGreaterThanEqualOrderByStartsAtAscIdAsc(UUID professionalId, Instant from, Pageable pageable);

    @Query("select a from Appointment a where (a.clientId = :userId or a.professionalId = :userId) and a.startsAt >= :from order by a.startsAt, a.id")
    Page<Appointment> findMine(UUID userId, Instant from, Pageable pageable);

    List<Appointment> findByStatusAndReminderSentFalseAndStartsAtBetween(Appointment.Status status, Instant from, Instant to);

    List<Appointment> findByStatusAndEndsAtLessThanEqual(Appointment.Status status, Instant time);
}
