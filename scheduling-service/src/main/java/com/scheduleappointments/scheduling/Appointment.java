package com.scheduleappointments.scheduling;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "appointment")
public class Appointment {

    public enum Status { BOOKED, CANCELLED }

    @Id
    private UUID id;
    private UUID professionalId;
    private UUID clientId;
    private Instant startsAt;
    private Instant endsAt;

    @Enumerated(EnumType.STRING)
    private Status status;

    protected Appointment() {
    }

    public Appointment(UUID professionalId, UUID clientId, Instant startsAt, Instant endsAt) {
        this.id = UUID.randomUUID();
        this.professionalId = professionalId;
        this.clientId = clientId;
        this.startsAt = startsAt;
        this.endsAt = endsAt;
        this.status = Status.BOOKED;
    }

    public void cancel() {
        this.status = Status.CANCELLED;
    }

    public UUID getId() { return id; }
    public UUID getProfessionalId() { return professionalId; }
    public UUID getClientId() { return clientId; }
    public Instant getStartsAt() { return startsAt; }
    public Instant getEndsAt() { return endsAt; }
    public Status getStatus() { return status; }
}
