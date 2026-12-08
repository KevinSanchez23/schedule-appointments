package com.scheduleappointments.scheduling;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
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
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/appointments")
public class AppointmentController {

    public record BookRequest(@NotNull UUID professionalId, @NotNull UUID clientId,
                              @NotNull Instant startsAt, @NotNull Instant endsAt) {
    }

    private final AppointmentRepository repository;

    public AppointmentController(AppointmentRepository repository) {
        this.repository = repository;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Appointment book(@Valid @RequestBody BookRequest req) {
        if (!req.endsAt().isAfter(req.startsAt())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "endsAt must be after startsAt");
        }
        // saveAndFlush so the DB exclusion constraint fires here and becomes a 409
        return repository.saveAndFlush(new Appointment(req.professionalId(), req.clientId(), req.startsAt(), req.endsAt()));
    }

    @PostMapping("/{id}/cancel")
    public Appointment cancel(@PathVariable UUID id) {
        Appointment appointment = repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        appointment.cancel();
        return repository.save(appointment);
    }

    @GetMapping
    public List<Appointment> byProfessional(@RequestParam UUID professionalId) {
        return repository.findByProfessionalIdOrderByStartsAt(professionalId);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public String slotTaken() {
        return "That time slot is already booked for this professional";
    }
}
