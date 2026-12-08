package com.scheduleappointments.scheduling;

import com.scheduleappointments.outbox.JobLock;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Same properties as AppointmentOverlapTest, so both share one Spring context and one Postgres container
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:tc:postgresql:17:///scheduling",
        "spring.kafka.admin.auto-create=false",
        "spring.kafka.listener.auto-startup=false",
        "outbox.relay.enabled=false",
        "reminders.check-interval=1h",
        "completion.check-interval=1h"
})
class JobLockTest {

    @Autowired
    JobLock lock;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Test
    void onlyOneInstanceRunsTheJobUntilItsTransactionEnds() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        tx.executeWithoutResult(first -> {
            assertTrue(lock.tryAcquire("test-job"));

            // another instance = another thread with its own transaction and connection
            boolean secondGotIt = CompletableFuture
                    .supplyAsync(() -> tx.execute(second -> lock.tryAcquire("test-job")))
                    .join();
            assertFalse(secondGotIt);

            boolean otherJobGotIt = CompletableFuture
                    .supplyAsync(() -> tx.execute(second -> lock.tryAcquire("other-job")))
                    .join();
            assertTrue(otherJobGotIt, "each job has its own lock");
        });

        // the first transaction committed, so the lock is free again
        Boolean freeAgain = tx.execute(next -> lock.tryAcquire("test-job"));
        assertTrue(freeAgain);
    }
}
