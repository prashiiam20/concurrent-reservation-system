package com.infosys.sp.reservation.dto;

import com.infosys.sp.reservation.domain.LockingStrategy;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record HoldRequest(
        @NotNull(message = "resourceId is required")
        Long resourceId,

        @NotNull(message = "userId is required")
        Long userId,

        @NotBlank(message = "idempotencyKey is required")
        @Size(max = 64, message = "idempotencyKey must be at most 64 characters")
        String idempotencyKey,

        LockingStrategy strategy,
        Integer maxRetries
) {
    public HoldRequest(Long resourceId, Long userId, String idempotencyKey, LockingStrategy strategy) {
        this(resourceId, userId, idempotencyKey, strategy, null);
    }

    public LockingStrategy resolvedStrategy() {
        return strategy != null ? strategy : LockingStrategy.PESSIMISTIC;
    }
}
