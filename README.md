# Schedule Appointments

An appointment booking platform (think barbershop, clinic or sports courts) built as **event-driven microservices** with Java 21, PostgreSQL and Kafka, all running in Docker.

Clients book appointments with professionals. The core problem the system solves is **never allowing two overlapping bookings for the same professional**, even under concurrent requests.

## Tech stack

- **Java 21** + **Spring Boot 4**
- **Gradle** (multi-project build, wrapper included)
- **PostgreSQL** — one database per service, migrations with **Flyway**
- **Apache Kafka** (KRaft mode, no Zookeeper) for events between services
- **Docker / Docker Compose** to run everything locally
- **Testcontainers** for integration tests against real infrastructure

## Architecture

```
HTTP ──▶ user-service ─────── user-events ──────────┐
                                                    ▼
HTTP ──▶ scheduling-service ── appointment-events ─▶ Kafka ──▶ notification-service ──▶ Email
               │                                      │
               ▼                                      └──────▶ scheduling-service
          PostgreSQL                                           (local copy of users)
   (no overlapping slots)
```

| Service | Responsibility | Database | Status |
|---|---|---|---|
| `scheduling-service` | Book, cancel, reschedule and list appointments. Keeps a local copy of users (`known_user`) | `scheduling` (container `postgres`) | ✅ Phase 1 |
| `notification-service` | Consumes appointment events and sends emails (confirmations, reminders) | `notifications` (from phase 4, for idempotency) | ✅ Phase 2 |
| `user-service` | Registers clients and professionals | `users` (container `users-db`) | ✅ Phase 3 |
| `billing-service` | Charges for completed appointments | `billing` | Phase 5 |

### Kafka topics

| Topic | Events | Key |
|---|---|---|
| `appointment-events` | `AppointmentBooked`, `AppointmentCancelled`, `AppointmentRescheduled` | `appointmentId` (keeps events of one appointment in order) |
| `user-events` | `UserRegistered` | `userId` |

Each topic is created by the service that owns it (3 partitions). Automatic topic creation is disabled in Kafka: otherwise a consumer that starts first would create the topic with a single partition and miss events.

Services do not call each other over HTTP:

- `scheduling-service` keeps its own local copy of users built from `UserRegistered` events, and rejects bookings whose professional or client it doesn't know.
- Appointment events carry the client's name and email, so `notification-service` can send the email without looking the user up.
- This is **eventually consistent**: a user registered a moment ago may take a fraction of a second to reach `scheduling-service`. Booking in that window returns `400` and can be retried.

### Preventing double booking

Instead of locks in Java, PostgreSQL enforces the rule with an exclusion constraint:

```sql
EXCLUDE USING gist (
    professional_id WITH =,
    tstzrange(starts_at, ends_at) WITH &&
) WHERE (status = 'BOOKED')
```

If two bookings for the same professional overlap, the second insert fails and the API returns `409 Conflict`. Back-to-back slots (10:00–11:00 and 11:00–12:00) are allowed, and cancelled appointments free their slot.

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

### Phase 4 — Reliability and production readiness
- [ ] Reminders 24 hours before each appointment
- [ ] Reschedule endpoint + `AppointmentRescheduled` event
- [ ] **Transactional Outbox** so events are never lost if Kafka is down
- [ ] Idempotent consumers (no duplicate emails on redelivery)
- [ ] Dead letter topic for messages that keep failing
- [ ] API Gateway (Spring Cloud Gateway) as a single entry point
- [ ] Observability: health checks, metrics and tracing

### Phase 5 — Billing
- [ ] `billing-service` charges for completed appointments (simulated payments)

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
| `scheduling-service` API | http://localhost:8081 |
| `user-service` API | http://localhost:8082 |
| Mailpit (sent emails) | http://localhost:8025 |
| Kafka (from your PC) | `localhost:9092` |

### Run tests

Tests start their own PostgreSQL container, so Docker must be running.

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

## API

### user-service

| Method | Path | Description |
|---|---|---|
| `POST` | `/users` | Register a client or professional |
| `GET` | `/users/{id}` | Get a user |

```bash
curl -X POST http://localhost:8082/users   -H "Content-Type: application/json"   -d '{"name": "Ana", "email": "ana@example.com", "role": "CLIENT"}'
```

`role` is `CLIENT` or `PROFESSIONAL`. Emails are stored in lowercase and must be unique (`409 Conflict` otherwise).

### scheduling-service

| Method | Path | Description |
|---|---|---|
| `POST` | `/appointments` | Book an appointment |
| `POST` | `/appointments/{id}/cancel` | Cancel an appointment |
| `GET` | `/appointments?professionalId={id}` | List a professional's appointments |

Example:

```bash
curl -X POST http://localhost:8081/appointments \
  -H "Content-Type: application/json" \
  -d '{
        "professionalId": "<id of a PROFESSIONAL from user-service>",
        "clientId": "<id of a CLIENT from user-service>",
        "startsAt": "2027-01-10T10:00:00Z",
        "endsAt": "2027-01-10T11:00:00Z"
      }'
```

| Response | When |
|---|---|
| `201 Created` | Appointment booked |
| `400 Bad Request` | Missing fields, `endsAt` is not after `startsAt`, or unknown professional/client |
| `404 Not Found` | Cancelling an appointment that does not exist |
| `409 Conflict` | The professional already has an appointment in that time slot |

## Project structure

```
schedule-appointments/
├── docker-compose.yml
├── Dockerfile                 # shared by all services (SERVICE build arg)
├── settings.gradle            # lists every service
├── gradlew / gradle/          # Gradle wrapper
├── scheduling-service/
│   ├── build.gradle
│   └── src/
│       ├── main/java/com/scheduleappointments/scheduling/
│       ├── main/resources/db/migration/   # Flyway migrations
│       └── test/java/...                  # Testcontainers tests
├── notification-service/
│   ├── build.gradle
│   └── src/main/java/com/scheduleappointments/notification/
└── user-service/
    ├── build.gradle
    └── src/
        ├── main/java/com/scheduleappointments/user/
        └── main/resources/db/migration/
```
