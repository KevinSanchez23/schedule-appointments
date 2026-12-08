package com.scheduleappointments.user;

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

    protected User() {
    }

    public User(String name, String email, Role role) {
        this.id = UUID.randomUUID();
        this.name = name;
        this.email = email;
        this.role = role;
    }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public String getEmail() { return email; }
    public Role getRole() { return role; }
}
