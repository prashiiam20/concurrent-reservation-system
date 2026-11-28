# Concurrent Resource Reservation System (Anti-Double-Booking)

A production-style **Java 17 + Spring Boot 3 + PostgreSQL** backend that solves the **double-booking problem** in high-contention resource allocation (parking slots) using database-level locking, idempotent APIs, an explicit state machine, and a defense-in-depth partial unique index.

---

## 1. Problem Statement
In high-contention resource systems—parking slots, hospital beds, appointment slots—two users can attempt to reserve the same resource at the exact same millisecond. Naive `SELECT` → `UPDATE` implementations suffer from **Time-of-Check to Time-of-Use (TOCTOU)** race conditions, allowing double-bookings under concurrent load.

This system guarantees **zero double-bookings** under high concurrency using:
1. **Pessimistic Row-Level Locking** (`SELECT ... FOR UPDATE` with lock timeout)
2. **Optimistic Concurrency Control** (`WHERE version = ? AND status = 'AVAILABLE'`)
3. **Database Defense-in-Depth** (`CREATE UNIQUE INDEX idx_one_active_reservation ON reservations (resource_id) WHERE status IN ('HELD', 'CONFIRMED')`)
4. **Idempotent Hold API** (`idempotency_key` UUID with `UNIQUE` constraint)
5. **State Machine + Background Expiry Scheduler** (`AVAILABLE → HELD → CONFIRMED → CANCELLED / EXPIRED`)

---

## 2. Architecture

```text
Browser Demo UI (/) & Python Load Test (scripts/load_test.py)
        │
        ▼
REST API (Spring Boot 3, Java 17)
  ├── ResourceController       (GET /api/resources)
  ├── ReservationController    (POST /hold, /confirm, /cancel, /expire-now)
  ├── ReservationService       (READ_COMMITTED tx, Pessimistic & Optimistic locking, Idempotency)
  └── HoldExpiryScheduler      (@Scheduled cleanup of stale HELD reservations)
        │
        ▼
PostgreSQL 16 (Flyway Migrations)
  ├── resources                (id, name, location, status, version)
  ├── reservations             (id, resource_id, user_id, status, idempotency_key, hold_expires_at)
  ├── idx_one_active_reservation (Partial UNIQUE index on resource_id WHERE status IN ('HELD','CONFIRMED'))
  └── reservation_audit_log    (Immutable state-transition log)
```

---

## 3. Database Schema & Defense-in-Depth

See [`V1__init_schema.sql`](src/main/resources/db/migration/V1__init_schema.sql):
- **Partial Unique Index (`idx_one_active_reservation`)**: Even if an application bug bypassed locking, PostgreSQL itself rejects a second `HELD` or `CONFIRMED` row for the same `resource_id`.
- **Composite Index (`idx_reservations_resource_status`)**: Speeds up active reservation lookups.
- **Partial Expiry Index (`idx_reservations_held_expiry`)**: Indexes only `WHERE status = 'HELD'` so the background expiry job scans a tiny index.

---

## 4. Quick Start (Docker Compose)

```bash
docker compose up --build
```

Once running:
- **Interactive Demo UI**: http://localhost:8080/
- **Swagger / OpenAPI Docs**: http://localhost:8080/swagger-ui.html
- **Health Check**: http://localhost:8080/actuator/health

### Run the 50-Thread Concurrency Benchmark

```bash
python3 scripts/load_test.py
```

The script tests:
- 50 concurrent `POST /api/reservations/hold` requests on the **same slot** (`PESSIMISTIC` and `OPTIMISTIC`) → asserts **1 × `201 Created`** and **49 × `409 Conflict`**.
- Concurrent requests across **all distinct slots** → asserts **0 false conflicts**.
- **Idempotency retry** with the same `idempotencyKey` → asserts `200 OK` with `idempotentReplay: true`.

---

## 5. Key API Endpoints

| Method | Endpoint | Description |
|---|---|---|
| `GET` | `/api/resources?status=AVAILABLE` | List parking slots (optional status filter) |
| `POST` | `/api/reservations/hold` | Hold a slot (`strategy`: `PESSIMISTIC` or `OPTIMISTIC`) |
| `POST` | `/api/reservations/{id}/confirm` | Confirm a `HELD` reservation (`HELD → CONFIRMED`) |
| `POST` | `/api/reservations/{id}/cancel` | Cancel and release slot (`HELD/CONFIRMED → CANCELLED`) |
| `POST` | `/api/reservations/expire-now` | Trigger stale hold expiry immediately |
| `GET` | `/api/reservations/audit-logs` | View state-transition audit trail |

---

## 6. Hard Problems Solved (Interview Talking Points)
1. **Pessimistic vs. Optimistic Locking**: Both are implemented side-by-side in `ReservationService` so their latency and contention behavior can be compared directly.
2. **Transaction Isolation**: Uses `READ COMMITTED` paired with `SELECT ... FOR UPDATE` (pessimistic) or atomic `UPDATE ... WHERE version = ? AND status = 'AVAILABLE'` (optimistic) to avoid `SERIALIZABLE` serialization-failure retry storms while preserving strict correctness.
3. **Idempotency**: Client-supplied `idempotencyKey` prevents duplicate holds on double-clicks or network retries.
4. **Abandoned Holds**: `HoldExpiryScheduler` automatically transitions expired `HELD` reservations to `EXPIRED` and releases the slot back to `AVAILABLE`.
