package com.scheduleappointments.scheduling;

import com.scheduleappointments.outbox.Outbox;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.web.PagedModel;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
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

import java.time.Instant;
import java.util.UUID;

@RestController
@RequestMapping("/appointments")
public class AppointmentController {

    // no clientId: the client is whoever is logged in, so nobody can book in someone else's name
    public record BookRequest(@NotNull UUID professionalId, @NotNull Instant startsAt, @NotNull Instant endsAt) {
    }

    public record RescheduleRequest(@NotNull Instant startsAt, @NotNull Instant endsAt) {
    }

    private final AppointmentRepository repository;
    private final KnownUserRepository users;
    private final Outbox outbox;

    public AppointmentController(AppointmentRepository repository, KnownUserRepository users, Outbox outbox) {
        this.repository = repository;
        this.users = users;
        this.outbox = outbox;
    }

    // Each change and its event are saved in one transaction (outbox): both happen or neither does
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public Appointment book(@AuthenticationPrincipal Jwt caller, @Valid @RequestBody BookRequest req) {
        requireValidRange(req.startsAt(), req.endsAt());
        requireUser(req.professionalId(), "PROFESSIONAL");
        KnownUser client = requireUser(callerId(caller), "CLIENT");
        // saveAndFlush so the DB exclusion constraint fires here and becomes a 409
        Appointment saved = repository.saveAndFlush(new Appointment(req.professionalId(), client.getId(), req.startsAt(), req.endsAt()));
        publish(AppointmentEvent.BOOKED, saved, client);
        return saved;
    }

    @PostMapping("/{id}/cancel")
    @Transactional
    public Appointment cancel(@AuthenticationPrincipal Jwt caller, @PathVariable UUID id) {
        Appointment appointment = findOwn(id, caller);
        if (appointment.getStatus() == Appointment.Status.CANCELLED) {
            return appointment; // already cancelled: no second email
        }
        if (appointment.getStatus() == Appointment.Status.COMPLETED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A completed appointment can't be cancelled");
        }
        appointment.cancel();
        publish(AppointmentEvent.CANCELLED, appointment, users.findById(appointment.getClientId()).orElse(null));
        return appointment;
    }

    @PostMapping("/{id}/reschedule")
    @Transactional
    public Appointment reschedule(@AuthenticationPrincipal Jwt caller, @PathVariable UUID id, @Valid @RequestBody RescheduleRequest req) {
        requireValidRange(req.startsAt(), req.endsAt());
        Appointment appointment = findOwn(id, caller);
        if (appointment.getStatus() != Appointment.Status.BOOKED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only booked appointments can be rescheduled");
        }
        appointment.reschedule(req.startsAt(), req.endsAt());
        repository.saveAndFlush(appointment); // overlap check against the professional's other appointments
        publish(AppointmentEvent.RESCHEDULED, appointment, users.findById(appointment.getClientId()).orElse(null));
        return appointment;
    }

    // from: skip older appointments, e.g. to show only a day's free slots (default: all)
    @GetMapping
    public PagedModel<Appointment> byProfessional(@RequestParam UUID professionalId,
                                                  @RequestParam(required = false) Instant from,
                                                  @RequestParam(defaultValue = "0") @Min(0) int page,
                                                  @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return new PagedModel<>(repository.findByProfessionalIdAndStartsAtGreaterThanEqualOrderByStartsAtAscIdAsc(
                professionalId, from == null ? Instant.EPOCH : from, PageRequest.of(page, size)));
    }

    // The caller's own appointments, as client or as professional (a barber's agenda)
    @GetMapping("/mine")
    public PagedModel<Appointment> mine(@AuthenticationPrincipal Jwt caller,
                                        @RequestParam(required = false) Instant from,
                                        @RequestParam(defaultValue = "0") @Min(0) int page,
                                        @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return new PagedModel<>(repository.findMine(callerId(caller), from == null ? Instant.EPOCH : from, PageRequest.of(page, size)));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public String slotTaken() {
        return "That time slot is already booked for this professional";
    }

    // Only the appointment's client or professional may change it
    private Appointment findOwn(UUID id, Jwt caller) {
        Appointment appointment = repository.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        UUID me = callerId(caller);
        if (!me.equals(appointment.getClientId()) && !me.equals(appointment.getProfessionalId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not your appointment");
        }
        return appointment;
    }

    private static UUID callerId(Jwt caller) {
        return UUID.fromString(caller.getSubject());
    }

    private static void requireValidRange(Instant startsAt, Instant endsAt) {
        if (!endsAt.isAfter(startsAt)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "endsAt must be after startsAt");
        }
        // otherwise CompletionJob would complete (and bill) it right away
        if (!startsAt.isAfter(Instant.now())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "startsAt must be in the future");
        }
    }

    // A user registered a moment ago may not have reached the local copy yet (eventual consistency): the caller can retry
    private KnownUser requireUser(UUID id, String role) {
        return users.findById(id)
                .filter(u -> role.equals(u.getRole()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Unknown " + role.toLowerCase() + ": " + id));
    }

    private void publish(String type, Appointment appointment, KnownUser client) {
        outbox.add(AppointmentEvent.TOPIC, appointment.getId().toString(), AppointmentEvent.of(type, appointment, client));
    }
}
