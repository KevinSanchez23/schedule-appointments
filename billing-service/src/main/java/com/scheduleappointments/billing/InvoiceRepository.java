package com.scheduleappointments.billing;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface InvoiceRepository extends JpaRepository<Invoice, UUID> {

    boolean existsByAppointmentId(UUID appointmentId);

    Optional<Invoice> findByAppointmentId(UUID appointmentId);

    List<Invoice> findByClientIdOrderByCreatedAtDesc(UUID clientId);
}
