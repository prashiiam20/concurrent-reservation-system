package com.infosys.sp.reservation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

public record BatchHoldRequest(
        @NotEmpty(message = "resourceIds must not be empty")
        @Size(max = 10, message = "Cannot hold more than 10 slots in a single batch")
        List<@NotNull Long> resourceIds,

        @NotNull(message = "userId is required")
        Long userId,

        @NotBlank(message = "idempotencyKey is required")
        @Size(max = 50, message = "idempotencyKey must be at most 50 characters")
        String idempotencyKey
) {
}
