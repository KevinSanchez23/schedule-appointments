-- See scheduling-service V4. W3C traceparent of the request that created the event, so OutboxRelay can continue the same trace
ALTER TABLE outbox_event ADD COLUMN trace_parent VARCHAR(100);
