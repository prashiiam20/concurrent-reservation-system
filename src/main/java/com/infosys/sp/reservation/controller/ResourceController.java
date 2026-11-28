package com.infosys.sp.reservation.controller;

import com.infosys.sp.reservation.domain.ResourceStatus;
import com.infosys.sp.reservation.dto.ResourceResponse;
import com.infosys.sp.reservation.service.ReservationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/resources")
@Tag(name = "Resources", description = "Parking slot inventory & availability")
public class ResourceController {

    private final ReservationService reservationService;

    public ResourceController(ReservationService reservationService) {
        this.reservationService = reservationService;
    }

    @GetMapping
    @Operation(summary = "List parking slots", description = "Returns all parking slots, optionally filtered by status (AVAILABLE, HELD, CONFIRMED)")
    public List<ResourceResponse> listResources(@RequestParam(required = false) ResourceStatus status) {
        return reservationService.listResources(status);
    }
}
