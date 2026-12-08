package com.scheduleappointments.billing;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface InvoiceRepository extends JpaRepository<Invoice, UUID> {

    boolean existsByAppointmentId(UUID appointmentId);

    Optional<Invoice> findByAppointmentId(UUID appointmentId);

    // id breaks ties, so pages never overlap or skip rows
    Page<Invoice> findByClientIdOrderByCreatedAtDescIdDesc(UUID clientId, Pageable pageable);
}
