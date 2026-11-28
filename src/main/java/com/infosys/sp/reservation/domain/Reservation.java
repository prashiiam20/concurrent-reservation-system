package com.infosys.sp.reservation.domain;

import jakarta.persistence.*;
import java.time.OffsetDateTime;

@Entity
@Table(name = "reservations")
public class Reservation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "resource_id", nullable = false)
    private Long resourceId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ReservationStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "locking_strategy", nullable = false, length = 20)
    private LockingStrategy lockingStrategy;

    @Column(name = "idempotency_key", nullable = false, unique = true, length = 64)
    private String idempotencyKey;

    @Column(name = "hold_expires_at")
    private OffsetDateTime holdExpiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    @Column(name = "confirmed_at")
    private OffsetDateTime confirmedAt;

    protected Reservation() {}

    public Reservation(Long resourceId,
                       Long userId,
                       ReservationStatus status,
                       LockingStrategy lockingStrategy,
                       String idempotencyKey,
                       OffsetDateTime holdExpiresAt) {
        this.resourceId = resourceId;
        this.userId = userId;
        this.status = status;
        this.lockingStrategy = lockingStrategy;
        this.idempotencyKey = idempotencyKey;
        this.holdExpiresAt = holdExpiresAt;
    }

    public Long getId() { return id; }
    public Long getResourceId() { return resourceId; }
    public Long getUserId() { return userId; }
    public ReservationStatus getStatus() { return status; }
    public void setStatus(ReservationStatus status) { this.status = status; }
    public LockingStrategy getLockingStrategy() { return lockingStrategy; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public OffsetDateTime getHoldExpiresAt() { return holdExpiresAt; }
    public void setHoldExpiresAt(OffsetDateTime holdExpiresAt) { this.holdExpiresAt = holdExpiresAt; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public OffsetDateTime getConfirmedAt() { return confirmedAt; }
    public void setConfirmedAt(OffsetDateTime confirmedAt) { this.confirmedAt = confirmedAt; }
}
