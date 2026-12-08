package com.scheduleappointments.billing;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "invoice")
public class Invoice {

    public enum Status { PAID, PAYMENT_FAILED, REFUNDED }

    @Id
    private UUID id;
    private UUID appointmentId;
    private UUID clientId;
    private String clientName;
    private String clientEmail;
    private long amountCents;
    private String currency;

    @Enumerated(EnumType.STRING)
    private Status status;

    private Instant createdAt;

    protected Invoice() {
    }

    public Invoice(UUID appointmentId, UUID clientId, String clientName, String clientEmail,
                   long amountCents, String currency, Status status) {
        this.id = UUID.randomUUID();
        this.appointmentId = appointmentId;
        this.clientId = clientId;
        this.clientName = clientName;
        this.clientEmail = clientEmail;
        this.amountCents = amountCents;
        this.currency = currency;
        this.status = status;
        this.createdAt = Instant.now();
    }

    public void refund() {
        if (status != Status.PAID) {
            throw new IllegalStateException("Only a paid invoice can be refunded, this one is " + status);
        }
        status = Status.REFUNDED;
    }

    public UUID getId() { return id; }
    public UUID getAppointmentId() { return appointmentId; }
    public UUID getClientId() { return clientId; }
    public String getClientName() { return clientName; }
    public String getClientEmail() { return clientEmail; }
    public long getAmountCents() { return amountCents; }
    public String getCurrency() { return currency; }
    public Status getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
}
