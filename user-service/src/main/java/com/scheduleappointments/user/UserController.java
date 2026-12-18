package com.scheduleappointments.user;

import com.scheduleappointments.outbox.Outbox;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

@RestController
@RequestMapping("/users")
public class UserController {

    // sizes match the DB columns, so too-long values are a 400 instead of a misleading 409
    public record RegisterRequest(@NotBlank @Size(max = 100) String name,
                                  @NotBlank @Email @Size(max = 254) String email,
                                  @NotNull User.Role role,
                                  // bcrypt only uses the first 72 bytes
                                  @NotBlank @Size(min = 8, max = 72) String password) {
    }

    private final UserRepository repository;
    private final Outbox outbox;
    private final PasswordEncoder passwordEncoder;

    public UserController(UserRepository repository, Outbox outbox, PasswordEncoder passwordEncoder) {
        this.repository = repository;
        this.outbox = outbox;
        this.passwordEncoder = passwordEncoder;
    }

    // The user and its event are saved in one transaction (outbox): both happen or neither does
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public User register(@Valid @RequestBody RegisterRequest req) {
        String email = req.email().toLowerCase(Locale.ROOT); // so Ana@x.com and ana@x.com are the same user
        User saved = repository.saveAndFlush(new User(req.name().trim(), email, req.role(), passwordEncoder.encode(req.password())));
        outbox.add(UserEvent.TOPIC, saved.getId().toString(), UserEvent.registered(saved));
        return saved;
    }

    // e.g. ?role=PROFESSIONAL: the barbers a client can book with
    // shortcut: unpaged, fine for one shop's staff; page it before listing clients
    @GetMapping
    public List<User> byRole(@RequestParam User.Role role) {
        return repository.findByRoleOrderByName(role);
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
