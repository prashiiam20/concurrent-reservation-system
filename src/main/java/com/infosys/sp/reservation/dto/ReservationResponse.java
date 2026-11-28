package com.infosys.sp.reservation.dto;

import com.infosys.sp.reservation.domain.LockingStrategy;
import com.infosys.sp.reservation.domain.Reservation;
import com.infosys.sp.reservation.domain.ReservationStatus;

import java.time.OffsetDateTime;

public record ReservationResponse(
        Long id,
        Long resourceId,
        Long userId,
        ReservationStatus status,
        LockingStrategy lockingStrategy,
        String idempotencyKey,
        OffsetDateTime holdExpiresAt,
        OffsetDateTime createdAt,
        OffsetDateTime confirmedAt,
        boolean idempotentReplay
) {
    public static ReservationResponse from(Reservation r, boolean idempotentReplay) {
        return new ReservationResponse(
                r.getId(),
                r.getResourceId(),
                r.getUserId(),
                r.getStatus(),
                r.getLockingStrategy(),
                r.getIdempotencyKey(),
                r.getHoldExpiresAt(),
                r.getCreatedAt(),
                r.getConfirmedAt(),
                idempotentReplay
        );
    }
}
