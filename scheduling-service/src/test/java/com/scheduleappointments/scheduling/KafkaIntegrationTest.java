package com.scheduleappointments.scheduling;

import com.scheduleappointments.outbox.OutboxRepository;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.kafka.KafkaContainer;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The other tests switch Kafka off. This one runs the service against a real Kafka (same image as docker-compose)
 * with everything on: listeners, the outbox relay, topic creation and the dead letter topic.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:tc:postgresql:17:///scheduling",
        "reminders.check-interval=1h",
        "completion.check-interval=1h"
})
class KafkaIntegrationTest {

    // Like docker-compose: topics must be created on purpose (the phase 3 bug came from auto-created topics)
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0")
            .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");

    static {
        KAFKA.start(); // stopped by Testcontainers when the JVM exits
    }

    @DynamicPropertySource
    static void kafka(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    /** In production user-service and billing-service create these; here they don't run, so the test does. */
    @TestConfiguration
    static class OtherServicesTopics {
        @Bean
        NewTopic userEventsTopic() {
            return TopicBuilder.name(KafkaConfig.USER_EVENTS).partitions(3).replicas(1).build();
        }

        @Bean
        NewTopic billingEventsTopic() {
            return TopicBuilder.name(KafkaConfig.BILLING_EVENTS).partitions(3).replicas(1).build();
        }
    }

    @Autowired
    KafkaTemplate<String, String> kafka;

    @Autowired
    KnownUserRepository users;

    @Autowired
    AppointmentController controller;

    @Autowired
    OutboxRepository outbox;

    @Test
    void usersArriveFromKafkaAndBookingsAreRelayedToKafka() throws Exception {
        UUID professional = UUID.randomUUID();
        UUID client = UUID.randomUUID();

        // what user-service publishes when someone registers
        kafka.send(KafkaConfig.USER_EVENTS, professional.toString(), userRegistered(professional, "Pro", "PROFESSIONAL"));
        kafka.send(KafkaConfig.USER_EVENTS, client.toString(), userRegistered(client, "Ana", "CLIENT"));
        await().atMost(Duration.ofSeconds(30)).until(() -> users.existsById(professional) && users.existsById(client));

        Instant t = Instant.parse("2027-06-01T10:00:00Z");
        Appointment booked = controller.book(as(client),
                new AppointmentController.BookRequest(professional, t, t.plusSeconds(3600)));

        // the relay picks the event up from the outbox and sends it, keyed by appointment id
        ConsumerRecord<String, String> record = awaitRecord(AppointmentEvent.TOPIC,
                r -> booked.getId().toString().equals(r.key()));
        assertTrue(record.value().contains("\"type\":\"AppointmentBooked\""), record.value());
        assertTrue(record.value().contains("\"clientEmail\":\"ana@example.com\""), record.value());
        await().atMost(Duration.ofSeconds(10)).until(() -> outbox.findTop100ByPublishedAtIsNullOrderByIdAsc().isEmpty());

        // created by this service's NewTopic bean, not auto-created with 1 partition
        try (Admin admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()))) {
            int partitions = admin.describeTopics(List.of(AppointmentEvent.TOPIC)).allTopicNames().get()
                    .get(AppointmentEvent.TOPIC).partitions().size();
            assertEquals(3, partitions);
        }
    }

    @Test
    void aFailedPaymentFromBillingCancelsTheAppointment() {
        UUID professional = UUID.randomUUID();
        UUID client = UUID.randomUUID();
        kafka.send(KafkaConfig.USER_EVENTS, professional.toString(), userRegistered(professional, "Pro", "PROFESSIONAL"));
        kafka.send(KafkaConfig.USER_EVENTS, client.toString(), userRegistered(client, "Ana", "CLIENT"));
        await().atMost(Duration.ofSeconds(30)).until(() -> users.existsById(professional) && users.existsById(client));

        Instant t = Instant.parse("2027-06-02T10:00:00Z");
        Appointment booked = controller.book(as(client),
                new AppointmentController.BookRequest(professional, t, t.plusSeconds(3600)));

        // what billing-service publishes when the card is declined
        UUID invoice = UUID.randomUUID();
        kafka.send(KafkaConfig.BILLING_EVENTS, invoice.toString(), """
                {"eventId":"%s","type":"PaymentFailed","invoiceId":"%s","appointmentId":"%s","clientId":"%s",
                 "clientName":"Ana","clientEmail":"ana@example.com","amountCents":5000,"currency":"USD"}"""
                .formatted(UUID.randomUUID(), invoice, booked.getId(), client));

        ConsumerRecord<String, String> cancelled = awaitRecord(AppointmentEvent.TOPIC,
                r -> booked.getId().toString().equals(r.key()) && r.value().contains("\"type\":\"AppointmentCancelled\""));
        assertNotNull(cancelled);
    }

    @Test
    void aMalformedMessageGoesToTheDeadLetterTopic() {
        String key = "malformed-" + UUID.randomUUID();
        kafka.send(KafkaConfig.USER_EVENTS, key, "this is not json");

        ConsumerRecord<String, String> dead = awaitRecord(KafkaConfig.USER_EVENTS + "-dlt", r -> key.equals(r.key()));
        assertEquals("this is not json", dead.value());
        // Spring Kafka records why it failed
        assertNotNull(dead.headers().lastHeader("kafka_dlt-exception-fqcn"));
    }

    private static String userRegistered(UUID userId, String name, String role) {
        return """
                {"eventId":"%s","type":"UserRegistered","userId":"%s","name":"%s","email":"%s@example.com","role":"%s"}"""
                .formatted(UUID.randomUUID(), userId, name, name.toLowerCase(), role);
    }

    /** Reads the topic from the beginning, with a fresh consumer group, until a record matches. */
    private static ConsumerRecord<String, String> awaitRecord(String topic, Predicate<ConsumerRecord<String, String>> match) {
        Map<String, Object> config = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        try (var consumer = new KafkaConsumer<>(config, new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of(topic));
            Instant deadline = Instant.now().plusSeconds(30);
            while (Instant.now().isBefore(deadline)) {
                for (ConsumerRecord<String, String> r : consumer.poll(Duration.ofMillis(500))) {
                    if (match.test(r)) {
                        return r;
                    }
                }
            }
        }
        return fail("No matching record on " + topic + " within 30s");
    }

    private static Jwt as(UUID userId) {
        return Jwt.withTokenValue("test").header("alg", "RS256").subject(userId.toString()).build();
    }
}
