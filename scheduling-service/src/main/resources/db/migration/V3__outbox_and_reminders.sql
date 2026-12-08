-- Transactional outbox: events are written here in the same transaction as the business change,
-- then OutboxRelay sends them to Kafka. If Kafka is down, they wait here instead of being lost.
CREATE TABLE outbox_event (
    id           BIGSERIAL PRIMARY KEY, -- also the send order
    topic        VARCHAR(100) NOT NULL,
    event_key    VARCHAR(100) NOT NULL,
    payload      TEXT         NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    published_at TIMESTAMPTZ
);
CREATE INDEX outbox_event_unpublished ON outbox_event (id) WHERE published_at IS NULL;

ALTER TABLE appointment ADD COLUMN reminder_sent BOOLEAN NOT NULL DEFAULT FALSE;
