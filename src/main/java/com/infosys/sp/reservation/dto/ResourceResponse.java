package com.infosys.sp.reservation.dto;

import com.infosys.sp.reservation.domain.ParkingResource;
import com.infosys.sp.reservation.domain.ResourceStatus;

import java.time.OffsetDateTime;

public record ResourceResponse(
        Long id,
        String name,
        String location,
        ResourceStatus status,
        Integer version,
        OffsetDateTime createdAt
) {
    public static ResourceResponse from(ParkingResource r) {
        return new ResourceResponse(
                r.getId(),
                r.getName(),
                r.getLocation(),
                r.getStatus(),
                r.getVersion(),
                r.getCreatedAt()
        );
    }
}
