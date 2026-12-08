package com.scheduleappointments.outbox;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.context.annotation.Import;

/**
 * Adding this module to a service is enough: Spring Boot loads this class from
 * META-INF/spring/...AutoConfiguration.imports and registers the outbox beans.
 *
 * The service still owns its schema: it must create the outbox_event table in its own Flyway migrations.
 */
@AutoConfiguration(beforeName = "org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration")
// Adds this package to the ones Spring Boot scans for JPA entities and repositories (OutboxEvent, OutboxRepository),
// alongside the service's own package. Must run before the JPA repositories auto-configuration reads that list.
@AutoConfigurationPackage
@Import({Outbox.class, OutboxRelay.class, OutboxCleanup.class, OutboxMetrics.class, JobLock.class})
public class OutboxAutoConfiguration {
}
