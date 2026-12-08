package com.scheduleappointments.scheduling;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.core.KafkaTemplate;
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
    private final KafkaTemplate<String, AppointmentEvent> kafka;

    public AppointmentController(AppointmentRepository repository, KafkaTemplate<String, AppointmentEvent> kafka) {
        this.repository = repository;
        this.kafka = kafka;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Appointment book(@Valid @RequestBody BookRequest req) {
        if (!req.endsAt().isAfter(req.startsAt())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "endsAt must be after startsAt");
        }
        // saveAndFlush so the DB exclusion constraint fires here and becomes a 409
        Appointment saved = repository.saveAndFlush(new Appointment(req.professionalId(), req.clientId(), req.startsAt(), req.endsAt()));
        publish(AppointmentEvent.BOOKED, saved);
        return saved;
    }

    @PostMapping("/{id}/cancel")
    public Appointment cancel(@PathVariable UUID id) {
        Appointment appointment = repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        appointment.cancel();
        Appointment saved = repository.save(appointment);
        publish(AppointmentEvent.CANCELLED, saved);
        return saved;
    }

    // shortcut: if Kafka is down after the DB commit the event is lost; phase 4 replaces this with a transactional outbox
    private void publish(String type, Appointment appointment) {
        kafka.send(AppointmentEvent.TOPIC, appointment.getId().toString(), AppointmentEvent.of(type, appointment));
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
