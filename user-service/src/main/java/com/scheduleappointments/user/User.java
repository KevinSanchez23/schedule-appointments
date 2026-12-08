package com.scheduleappointments.user;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.UUID;

@Entity
@Table(name = "users")
public class User {

    public enum Role { CLIENT, PROFESSIONAL }

    @Id
    private UUID id;
    private String name;
    private String email;

    @Enumerated(EnumType.STRING)
    private Role role;

    @JsonIgnore // never returned by the API
    private String passwordHash;

    protected User() {
    }

    public User(String name, String email, Role role, String passwordHash) {
        this.id = UUID.randomUUID();
        this.name = name;
        this.email = email;
        this.role = role;
        this.passwordHash = passwordHash;
    }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public String getEmail() { return email; }
    public Role getRole() { return role; }
    public String getPasswordHash() { return passwordHash; }
}
