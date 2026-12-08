package com.scheduleappointments.scheduling;

import com.scheduleappointments.outbox.OutboxCleanup;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

// Same properties as AppointmentOverlapTest, so both share one Spring context and one Postgres container
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:tc:postgresql:17:///scheduling",
        "spring.kafka.admin.auto-create=false",
        "spring.kafka.listener.auto-startup=false",
        "outbox.relay.enabled=false",
        "reminders.check-interval=1h",
        "completion.check-interval=1h"
})
class OutboxCleanupTest {

    @Autowired
    OutboxCleanup cleanup;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void deletesOnlyEventsPublishedLongerAgoThanTheRetention() {
        insert("old-published", "now() - interval '30 days'", "now() - interval '8 days'");
        insert("recent-published", "now() - interval '2 days'", "now() - interval '1 day'");
        insert("old-pending", "now() - interval '30 days'", "null"); // Kafka was down: must still be sent

        cleanup.deleteOldPublishedEvents(); // default retention: 7 days

        List<String> left = jdbc.queryForList(
                "select event_key from outbox_event where event_key in ('old-published', 'recent-published', 'old-pending') order by event_key",
                String.class);
        assertEquals(List.of("old-pending", "recent-published"), left);
    }

    private void insert(String key, String createdAt, String publishedAt) {
        jdbc.update("insert into outbox_event (topic, event_key, payload, created_at, published_at) values ('test', ?, '{}', "
                + createdAt + ", " + publishedAt + ")", key);
    }
}
