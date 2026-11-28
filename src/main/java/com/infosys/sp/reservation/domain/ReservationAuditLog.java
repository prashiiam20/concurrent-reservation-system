package com.infosys.sp.reservation.domain;

import jakarta.persistence.*;
import java.time.OffsetDateTime;

@Entity
@Table(name = "reservation_audit_log")
public class ReservationAuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "reservation_id")
    private Long reservationId;

    @Column(name = "resource_id", nullable = false)
    private Long resourceId;

    @Column(name = "from_status", length = 20)
    private String fromStatus;

    @Column(name = "to_status", nullable = false, length = 20)
    private String toStatus;

    @Column(name = "actor_user_id")
    private Long actorUserId;

    @Column(length = 20)
    private String strategy;

    @Column(length = 255)
    private String note;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    protected ReservationAuditLog() {}

    public ReservationAuditLog(Long reservationId,
                               Long resourceId,
                               String fromStatus,
                               String toStatus,
                               Long actorUserId,
                               String strategy,
                               String note) {
        this.reservationId = reservationId;
        this.resourceId = resourceId;
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.actorUserId = actorUserId;
        this.strategy = strategy;
        this.note = note;
    }

    public Long getId() { return id; }
    public Long getReservationId() { return reservationId; }
    public Long getResourceId() { return resourceId; }
    public String getFromStatus() { return fromStatus; }
    public String getToStatus() { return toStatus; }
    public Long getActorUserId() { return actorUserId; }
    public String getStrategy() { return strategy; }
    public String getNote() { return note; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
}
