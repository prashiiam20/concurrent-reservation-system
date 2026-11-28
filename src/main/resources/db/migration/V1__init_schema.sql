-- Core resources table (Parking Slots)
CREATE TABLE resources (
    id          BIGSERIAL PRIMARY KEY,
    name        VARCHAR(100) NOT NULL UNIQUE,
    location    VARCHAR(200) NOT NULL,
    status      VARCHAR(20)  NOT NULL DEFAULT 'AVAILABLE',
    version     INT          NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_resource_status CHECK (status IN ('AVAILABLE', 'HELD', 'CONFIRMED'))
);

-- Reservations table tracking the full lifecycle
CREATE TABLE reservations (
    id                BIGSERIAL PRIMARY KEY,
    resource_id       BIGINT      NOT NULL REFERENCES resources(id),
    user_id           BIGINT      NOT NULL,
    status            VARCHAR(20) NOT NULL,
    locking_strategy  VARCHAR(20) NOT NULL DEFAULT 'PESSIMISTIC',
    idempotency_key   VARCHAR(64) NOT NULL UNIQUE,
    hold_expires_at   TIMESTAMPTZ,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    confirmed_at      TIMESTAMPTZ,
    CONSTRAINT chk_reservation_status CHECK (status IN ('HELD', 'CONFIRMED', 'CANCELLED', 'EXPIRED')),
    CONSTRAINT chk_locking_strategy CHECK (locking_strategy IN ('PESSIMISTIC', 'OPTIMISTIC'))
);

-- CRITICAL DEFENSE-IN-DEPTH SAFEGUARD:
-- Guarantees at the database level that at most ONE active reservation
-- (HELD or CONFIRMED) can exist per resource at any instant.
CREATE UNIQUE INDEX idx_one_active_reservation
    ON reservations (resource_id)
    WHERE status IN ('HELD', 'CONFIRMED');

-- Composite index for fast availability & active reservation lookups
CREATE INDEX idx_reservations_resource_status
    ON reservations (resource_id, status);

-- Partial index for the background expiry scheduler
CREATE INDEX idx_reservations_held_expiry
    ON reservations (hold_expires_at)
    WHERE status = 'HELD';

-- Audit log capturing every state transition for observability & debugging
CREATE TABLE reservation_audit_log (
    id              BIGSERIAL PRIMARY KEY,
    reservation_id  BIGINT      REFERENCES reservations(id),
    resource_id     BIGINT      NOT NULL REFERENCES resources(id),
    from_status     VARCHAR(20),
    to_status       VARCHAR(20) NOT NULL,
    actor_user_id   BIGINT,
    strategy        VARCHAR(20),
    note            VARCHAR(255),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_audit_resource_created
    ON reservation_audit_log (resource_id, created_at DESC);
