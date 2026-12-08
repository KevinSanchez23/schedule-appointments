package com.scheduleappointments.billing;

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

    // notification-service already owns "appointment-events-dlt"; billing gets its own so each team sees only its failures
    static final String DEAD_LETTER_TOPIC = AppointmentCompletedListener.TOPIC + "-billing-dlt";

    /** Topic this service owns (it is the producer). */
    @Bean
    NewTopic billingEventsTopic() {
        return TopicBuilder.name(PaymentEvent.TOPIC).partitions(3).replicas(1).build();
    }

    @Bean
    NewTopic deadLetterTopic() {
        return TopicBuilder.name(DEAD_LETTER_TOPIC).partitions(3).replicas(1).build();
    }

    /** Messages are JSON strings; convert them to the listener's parameter type (a record). */
    @Bean
    RecordMessageConverter messageConverter() {
        return new JacksonJsonMessageConverter();
    }

    /** 3 retries, 1s apart, then the dead letter topic. Bad JSON goes straight there. */
    @Bean
    DefaultErrorHandler errorHandler(KafkaTemplate<?, ?> template) {
        var recoverer = new DeadLetterPublishingRecoverer(template,
                (record, ex) -> new TopicPartition(DEAD_LETTER_TOPIC, record.partition()));
        return new DefaultErrorHandler(recoverer, new FixedBackOff(1000, 3));
    }
}
