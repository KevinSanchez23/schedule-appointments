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

@Configuration
public class KafkaConfig {

    static final String USER_EVENTS = "user-events";

    /** Topic this service owns (it is the producer). */
    @Bean
    NewTopic appointmentEventsTopic() {
        return TopicBuilder.name(AppointmentEvent.TOPIC).partitions(3).replicas(1).build();
    }

    /** Dead letter topic for user-events messages this service could not process. Same partition count as the source. */
    @Bean
    NewTopic userEventsDeadLetterTopic() {
        return TopicBuilder.name(USER_EVENTS + "-dlt").partitions(3).replicas(1).build();
    }

    /** Messages are JSON strings; convert them to the listener's parameter type (a record). */
    @Bean
    RecordMessageConverter messageConverter() {
        return new JacksonJsonMessageConverter();
    }

    /**
     * A failing message is retried 3 times, 1s apart, then sent to "<topic>-dlt" so it doesn't block the partition.
     * Messages that can't be converted (bad JSON) go straight to the DLT: retrying won't fix them.
     */
    @Bean
    DefaultErrorHandler errorHandler(KafkaTemplate<?, ?> template) {
        var recoverer = new DeadLetterPublishingRecoverer(template,
                (record, ex) -> new TopicPartition(record.topic() + "-dlt", record.partition()));
        return new DefaultErrorHandler(recoverer, new FixedBackOff(1000, 3));
    }
}
