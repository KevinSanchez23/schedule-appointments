-- Ids of events already handled. Kafka and the outbox deliver at-least-once, so the same event
-- can arrive twice: this table makes sure each one sends at most one email.
CREATE TABLE processed_event (
    event_id     UUID PRIMARY KEY,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
