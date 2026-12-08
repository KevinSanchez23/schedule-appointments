package com.scheduleappointments.scheduling;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.UUID;

/** Local copy of a user from user-service, kept up to date from "user-events". */
@Entity
@Table(name = "known_user")
public class KnownUser {

    @Id
    private UUID id;
    private String name;
    private String email;
    private String role;

    protected KnownUser() {
    }

    public KnownUser(UUID id, String name, String email, String role) {
        this.id = id;
        this.name = name;
        this.email = email;
        this.role = role;
    }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public String getEmail() { return email; }
    public String getRole() { return role; }
}
