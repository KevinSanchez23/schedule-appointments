package com.scheduleappointments.scheduling;

import com.scheduleappointments.outbox.OutboxEvent;
import com.scheduleappointments.outbox.OutboxRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Runs against a real Postgres in Docker (Testcontainers JDBC URL). No Kafka: topic creation, listeners and the
// outbox relay are off, so events stay in the outbox table where the tests can check them.
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:tc:postgresql:17:///scheduling",
        "spring.kafka.admin.auto-create=false",
        "spring.kafka.listener.auto-startup=false",
        "outbox.relay.enabled=false",
        "reminders.check-interval=1h", // tests call the jobs themselves
        "completion.check-interval=1h"
})
class AppointmentOverlapTest {

    @Autowired
    AppointmentRepository repository;

    @Autowired
    AppointmentController controller;

    @Autowired
    UserEventListener userEventListener;

    @Autowired
    ReminderJob reminderJob;

    @Autowired
    CompletionJob completionJob;

    @Autowired
    OutboxRepository outbox;

    @Autowired
    PaymentEventListener paymentEventListener;

    @Test
    void overlappingBookingIsRejectedUntilTheFirstIsCancelled() {
        UUID professional = UUID.randomUUID();
        Instant t10 = Instant.parse("2027-01-10T10:00:00Z");

        Appointment first = repository.saveAndFlush(
                new Appointment(professional, UUID.randomUUID(), t10, t10.plusSeconds(3600)));

        // 10:30-11:30 overlaps 10:00-11:00
        assertThrows(DataIntegrityViolationException.class, () -> repository.saveAndFlush(
                new Appointment(professional, UUID.randomUUID(), t10.plusSeconds(1800), t10.plusSeconds(5400))));

        // back-to-back (11:00-12:00) is fine: ranges are [start, end)
        assertDoesNotThrow(() -> repository.saveAndFlush(
                new Appointment(professional, UUID.randomUUID(), t10.plusSeconds(3600), t10.plusSeconds(7200))));

        // another professional at the same time is fine
        assertDoesNotThrow(() -> repository.saveAndFlush(
                new Appointment(UUID.randomUUID(), UUID.randomUUID(), t10, t10.plusSeconds(3600))));

        first.cancel();
        repository.saveAndFlush(first);
        assertDoesNotThrow(() -> repository.saveAndFlush(
                new Appointment(professional, UUID.randomUUID(), t10.plusSeconds(1800), t10.plusSeconds(3000))));
    }

