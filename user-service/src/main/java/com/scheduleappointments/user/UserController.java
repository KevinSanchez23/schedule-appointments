package com.scheduleappointments.user;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;
import java.util.UUID;

@RestController
@RequestMapping("/users")
public class UserController {

    // sizes match the DB columns, so too-long values are a 400 instead of a misleading 409
    public record RegisterRequest(@NotBlank @Size(max = 100) String name,
                                  @NotBlank @Email @Size(max = 254) String email,
                                  @NotNull User.Role role) {
    }

    private final UserRepository repository;
    private final KafkaTemplate<String, UserEvent> kafka;

    public UserController(UserRepository repository, KafkaTemplate<String, UserEvent> kafka) {
        this.repository = repository;
        this.kafka = kafka;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public User register(@Valid @RequestBody RegisterRequest req) {
        String email = req.email().toLowerCase(Locale.ROOT); // so Ana@x.com and ana@x.com are the same user
        User saved = repository.saveAndFlush(new User(req.name().trim(), email, req.role()));
        // shortcut: if Kafka is down after the DB commit the event is lost; phase 4 replaces this with a transactional outbox
        kafka.send(UserEvent.TOPIC, saved.getId().toString(), UserEvent.registered(saved));
        return saved;
    }

    @GetMapping("/{id}")
    public User get(@PathVariable UUID id) {
        return repository.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public String emailTaken() {
        return "A user with that email already exists";
    }
}
