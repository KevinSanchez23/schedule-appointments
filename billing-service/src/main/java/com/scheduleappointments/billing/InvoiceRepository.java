package com.scheduleappointments.billing;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface InvoiceRepository extends JpaRepository<Invoice, UUID> {

    boolean existsByAppointmentId(UUID appointmentId);

    List<Invoice> findByClientIdOrderByCreatedAtDesc(UUID clientId);
}
