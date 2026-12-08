package com.scheduleappointments.scheduling;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.config.TopicBuilder;

@SpringBootApplication
public class SchedulingApplication {

    public static void main(String[] args) {
        SpringApplication.run(SchedulingApplication.class, args);
    }

    @Bean
    NewTopic appointmentEventsTopic() {
        return TopicBuilder.name(AppointmentEvent.TOPIC).partitions(3).replicas(1).build();
    }
}
