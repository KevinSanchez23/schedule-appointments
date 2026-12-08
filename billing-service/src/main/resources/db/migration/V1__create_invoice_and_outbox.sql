CREATE TABLE invoice (
    id             UUID PRIMARY KEY,
    -- UNIQUE: one invoice per appointment, so a redelivered AppointmentCompleted can't charge twice
    appointment_id UUID         NOT NULL UNIQUE,
    client_id      UUID         NOT NULL,
    client_name    VARCHAR(100),
    client_email   VARCHAR(254),
    amount_cents   BIGINT       NOT NULL, -- money as whole cents: no floating point rounding
    currency       VARCHAR(3)   NOT NULL,
    status         VARCHAR(20)  NOT NULL,
    created_at     TIMESTAMPTZ  NOT NULL
);
CREATE INDEX invoice_client ON invoice (client_id);

-- Transactional outbox: see scheduling-service V3/V4 for the explanation
CREATE TABLE outbox_event (
    id           BIGSERIAL PRIMARY KEY,
    topic        VARCHAR(100) NOT NULL,
    event_key    VARCHAR(100) NOT NULL,
    payload      TEXT         NOT NULL,
    trace_parent VARCHAR(100),
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    published_at TIMESTAMPTZ
);
CREATE INDEX outbox_event_unpublished ON outbox_event (id) WHERE published_at IS NULL;