    @Test
    void bookingRequiresKnownProfessionalAndClientAndWritesEventToOutbox() {
        UUID professional = UUID.randomUUID();
        UUID client = UUID.randomUUID();
        Instant t = Instant.parse("2027-03-01T09:00:00Z");
        var request = new AppointmentController.BookRequest(professional, t, t.plusSeconds(1800));

        // nobody registered yet
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, () -> controller.book(as(client), request)).getStatusCode());

        registerUsers(professional, client);

        // roles swapped: the client is not a professional
        var swapped = new AppointmentController.BookRequest(client, t, t.plusSeconds(1800));
        assertThrows(ResponseStatusException.class, () -> controller.book(as(professional), swapped));

        Appointment booked = controller.book(as(client), request);
        assertEquals(client, booked.getClientId()); // taken from the token
        List<String> events = eventsFor(booked);
        assertEquals(1, events.size());
        assertTrue(events.getFirst().contains("\"type\":\"AppointmentBooked\""));
        assertTrue(events.getFirst().contains("\"clientEmail\":\"ana@example.com\""));
    }

    @Test
    void rescheduleCancelAndRemindersEachProduceOneEvent() {
        UUID professional = UUID.randomUUID();
        UUID client = UUID.randomUUID();
        registerUsers(professional, client);
        // within the next 24 hours, so reminders apply
        Instant base = Instant.now().plus(Duration.ofHours(2)).truncatedTo(ChronoUnit.HOURS);

        Appointment a = controller.book(as(client), new AppointmentController.BookRequest(professional, base, base.plusSeconds(3600)));
        Appointment b = controller.book(as(client), new AppointmentController.BookRequest(professional, base.plusSeconds(7200), base.plusSeconds(10800)));

        // moving b onto a's slot is an overlap
        assertThrows(DataIntegrityViolationException.class, () -> controller.reschedule(as(client), b.getId(),
                new AppointmentController.RescheduleRequest(base.plusSeconds(1800), base.plusSeconds(5400))));
        controller.reschedule(as(client), b.getId(), new AppointmentController.RescheduleRequest(base.plusSeconds(10800), base.plusSeconds(14400)));

        // cancelling twice sends one cancellation; a cancelled appointment can't be rescheduled
        controller.cancel(as(client), a.getId());
        controller.cancel(as(professional), a.getId()); // the professional may cancel too
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () -> controller.reschedule(as(client), a.getId(),
                new AppointmentController.RescheduleRequest(base, base.plusSeconds(60)))).getStatusCode());

        // only b is still booked: one reminder, and running the job again doesn't repeat it
        reminderJob.sendDueReminders();
        reminderJob.sendDueReminders();

        assertEquals(List.of("AppointmentBooked", "AppointmentCancelled"), typesOf(a));
        assertEquals(List.of("AppointmentBooked", "AppointmentRescheduled", "AppointmentReminderDue"), typesOf(b));
    }

    @Test
    void finishedAppointmentsAreCompletedOnceAndCanNoLongerBeCancelled() {
        UUID professional = UUID.randomUUID();
        UUID client = UUID.randomUUID();
        registerUsers(professional, client);
        Instant past = Instant.now().minus(Duration.ofHours(2)).truncatedTo(ChronoUnit.MINUTES);

        // the API refuses times in the past, so create the finished appointment directly
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, () -> controller.book(as(client),
                new AppointmentController.BookRequest(professional, past, past.plusSeconds(3600)))).getStatusCode());
        Appointment finished = repository.saveAndFlush(new Appointment(professional, client, past, past.plusSeconds(3600)));

        completionJob.completeFinishedAppointments();
        completionJob.completeFinishedAppointments();

        assertEquals(Appointment.Status.COMPLETED, repository.findById(finished.getId()).orElseThrow().getStatus());
        assertEquals(List.of("AppointmentCompleted"), typesOf(finished));
        assertTrue(eventsFor(finished).getFirst().contains("\"clientEmail\":\"ana@example.com\""));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> controller.cancel(as(client), finished.getId())).getStatusCode());
    }

    @Test
    void onlyTheClientAndTheProfessionalCanChangeAnAppointment() {
        UUID professional = UUID.randomUUID();
        UUID client = UUID.randomUUID();
        registerUsers(professional, client);
        Instant t = Instant.parse("2027-05-01T09:00:00Z");
        Appointment booked = controller.book(as(client), new AppointmentController.BookRequest(professional, t, t.plusSeconds(1800)));

        Jwt stranger = as(UUID.randomUUID());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> controller.cancel(stranger, booked.getId())).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class, () -> controller.reschedule(stranger,
                booked.getId(), new AppointmentController.RescheduleRequest(t.plusSeconds(3600), t.plusSeconds(5400)))).getStatusCode());
        assertEquals(Appointment.Status.BOOKED, repository.findById(booked.getId()).orElseThrow().getStatus());
    }

    @Test
    void failedPaymentCancelsTheAppointmentOnce() {
        UUID professional = UUID.randomUUID();
        UUID client = UUID.randomUUID();
        registerUsers(professional, client);
        Instant t = Instant.parse("2027-07-01T09:00:00Z");
        Appointment unpaid = controller.book(as(client), new AppointmentController.BookRequest(professional, t, t.plusSeconds(1800)));
        Appointment paid = controller.book(as(client), new AppointmentController.BookRequest(professional, t.plusSeconds(3600), t.plusSeconds(5400)));

        var failed = paymentEvent("PaymentFailed", unpaid);
        paymentEventListener.on(failed);
        paymentEventListener.on(failed); // redelivery
        paymentEventListener.on(paymentEvent("PaymentSucceeded", paid));

        assertEquals(Appointment.Status.CANCELLED, repository.findById(unpaid.getId()).orElseThrow().getStatus());
        assertEquals(List.of("AppointmentBooked", "AppointmentCancelled"), typesOf(unpaid));
        assertEquals(Appointment.Status.BOOKED, repository.findById(paid.getId()).orElseThrow().getStatus());
        assertEquals(List.of("AppointmentBooked"), typesOf(paid));

        // the freed slot can be booked again
        assertDoesNotThrow(() -> controller.book(as(client), new AppointmentController.BookRequest(professional, t, t.plusSeconds(1800))));
    }

    @Test
    void listingIsPagedInStartOrder() {
        UUID professional = UUID.randomUUID();
        UUID client = UUID.randomUUID();
        registerUsers(professional, client);
        Instant t = Instant.parse("2027-08-01T09:00:00Z");
        // booked out of order on purpose
        for (int hour : new int[]{2, 0, 1}) {
            controller.book(as(client), new AppointmentController.BookRequest(professional,
                    t.plus(Duration.ofHours(hour)), t.plus(Duration.ofHours(hour)).plusSeconds(1800)));
        }

        var first = controller.byProfessional(professional, null, 0, 2);
        var second = controller.byProfessional(professional, null, 1, 2);

        assertEquals(List.of(t, t.plusSeconds(3600)), first.getContent().stream().map(Appointment::getStartsAt).toList());
        assertEquals(List.of(t.plusSeconds(7200)), second.getContent().stream().map(Appointment::getStartsAt).toList());
        assertEquals(3, first.getMetadata().totalElements());
        assertEquals(2, first.getMetadata().totalPages());

        // from skips earlier appointments
        assertEquals(List.of(t.plusSeconds(3600), t.plusSeconds(7200)), controller.byProfessional(professional, t.plusSeconds(3600), 0, 20)
                .getContent().stream().map(Appointment::getStartsAt).toList());
    }

    @Test
    void mineListsTheCallersAppointmentsAsClientOrProfessional() {
        UUID professional = UUID.randomUUID();
        UUID client = UUID.randomUUID();
        registerUsers(professional, client);
        Instant t = Instant.parse("2027-09-01T09:00:00Z");
        Appointment early = controller.book(as(client), new AppointmentController.BookRequest(professional, t, t.plusSeconds(1800)));
        Appointment late = controller.book(as(client), new AppointmentController.BookRequest(professional, t.plusSeconds(3600), t.plusSeconds(5400)));
        // someone else's appointment with another professional
        UUID otherPro = UUID.randomUUID();
        UUID otherClient = UUID.randomUUID();
        registerUsers(otherPro, otherClient);
        controller.book(as(otherClient), new AppointmentController.BookRequest(otherPro, t, t.plusSeconds(1800)));

        assertEquals(List.of(early.getId(), late.getId()), idsOf(controller.mine(as(client), null, 0, 20)));
        assertEquals(List.of(early.getId(), late.getId()), idsOf(controller.mine(as(professional), null, 0, 20)));
        assertEquals(List.of(late.getId()), idsOf(controller.mine(as(client), t.plusSeconds(60), 0, 20)));
    }

    private static List<UUID> idsOf(org.springframework.data.web.PagedModel<Appointment> page) {
        return page.getContent().stream().map(Appointment::getId).toList();
    }

    private static PaymentEventListener.PaymentEvent paymentEvent(String type, Appointment a) {
        return new PaymentEventListener.PaymentEvent(UUID.randomUUID(), type, UUID.randomUUID(), a.getId(), a.getClientId(),
                "Ana", "ana@example.com", 2500, "USD");
    }

    // What Spring Security passes to the controller after validating a real token
    private static Jwt as(UUID userId) {
        return Jwt.withTokenValue("test").header("alg", "RS256").subject(userId.toString()).build();
    }

    private void registerUsers(UUID professional, UUID client) {
        userEventListener.on(new UserEventListener.UserEvent(UUID.randomUUID(), "UserRegistered", professional, "Pro", "pro@example.com", "PROFESSIONAL"));
        userEventListener.on(new UserEventListener.UserEvent(UUID.randomUUID(), "UserRegistered", client, "Ana", "ana@example.com", "CLIENT"));
    }

    private List<String> eventsFor(Appointment appointment) {
        return outbox.findAll().stream()
                .filter(e -> e.getEventKey().equals(appointment.getId().toString()))
                .sorted((x, y) -> x.getId().compareTo(y.getId()))
                .map(OutboxEvent::getPayload)
                .toList();
    }

    private List<String> typesOf(Appointment appointment) {
        return eventsFor(appointment).stream()
                .map(p -> p.replaceAll(".*\"type\":\"([^\"]+)\".*", "$1"))
                .toList();
    }
}
