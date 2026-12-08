CREATE EXTENSION IF NOT EXISTS btree_gist;

CREATE TABLE appointment (
    id              UUID PRIMARY KEY,
    professional_id UUID        NOT NULL,
    client_id       UUID        NOT NULL,
    starts_at       TIMESTAMPTZ NOT NULL,
    ends_at         TIMESTAMPTZ NOT NULL,
    status          VARCHAR(20) NOT NULL,
    CHECK (ends_at > starts_at),
    -- No two BOOKED appointments of the same professional may overlap in time
    CONSTRAINT no_overlapping_appointments EXCLUDE USING gist (
        professional_id WITH =,
        tstzrange(starts_at, ends_at) WITH &&
    ) WHERE (status = 'BOOKED')
);
