package com.scheduleappointments.scheduling;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.converter.JacksonJsonMessageConverter;
import org.springframework.kafka.support.converter.RecordMessageConverter;
import org.springframework.util.backoff.FixedBackOff;

import java.util.Map;

@Configuration
public class KafkaConfig {

    static final String USER_EVENTS = "user-events";
    static final String BILLING_EVENTS = "billing-events";

    /**
     * Where each consumed topic's failed messages go. notification-service already owns "billing-events-dlt",
     * so this service gets its own; scheduling is the only consumer of user-events, so it keeps the plain name.
     */
    static final Map<String, String> DEAD_LETTER_TOPICS = Map.of(
            USER_EVENTS, USER_EVENTS + "-dlt",
            BILLING_EVENTS, BILLING_EVENTS + "-scheduling-dlt");

    /** Topic this service owns (it is the producer). */
    @Bean
    NewTopic appointmentEventsTopic() {
        return TopicBuilder.name(AppointmentEvent.TOPIC).partitions(3).replicas(1).build();
    }

    /** Dead letter topics for the messages this service could not process. Same partition count as the source. */
    @Bean
    NewTopic userEventsDeadLetterTopic() {
        return TopicBuilder.name(DEAD_LETTER_TOPICS.get(USER_EVENTS)).partitions(3).replicas(1).build();
    }

    @Bean
    NewTopic billingEventsDeadLetterTopic() {
        return TopicBuilder.name(DEAD_LETTER_TOPICS.get(BILLING_EVENTS)).partitions(3).replicas(1).build();
    }

    /** Messages are JSON strings; convert them to the listener's parameter type (a record). */
    @Bean
    RecordMessageConverter messageConverter() {
        return new JacksonJsonMessageConverter();
    }

    /**
     * A failing message is retried 3 times, 1s apart, then sent to its dead letter topic so it doesn't block the partition.
     * Messages that can't be converted (bad JSON) go straight to the DLT: retrying won't fix them.
     */
    @Bean
    DefaultErrorHandler errorHandler(KafkaTemplate<?, ?> template) {
        var recoverer = new DeadLetterPublishingRecoverer(template,
                (record, ex) -> new TopicPartition(DEAD_LETTER_TOPICS.get(record.topic()), record.partition()));
        return new DefaultErrorHandler(recoverer, new FixedBackOff(1000, 3));
    }
}
