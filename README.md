# Schedule Appointments

[![CI](https://github.com/KevinSanchez23/schedule-appointments/actions/workflows/ci.yml/badge.svg)](https://github.com/KevinSanchez23/schedule-appointments/actions/workflows/ci.yml)

An appointment booking platform (think barbershop, clinic or sports courts) built as **event-driven microservices** with Java 21, PostgreSQL and Kafka, all running in Docker.

Clients book appointments with professionals and pay when booking. The core problem the system solves is **never allowing two overlapping bookings for the same professional**, even under concurrent requests, while keeping five services consistent without distributed transactions.

## Tech stack

- **Java 21** + **Spring Boot 4**, built with **Gradle** (multi-project, wrapper included)
- **PostgreSQL**: one database per service, migrations with **Flyway**
- **Apache Kafka** (KRaft mode) for events between services
- **Spring Cloud Gateway** as the single entry point
- **Spring Security**: JWT (RS256) issued by `user-service`, checked by every service
- **OpenTelemetry** + **Jaeger** for distributed tracing across HTTP and Kafka
- **Prometheus** + **Grafana** for metrics, with a ready-made dashboard
- **Testcontainers** for tests against real PostgreSQL and Kafka
- **Angular** web app (Spanish, mobile first) served by the gateway: clients book, barbers see their agenda
- **Docker Compose** to run everything locally, **GitHub Actions** for CI

## Getting started

Requirements: Docker Desktop and Node.js 24. JDK 21 only to run the tests or a service outside Docker.

```bash
(cd frontend && npm ci && npm run build)   # the web app, into the gateway's static files
docker compose up -d --build
```

| What | URL |
|---|---|
| **Web app** | http://localhost:8080 |
| **API (gateway)** | http://localhost:8080 (`/users`, `/auth`, `/appointments`, `/invoices`) |
| **Grafana (dashboard)** | http://localhost:3000 (no login) |
| Jaeger (traces) | http://localhost:16686 |
| Mailpit (sent emails) | http://localhost:8025 |
| Prometheus | http://localhost:9090 |
| Health / metrics of a service | http://localhost:{8080-8084}/actuator/health, `/actuator/prometheus` |
| Kafka (from your PC) | `localhost:9092` |

Services are also reachable directly on 8081–8084 for debugging; clients should use the gateway.

A quick tour: register a professional and a client, log in as the client, book, then open Mailpit, Jaeger and Grafana to see the emails, the trace and the metrics. The requests are in [API](#api).

### Frontend development

`frontend/` is an Angular app. `npm start` serves it on http://localhost:4200 with live reload and forwards API calls to the gateway on :8080 ([`proxy.conf.json`](frontend/proxy.conf.json)). `npm run build` writes it to `api-gateway/src/main/resources/static/` (git-ignored); CI does the same before building the gateway image, so production serves it from the same domain as the API (no CORS).

| Screen | Who | What |
|---|---|---|
| `#/login` | everyone | Log in or sign up as client or barber |
| `#/reservar` | client | Choose a barber, a day and a free hour (9:00–19:00); see and cancel your appointments |
| `#/agenda` | barber | Upcoming appointments by day with the client's name; cancel |

### Run tests

Tests start their own PostgreSQL and Kafka containers (Testcontainers), so Docker must be running, but `docker compose up` is not needed.

```bash
./gradlew test
```

On Windows PowerShell, point `JAVA_HOME` to a JDK 21 first if it is not your default:

```powershell
$env:JAVA_HOME="$HOME\.jdks\corretto-21.0.13.1"; .\gradlew test
```

Most tests switch Kafka off and check the events written to the outbox table. `KafkaIntegrationTest` runs `scheduling-service` against a real Kafka with everything on: users arrive from `user-events`, a booking goes through the outbox relay to `appointment-events`, a failed payment from `billing-events` cancels the appointment, and a malformed message ends up in the dead letter topic.

### Stop

```bash
docker compose down        # keep data
docker compose down -v     # also delete the database volumes
```

Kafka has no volume, so `docker compose down` deletes its events. The databases (including each service's copy of users and the outbox) are kept.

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
| `api-gateway` | 8080 | Single entry point: routes `/users`, `/auth`, `/appointments` and `/invoices` | — |
| `user-service` | 8082 | Registers clients and professionals, logs them in (issues JWTs) | `users` (container `users-db`) |
| `scheduling-service` | 8081 | Books, cancels, reschedules and lists appointments; reminders and completion. Keeps a local copy of users | `scheduling` (container `postgres`) |
| `notification-service` | 8083 | Sends an email for every appointment and payment event | `notifications` (container `notifications-db`) |
| `billing-service` | 8084 | Charges appointments when booked, refunds them if cancelled (simulated payments), keeps invoices | `billing` (container `billing-db`) |

### Kafka topics

| Topic | Events | Key | Created by |
|---|---|---|---|
| `user-events` | `UserRegistered` | `userId` | `user-service` |
| `appointment-events` | `AppointmentBooked`, `AppointmentCancelled`, `AppointmentRescheduled`, `AppointmentReminderDue`, `AppointmentCompleted` | `appointmentId` | `scheduling-service` |
| `billing-events` | `PaymentSucceeded`, `PaymentFailed`, `PaymentRefunded` | `invoiceId` | `billing-service` |

Each consumer has its own dead letter topic for messages it could not process: `user-events-dlt` and `billing-events-scheduling-dlt` (scheduling), `appointment-events-dlt` and `billing-events-dlt` (notification), `appointment-events-billing-dlt` (billing).

- All topics have 3 partitions and are created by the service that owns them. Automatic topic creation is disabled in Kafka: otherwise a consumer that starts first would create the topic with a single partition and miss events.
- Events of one appointment share its id as key, so they land in the same partition and are read in order.
- Every event is JSON and carries an `eventId`, so consumers can recognise an event they already processed.

### Services talk through events, not HTTP

`scheduling-service` keeps a local copy of users built from `UserRegistered` events and rejects bookings for professionals or clients it doesn't know. Appointment events carry the client's name and email, so `notification-service` never has to look the user up.

This is **eventually consistent**: a user registered a moment ago may take a fraction of a second to reach `scheduling-service`. Booking in that window returns `400` and can be retried.

## Key design decisions

### Preventing double booking

Instead of locks in Java, PostgreSQL enforces the rule with an exclusion constraint:

```sql
EXCLUDE USING gist (
    professional_id WITH =,
    tstzrange(starts_at, ends_at) WITH &&
) WHERE (status = 'BOOKED')
```

If two bookings for the same professional overlap, the second insert fails and the API returns `409 Conflict`, however many requests arrive at once. Back-to-back slots (10:00–11:00 and 11:00–12:00) are allowed, cancelled appointments free their slot, and rescheduling goes through the same check.

### Transactional outbox: events are never lost

Saving to the database and sending to Kafka are two different systems, so "save, then send" can save the change and lose the event if Kafka is down at that moment.

`user-service`, `scheduling-service` and `billing-service` instead save the event to an `outbox_event` table **in the same transaction** as the change. `OutboxRelay` sends pending events to Kafka every 500 ms, in order, and marks them as published. If Kafka is down, the API keeps working and the events wait in the table until it is back.

```
POST /appointments ──▶ [ appointment + outbox_event ]  (one transaction)
                                    │
               OutboxRelay ─────────┘──▶ Kafka   (retries until it succeeds)
```

- The outbox is a shared Gradle module, `outbox/`. A service only adds `implementation project(':outbox')`: auto-configuration registers the relay, the cleanup job, the metric and the job lock. Each service still creates the `outbox_event` table in its own Flyway migrations, since every service owns its schema.
- Published events are kept for 7 days (`outbox.cleanup.retention`), then deleted every hour. Pending events are never deleted, however old.

### Idempotent consumers, retries and dead letters

The outbox and Kafka deliver **at least once**, so the same event can arrive twice. Every consumer handles that:

- `notification-service` records each `eventId` in a `processed_event` table in the same transaction as sending the email: a repeated event is skipped, and an email that fails is not marked as processed, so it is retried.
- `billing-service` creates at most one invoice per appointment (unique column) and refunds only a paid invoice.
- `scheduling-service`'s user copy is an upsert, and it only cancels an appointment that is still booked.

A message that fails is retried 3 times, 1 second apart, then moved to the consumer's dead letter topic so it doesn't block the messages behind it. Messages that are not valid JSON go straight there, since retrying won't fix them.

### Payment saga: pay when booking, compensate when it fails

Booking and paying happen in two services with two databases, so they can't share a transaction. They form a **saga** (choreography: each service reacts to the other's events, no central coordinator):

```
AppointmentBooked ──▶ billing charges ──▶ PaymentSucceeded              done
                                      └─▶ PaymentFailed ──▶ scheduling cancels the appointment   (compensation)
AppointmentCancelled ──▶ billing refunds a paid invoice ──▶ PaymentRefunded
```

- **Charge**: the price is proportional to the duration, at `billing.price-per-hour-cents` (default 5000 = 50.00 USD per hour), stored as integer cents to avoid floating point errors. Rescheduling keeps the price paid at booking.
- **Compensation**: if the card is declined, `scheduling-service` cancels the appointment, which frees the slot and tells the client. Until then the appointment is `BOOKED` and holds the slot, usually for well under a second.
- **Refund**: cancelling a paid appointment refunds it and the invoice becomes `REFUNDED`. A cancellation after a failed payment has nothing to refund.
- **Once only**: the appointment id (charge) and invoice id (refund) are passed to the payment gateway as idempotency keys, the way real providers prevent double charges on retries.
- **Simulated payments**: `PaymentGateway` accepts every card except for clients whose email starts with `declined`, so a failed payment is easy to try out.

### Scheduled jobs and running several instances

`scheduling-service` runs two jobs every minute: one emits `AppointmentReminderDue` once for each booked appointment starting within 24 hours (rescheduling resets it), the other marks appointments whose end time has passed as `COMPLETED`. Bookings in the past are rejected, and a completed appointment can't be cancelled.

Every service can run more than one instance, but these jobs and the outbox relay must not run on two at once: both would read the same rows and send the same reminder or event twice. Each run first takes a **Postgres advisory lock** named after the job (`JobLock`, `pg_try_advisory_xact_lock`): the instance that gets it does the work, the others skip that run. The lock belongs to the run's transaction, so a crashed instance never leaves it held.

The relay could split the rows between instances instead (`FOR UPDATE SKIP LOCKED`), which is faster, but then two instances could send `AppointmentBooked` and `AppointmentCancelled` of the same appointment in the wrong order. One relay at a time keeps the order.

### Authentication with JWT

`user-service` is the token issuer: `POST /auth/login` checks the password (stored as a bcrypt hash) and returns a JWT signed with its RSA private key. The token says who the caller is (`sub` = user id) and their `role`, and expires after one hour.

`scheduling-service` and `billing-service` check each token **on their own**, with the public key `user-service` publishes at `/.well-known/jwks.json` (fetched once and cached). They never call `user-service` per request, and a token can't be forged without the private key.

- The caller's id always comes from the token, never from the request body: a client books in their own name, only the client or the professional of an appointment can change it (`403` otherwise), and a client only sees their own invoices (someone else's is a `404`, so ids can't be probed).
- The gateway only forwards the `Authorization` header: each service protects itself, so nothing is open if a service is reached without the gateway.
- A development key is committed in `user-service/src/main/resources/jwt/` so the project runs out of the box; in production it comes from a secret (`JWT_PRIVATE_KEY=file:...`).

### Observability: traces and metrics

**Traces** (Jaeger) follow one request across every service. The trace id travels in the `traceparent` header over HTTP and in a message header over Kafka. Events sent by the outbox relay would start a new trace, since they leave later from another thread, so the outbox stores the `traceparent` of the request that created each event and the relay continues it. One booking is a single trace:

```
api-gateway            http post /appointments/**
scheduling-service       http post /appointments
scheduling-service       outbox publish appointment-events   (~0.5 s later: the relay's poll interval)
notification-service       appointment-events process        (confirmation email)
billing-service            appointment-events process        (invoice + charge)
billing-service              outbox publish billing-events
notification-service           billing-events process        (payment email)
scheduling-service             billing-events process        (cancels the appointment if the payment failed)
```

Scheduled jobs are not traced: the relay polls every 500 ms, and a trace per poll would bury the useful ones. Logs include `[traceId-spanId]`, so you can go from a trace to the log lines of every service involved.

**Metrics** (Prometheus + Grafana) show the whole system over time. Prometheus scrapes every service's `/actuator/prometheus` every 5 seconds, and Grafana opens with the **Schedule Appointments** dashboard already loaded from `monitoring/`:

| Panel | What it tells you |
|---|---|
| Requests per second, latency p95, error responses | Traffic and health of each service's HTTP API |
| Bookings | `POST /appointments` by status: booked (201) vs slot taken (409) |
| Outbox: events waiting for Kafka | `outbox_events_pending`, a custom metric: near 0 normally, it climbs while Kafka is down and drains when it is back |
| Kafka messages processed, consumer lag, listener time | Whether consumers keep up with the events |
| Heap used, CPU | JVM of each service |

Latency percentiles come from histogram buckets, so they can be combined across instances, unlike percentiles computed inside each service.

## Deployment (AWS)

```
GitHub push to main ──► CI: tests ──► build 5 images ──► ECR
                                            │
                                            └─► SSM Run Command ──► EC2 (m7i-flex.large): git pull + docker compose up
Client ──HTTPS──► CloudFront ──HTTP──► EC2:80 (api-gateway) ──► services, Kafka, Postgres (Docker network)
```

| Piece | Where | Why |
|---|---|---|
| Infrastructure | [`infra/main.tf`](infra/main.tf) (Terraform) | One EC2 host running [`deploy/compose.prod.yml`](deploy/compose.prod.yml): the whole stack for ~$65/month instead of ~$250 for Fargate + RDS + MSK |
| HTTPS | CloudFront with its default certificate | TLS without buying a domain; the security group only lets CloudFront's IP ranges reach port 80 |
| Secrets | SSM Parameter Store (SecureString) | Terraform generates the database passwords and a new JWT signing key; the dev key in the repo is never used in production |
| CI access to AWS | GitHub OIDC role, `main` branch only | No AWS keys stored in GitHub; credentials last one job |
| Deploys | `aws ssm send-command` runs [`deploy/up.sh`](deploy/up.sh) on the host | No SSH port open, no SSH keys; every deploy is logged in AWS |
| Admin access | SSM Session Manager | Grafana, Jaeger and Mailpit listen on the host's localhost only |

### First deploy

You need an AWS account, the [AWS CLI](https://aws.amazon.com/cli/) and [Terraform](https://developer.hashicorp.com/terraform/install).

```bash
aws login                      # or any other way to get credentials
cd infra
terraform init
terraform apply                # ~5 minutes, CloudFront takes the longest
terraform output               # url, AWS_ROLE_ARN, AWS_REGION, INSTANCE_ID
```

Set the last three outputs as repository variables (Settings → Secrets and variables → Actions → Variables), or with the GitHub CLI:

```bash
for v in AWS_ROLE_ARN AWS_REGION INSTANCE_ID; do gh variable set $v --body "$(terraform output -raw $v)"; done
```

Then push to `main` (or re-run the last CI run). CI tests, pushes the images and deploys; the API is at the `url` output. If the account already has GitHub's OIDC provider, add `-var create_github_oidc_provider=false`.

### Operate

```bash
# Shell on the host (needs the Session Manager plugin for the AWS CLI)
aws ssm start-session --target <INSTANCE_ID>

# Grafana on http://localhost:3000 (use 16686 for Jaeger, 8025 for Mailpit)
aws ssm start-session --target <INSTANCE_ID> --document-name AWS-StartPortForwardingSession \
  --parameters '{"portNumber":["3000"],"localPortNumber":["3000"]}'

# Logs, on the host
cd /opt/app/deploy && sudo docker compose -f compose.prod.yml logs -f api-gateway

# Stop paying: removes everything, including the databases
terraform destroy
```

Limits of this setup: one host, so no high availability, and a reboot or replacement means a few minutes of downtime. Postgres data lives on the host's disk, so there are no managed backups. Kafka's topics are not persisted (the outbox tables are). The Terraform state is local and holds the generated passwords: keep it private.

## API

All requests go through the gateway at `http://localhost:8080`. Everything except registering and logging in needs the token from `/auth/login`, otherwise the answer is `401 Unauthorized`:

```bash
-H "Authorization: Bearer <accessToken>"
```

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
| `GET` | `/users?role=PROFESSIONAL` | Users with a role, by name (the barbers a client can book with) |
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
| `GET` | `/appointments?professionalId={id}&from={instant}` | A professional's appointments by start time, optionally from a time on (paged) |
| `GET` | `/appointments/mine?from={instant}` | The caller's appointments, as client or professional (paged) |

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
├── Dockerfile                 # shared by all services (SERVICE build arg)
├── settings.gradle            # lists every module
├── .github/workflows/ci.yml   # build and tests on every push
├── monitoring/                # Prometheus scrape config, Grafana datasource and dashboard
├── outbox/                    # shared library: outbox, relay, cleanup, metric, job lock (auto-configured)
├── api-gateway/               # routes only, configured in application.yml
├── user-service/              # registration, login, JWT issuing
├── scheduling-service/        # appointments, reminder and completion jobs, user copy, payment compensation
├── notification-service/      # appointment and payment emails, idempotency
└── billing-service/           # invoices, simulated payment gateway, refunds
```

Each service except the gateway follows the same layout: `src/main/java` (code), `src/main/resources/db/migration` (Flyway), `src/test/java` (Testcontainers tests).
