# Schedule Appointments

[![CI](https://github.com/KevinSanchez23/schedule-appointments/actions/workflows/ci.yml/badge.svg)](https://github.com/KevinSanchez23/schedule-appointments/actions/workflows/ci.yml)

An appointment booking platform (think barbershop, clinic or sports courts) built as **event-driven microservices** with Java 21, PostgreSQL and Kafka, all running in Docker.

Clients book appointments with professionals. The core problem the system solves is **never allowing two overlapping bookings for the same professional**, even under concurrent requests.

## Tech stack

- **Java 21** + **Spring Boot 4**
- **Gradle** (multi-project build, wrapper included)
- **PostgreSQL** — one database per service, migrations with **Flyway**
- **Apache Kafka** (KRaft mode, no Zookeeper) for events between services
- **Spring Cloud Gateway** as the single entry point
- **Spring Security** — JWT (RS256) issued by `user-service`, checked by every service
- **Spring Boot Actuator** + **Micrometer** for health checks and Prometheus metrics
- **OpenTelemetry** + **Jaeger** for distributed tracing across HTTP and Kafka
- **Prometheus** + **Grafana** for metrics and a ready-made dashboard
- **Docker / Docker Compose** to run everything locally
- **Testcontainers** for integration tests against real infrastructure

## Architecture

```
                         ┌──▶ user-service ─────────── user-events ───────────▶ scheduling-service
                         │      (users-db)                                       (local copy of users)
Client ──▶ api-gateway ──┼──▶ scheduling-service ──── appointment-events ──┬──▶ notification-service ──▶ Email
            (:8080)      │      (postgres)                                 │      (notifications-db)  ▲
                         │                                                 │                          │
                         └──▶ billing-service ◀────────────────────────────┘                          │
                                (billing-db) ───────── billing-events ────────────────────────────────┘
                                                            └──▶ scheduling-service (cancels appointments whose payment failed)
```

All arrows between services are Kafka topics; the gateway is the only HTTP hop.

| Service | Port | Responsibility | Database |
|---|---|---|---|
| `api-gateway` | 8080 | Single entry point: routes `/users/**` and `/appointments/**` | — |
| `user-service` | 8082 | Registers clients and professionals | `users` (container `users-db`) |
| `scheduling-service` | 8081 | Books, cancels, reschedules and lists appointments; sends reminders. Keeps a local copy of users (`known_user`) | `scheduling` (container `postgres`) |
| `notification-service` | 8083 | Consumes appointment and payment events and sends emails | `notifications` (container `notifications-db`) |
| `billing-service` | 8084 | Charges appointments when they are booked, refunds them if cancelled (simulated payments), keeps invoices | `billing` (container `billing-db`) |

### Kafka topics

| Topic | Events | Key | Created by |
|---|---|---|---|
| `user-events` | `UserRegistered` | `userId` | `user-service` |
| `appointment-events` | `AppointmentBooked`, `AppointmentCancelled`, `AppointmentRescheduled`, `AppointmentReminderDue`, `AppointmentCompleted` | `appointmentId` (keeps events of one appointment in order) | `scheduling-service` |
| `billing-events` | `PaymentSucceeded`, `PaymentFailed`, `PaymentRefunded` | `invoiceId` | `billing-service` |
| `user-events-dlt` | Messages `scheduling-service` could not process | same as source | `scheduling-service` |
| `appointment-events-dlt` | Messages `notification-service` could not process | same as source | `notification-service` |
| `appointment-events-billing-dlt` | Messages `billing-service` could not process | same as source | `billing-service` |
| `billing-events-dlt` | Payment events `notification-service` could not process | same as source | `notification-service` |
| `billing-events-scheduling-dlt` | Payment events `scheduling-service` could not process | same as source | `scheduling-service` |

All topics have 3 partitions. Automatic topic creation is disabled in Kafka: otherwise a consumer that starts first would create the topic with a single partition and miss events.

Every event is JSON and carries an `eventId`, so consumers can recognise an event they already processed.

### Services talk through events, not HTTP

- `scheduling-service` keeps its own local copy of users built from `UserRegistered` events, and rejects bookings whose professional or client it doesn't know.
- Appointment events carry the client's name and email, so `notification-service` can send the email without looking the user up.
- This is **eventually consistent**: a user registered a moment ago may take a fraction of a second to reach `scheduling-service`. Booking in that window returns `400` and can be retried.

## Key design decisions

### Preventing double booking

Instead of locks in Java, PostgreSQL enforces the rule with an exclusion constraint:

```sql
EXCLUDE USING gist (
    professional_id WITH =,
    tstzrange(starts_at, ends_at) WITH &&
) WHERE (status = 'BOOKED')
```

If two bookings for the same professional overlap, the second insert fails and the API returns `409 Conflict`. Back-to-back slots (10:00–11:00 and 11:00–12:00) are allowed, and cancelled appointments free their slot. Rescheduling goes through the same check.

### Transactional outbox: events are never lost

Saving to the database and sending to Kafka are two different systems, so "save, then send" can save the change and lose the event if Kafka is down at that moment.

`user-service`, `scheduling-service` and `billing-service` instead save the event to an `outbox_event` table **in the same transaction** as the change. `OutboxRelay` then sends pending events to Kafka every 500 ms, in order, and marks them as published. If Kafka is down, the API keeps working and the events wait in the table until it is back.

The outbox lives in a shared Gradle module, `outbox/`. A service only adds `implementation project(':outbox')`: Spring Boot auto-configuration registers `Outbox`, `OutboxRelay`, `OutboxCleanup`, `OutboxMetrics` and `JobLock` and adds `OutboxEvent` to the JPA scan. Each service still creates the `outbox_event` table in its own Flyway migrations, since every service owns its schema.

```
POST /appointments ──▶ [ appointment + outbox_event ]  (one transaction)
                                    │
               OutboxRelay ─────────┘──▶ Kafka   (retries until it succeeds)
```

Published events are kept for 7 days (`outbox.cleanup.retention`) so you can see what was sent, then `OutboxCleanup` deletes them every hour; otherwise the table would grow forever. Pending events are never deleted, however old.

### Idempotent consumers

The outbox and Kafka deliver **at least once**, so the same event can arrive twice. `notification-service` records each `eventId` in a `processed_event` table in the same transaction as sending the email: a repeated event is skipped, and an email that fails is not marked as processed, so it is retried. `scheduling-service`'s user copy is naturally idempotent (saving the same user twice is an update).

### Retries and dead letter topics

A message that fails is retried 3 times, 1 second apart. If it still fails, it is moved to `<topic>-dlt` so it doesn't block the messages behind it in the same partition. Messages that are not valid JSON go straight to the DLT, since retrying won't fix them.

### Reminders

A job in `scheduling-service` runs every minute and emits `AppointmentReminderDue` once for each booked appointment starting within the next 24 hours. Rescheduling resets the reminder, so the new time gets its own.

### Payment saga: pay when booking, compensate when it fails

Booking and paying happen in two services with two databases, so they can't share a transaction. They form a **saga** (choreography: each service reacts to the other's events, no central coordinator):

```
AppointmentBooked ──▶ billing charges ──▶ PaymentSucceeded              done
                                      └─▶ PaymentFailed ──▶ scheduling cancels the appointment   (compensation)
AppointmentCancelled ──▶ billing refunds a paid invoice ──▶ PaymentRefunded
```

- **Charge**: `billing-service` charges each `AppointmentBooked`. The price is proportional to the duration, at `billing.price-per-hour-cents` (default 5000 = 50.00 USD per hour), rounded down to whole cents and stored as integer cents to avoid floating point errors. Rescheduling keeps the price paid at booking.
- **Compensation**: if the card is declined, `scheduling-service` cancels the appointment, which frees the slot and emits `AppointmentCancelled` (the client gets "Payment failed" and "Your appointment was cancelled"). Until then the appointment is `BOOKED` and holds the slot, usually for well under a second.
- **Refund**: when a paid appointment is cancelled, `billing-service` refunds it and the invoice becomes `REFUNDED`. A cancellation after a failed payment has nothing to refund.
- **Order**: all events of an appointment have its id as key, so billing always sees the booking before its cancellation.
- **Once only**: `invoice.appointment_id` is unique and an invoice is refunded only while `PAID`, so redelivered events can't charge or refund twice. The appointment id (charge) and invoice id (refund) are passed to the payment gateway as idempotency keys, the way real providers prevent double charges on retries.
- **Simulated payments**: `PaymentGateway` accepts every card except for clients whose email starts with `declined`, so a failed payment is easy to try out.
- Every invoice change and its payment event are saved in one transaction (outbox), and `notification-service` emails the client.

### Completion

A job in `scheduling-service` runs every minute and marks booked appointments whose end time has passed as `COMPLETED`, emitting `AppointmentCompleted`. Bookings and reschedules in the past are rejected, and a completed appointment can't be cancelled (or refunded).

### Running several instances

Every service can run more than one instance, but the scheduled jobs (the outbox relay, reminders and completion) must not run on two instances at once: both would read the same rows, emit the same reminder twice or send events twice.

Each run first takes a **Postgres advisory lock** with the job's name (`JobLock`, `pg_try_advisory_xact_lock`). The instance that gets it does the work; the others skip that run without waiting. The lock belongs to the run's transaction, so it is released on commit, rollback or crash, and another instance takes over on the next run.

The relay could split the rows between instances instead (`FOR UPDATE SKIP LOCKED`), which is faster, but then two instances could send `AppointmentBooked` and `AppointmentCancelled` of the same appointment in the wrong order. One relay at a time keeps the order.

### Authentication with JWT

`user-service` is the token issuer: `POST /auth/login` checks the password (stored as a bcrypt hash) and returns a JWT signed with its RSA private key. The token says who the caller is (`sub` = user id) and their `role`, and expires after one hour.

`scheduling-service` and `billing-service` check each token **on their own**, with the public key that `user-service` publishes at `/.well-known/jwks.json` (fetched once and cached). They never call `user-service` per request, so it isn't a bottleneck, and a token can't be forged without the private key.

```
POST /auth/login ──▶ user-service ──▶ JWT (signed with the private key)
GET /invoices + Authorization: Bearer <JWT> ──▶ billing-service checks the signature with the public key (JWKS)
```

The caller's id always comes from the token, never from the request body: a client books in their own name, only the client or the professional of an appointment can change it (`403` otherwise), and a client only sees their own invoices (someone else's is a `404`, so ids can't be probed).

The gateway only forwards the `Authorization` header: each service protects itself, so nothing is open if a service is reached without going through the gateway. A development key is committed in `user-service/src/main/resources/jwt/` so the project runs out of the box; in production it comes from a secret (`JWT_PRIVATE_KEY=file:...`).

### Distributed tracing

Every service exports its spans to Jaeger over OTLP, and the trace id travels with each request:

- **HTTP**: the gateway passes the `traceparent` header to the service it routes to.
- **Kafka**: producer and listener observation put the trace id in a message header and read it back.
- **Outbox**: events are sent later from another thread, which would start a new trace. So the outbox stores the `traceparent` of the request that created the event, and `OutboxRelay` continues that trace when it sends it.

One booking shows up in Jaeger as a single trace:

```
api-gateway            http post /appointments/**
scheduling-service       http post /appointments
scheduling-service       outbox publish appointment-events   (~0.5 s later: the relay's poll interval)
scheduling-service         appointment-events send
notification-service         appointment-events process      (the email is sent here)
```

The payment is part of the same trace, through a second outbox (billing's):

```
scheduling-service     outbox publish appointment-events   (AppointmentBooked)
notification-service     appointment-events process        (confirmation email)
billing-service          appointment-events process        (invoice + charge)
billing-service            outbox publish billing-events
notification-service         billing-events process        (payment email)
scheduling-service           billing-events process        (cancels the appointment if the payment failed)
```

Scheduled jobs are not traced (`management.observations.enable.tasks.scheduled.execution: false`): the outbox relay polls every 500 ms, and tracing each poll would bury the useful traces. Traces of events created by a job start at "outbox publish".

Logs include `[traceId-spanId]`, so you can go from a trace in Jaeger to the log lines of every service involved.

### Metrics: Prometheus and Grafana

Traces show one request in detail; metrics show the whole system over time. Every service exposes `/actuator/prometheus`, Prometheus scrapes them every 5 seconds (`monitoring/prometheus.yml`), and Grafana opens with the **Schedule Appointments** dashboard already loaded (provisioned from `monitoring/grafana/`, no setup in the UI):

| Panel | What it tells you |
|---|---|
| Requests per second, latency p95, error responses | Traffic and health of each service's HTTP API |
| Bookings | `POST /appointments` by status: booked (201) vs slot taken (409) |
| Outbox: events waiting for Kafka | `outbox_events_pending`, a custom metric from the outbox module. Near 0 normally; it climbs while Kafka is down and drains when it is back |
| Kafka messages processed, consumer lag, listener time | Whether consumers keep up with the events |
| Heap used, CPU | JVM of each service |

Latency percentiles come from histogram buckets (`management.metrics.distribution.percentiles-histogram.http.server.requests`), so they can be added up across instances, unlike percentiles computed inside each service.

## Roadmap

### ✅ Phase 1 — Scheduling core
- [x] Gradle multi-project with `scheduling-service`
- [x] Book, cancel and list appointments (REST)
- [x] Overlap protection with a PostgreSQL exclusion constraint
- [x] Integration test with Testcontainers
- [x] Docker Compose with PostgreSQL

### ✅ Phase 2 — Events and notifications
- [x] Kafka (KRaft) in Docker Compose
- [x] `scheduling-service` publishes `AppointmentBooked` / `AppointmentCancelled`
- [x] `notification-service` consumes them and sends emails
- [x] Mailpit (fake SMTP server with a web UI) to inspect sent emails

### ✅ Phase 3 — Users
- [x] `user-service` to register clients and professionals, with its own PostgreSQL
- [x] `UserRegistered` event
- [x] `scheduling-service` keeps a local copy of users and validates bookings against it
- [x] Emails go to the client's real address

### ✅ Phase 4 — Reliability and production readiness
- [x] Reminders 24 hours before each appointment
- [x] Reschedule endpoint + `AppointmentRescheduled` event
- [x] **Transactional Outbox** so events are never lost if Kafka is down
- [x] Idempotent consumers (no duplicate emails on redelivery)
- [x] Dead letter topic for messages that keep failing
- [x] API Gateway (Spring Cloud Gateway) as a single entry point
- [x] Observability: health checks and Prometheus metrics
- [x] Observability: distributed tracing across services and Kafka (OpenTelemetry + Jaeger)
- [x] Later: metrics dashboard with Prometheus + Grafana

### ✅ Phase 5 — Billing
- [x] Appointments are marked `COMPLETED` when they end (`AppointmentCompleted` event)
- [x] `billing-service` with its own PostgreSQL: one invoice per completed appointment, price by duration
- [x] Simulated payment gateway with idempotency key; `PaymentSucceeded` / `PaymentFailed` events
- [x] Payment emails from `notification-service`
- [x] `/invoices` API through the gateway
- [x] Later: payment moved to booking time, with a saga (cancel on failed payment, refund on cancellation)

## Getting started

### Requirements
- Docker Desktop
- JDK 21 (only to run tests or the services outside Docker)

### Run everything

```bash
docker compose up -d --build
```

| What | URL |
|---|---|
| **API (gateway)** | http://localhost:8080 |
| Mailpit (sent emails) | http://localhost:8025 |
| Jaeger (traces) | http://localhost:16686 |
| **Grafana (dashboard)** | http://localhost:3000 (no login) |
| Prometheus | http://localhost:9090 |
| Health of each service | http://localhost:{8080,8081,8082,8083,8084}/actuator/health |
| Prometheus metrics | http://localhost:{port}/actuator/prometheus |
| Kafka (from your PC) | `localhost:9092` |

Services are also reachable directly on 8081–8084 for debugging; clients should use the gateway.

### Run tests

Tests start their own PostgreSQL and Kafka containers (Testcontainers), so Docker must be running. They don't need `docker compose up`.

- Most tests switch Kafka off and check the events written to the outbox table.
- `KafkaIntegrationTest` runs `scheduling-service` against a real Kafka with everything on: a `UserRegistered` message reaches the listener, a booking goes through the outbox relay to `appointment-events` (3 partitions, created by the service), and a malformed message ends up in `user-events-dlt`.

```bash
./gradlew test
```

On Windows PowerShell, point `JAVA_HOME` to a JDK 21 first if it is not your default:

```powershell
$env:JAVA_HOME="$HOME\.jdks\corretto-21.0.13.1"; .\gradlew test
```

### Stop

```bash
docker compose down        # keep data
docker compose down -v     # also delete the database volumes
```

Kafka has no volume, so `docker compose down` deletes its events. The databases (including each service's copy of users and the outbox) are kept.

## API

All requests go through the gateway at `http://localhost:8080`. Everything except registering and logging in needs the token from `/auth/login`:

```bash
-H "Authorization: Bearer <accessToken>"
```

Without a valid token the answer is `401 Unauthorized`.

Lists are paged with `?page=0&size=20` (`page` starts at 0, `size` is 1 to 100; other values are a `400`). The order is fixed, so pages never overlap or skip items:

```json
{
  "content": [ ... ],
  "page": { "size": 20, "number": 0, "totalElements": 3, "totalPages": 1 }
}
```

### Users

| Method | Path | Description |
|---|---|---|
| `POST` | `/users` | Register a client or professional (public) |
| `POST` | `/auth/login` | Log in and get a token (public) |
| `GET` | `/users/{id}` | Get a user |

```bash
curl -X POST http://localhost:8080/users \
  -H "Content-Type: application/json" \
  -d '{"name": "Ana", "email": "ana@example.com", "role": "CLIENT", "password": "ana-password"}'

curl -X POST http://localhost:8080/auth/login \
  -H "Content-Type: application/json" \
  -d '{"email": "ana@example.com", "password": "ana-password"}'
# {"accessToken": "eyJraWQi...", "tokenType": "Bearer", "expiresIn": 3600}
```

`role` is `CLIENT` or `PROFESSIONAL`. Emails are stored in lowercase and must be unique. Passwords need 8 to 72 characters.

| Response | When |
|---|---|
| `201 Created` | User registered |
| `400 Bad Request` | Missing or invalid name, email, role or password |
| `401 Unauthorized` | Wrong email or password (the same answer for both) |
| `404 Not Found` | `GET` of a user that does not exist |
| `409 Conflict` | A user with that email already exists |

### Appointments

| Method | Path | Description |
|---|---|---|
| `POST` | `/appointments` | Book an appointment as the logged-in client |
| `POST` | `/appointments/{id}/reschedule` | Move an appointment to a new time |
| `POST` | `/appointments/{id}/cancel` | Cancel an appointment (cancelling twice is a no-op) |
| `GET` | `/appointments?professionalId={id}` | A professional's appointments by start time (paged) |

```bash
curl -X POST http://localhost:8080/appointments \
  -H "Authorization: Bearer <client's accessToken>" \
  -H "Content-Type: application/json" \
  -d '{
        "professionalId": "<id of a PROFESSIONAL>",
        "startsAt": "2027-01-10T10:00:00Z",
        "endsAt": "2027-01-10T11:00:00Z"
      }'

curl -X POST http://localhost:8080/appointments/<id>/reschedule \
  -H "Authorization: Bearer <accessToken>" \
  -H "Content-Type: application/json" \
  -d '{"startsAt": "2027-01-10T12:00:00Z", "endsAt": "2027-01-10T13:00:00Z"}'
```

| Response | When |
|---|---|
| `200 OK` / `201 Created` | Done |
| `400 Bad Request` | Missing fields, `endsAt` is not after `startsAt`, `startsAt` is in the past, unknown professional, or the caller is not a client |
| `403 Forbidden` | Rescheduling or cancelling an appointment that isn't yours (as its client or professional) |
| `404 Not Found` | The appointment does not exist |
| `409 Conflict` | The professional already has an appointment in that time slot, rescheduling an appointment that isn't booked, or cancelling a completed one |

### Invoices

| Method | Path | Description |
|---|---|---|
| `GET` | `/invoices` | The logged-in client's invoices, newest first (paged) |
| `GET` | `/invoices/{id}` | Get one of your invoices (someone else's is a `404`) |

```json
{
  "id": "0d126328-...",
  "appointmentId": "4ec2f15b-...",
  "clientId": "1463f2c8-...",
  "amountCents": 5000,
  "currency": "USD",
  "status": "PAID"
}
```

`status` is `PAID`, `PAYMENT_FAILED` (the appointment was cancelled) or `REFUNDED` (the client cancelled a paid appointment). To try a failed payment, register a client whose email starts with `declined`.

### Emails

Every change sends an email to the client (visible in Mailpit):

| Event | Subject |
|---|---|
| `AppointmentBooked` | Your appointment is confirmed |
| `AppointmentRescheduled` | Your appointment was rescheduled |
| `AppointmentCancelled` | Your appointment was cancelled |
| `AppointmentReminderDue` | Reminder: your appointment is coming up |
| `PaymentSucceeded` | Payment received |
| `PaymentFailed` | Payment failed (the appointment is cancelled) |
| `PaymentRefunded` | Refund issued |

## Project structure

```
schedule-appointments/
├── docker-compose.yml
├── monitoring/                # Prometheus scrape config, Grafana datasource and dashboard
├── Dockerfile                 # shared by all services (SERVICE build arg)
├── settings.gradle            # lists every service
├── gradlew / gradle/          # Gradle wrapper
├── outbox/                    # shared library: transactional outbox and job lock (auto-configured)
├── api-gateway/               # routes only, configured in application.yml
├── user-service/
│   └── src/main/
│       ├── java/.../user/                 # REST API
│       └── resources/db/migration/        # Flyway migrations
├── scheduling-service/
│   └── src/
│       ├── main/java/.../scheduling/      # REST API, reminder and completion jobs, user copy, Kafka config
│       ├── main/resources/db/migration/
│       └── test/java/...                  # Testcontainers tests
├── notification-service/
│   └── src/
│       ├── main/java/.../notification/    # appointment and payment email listeners, idempotency, Kafka config
│       ├── main/resources/db/migration/
│       └── test/java/...
└── billing-service/
    └── src/
        ├── main/java/.../billing/         # invoices, simulated payment gateway, Kafka config
        ├── main/resources/db/migration/
        └── test/java/...
```
