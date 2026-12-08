package com.scheduleappointments.outbox;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lets a scheduled job run on only one instance at a time, using a Postgres advisory lock.
 * The lock belongs to the current transaction and is released when it commits or rolls back,
 * so a crashed instance never leaves it held.
 */
public class JobLock {

    private final JdbcTemplate jdbc;

    public JobLock(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Returns false, without waiting, if another instance holds the lock: that instance does the work this time. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean tryAcquire(String jobName) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject("select pg_try_advisory_xact_lock(hashtext(?))", Boolean.class, jobName));
    }
}
