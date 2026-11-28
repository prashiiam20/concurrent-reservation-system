package com.infosys.sp.reservation.controller;

import com.infosys.sp.reservation.domain.ReservationAuditLog;
import com.infosys.sp.reservation.dto.BatchHoldRequest;
import com.infosys.sp.reservation.dto.HoldRequest;
import com.infosys.sp.reservation.dto.ReservationResponse;
import com.infosys.sp.reservation.service.ReservationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/reservations")
@Tag(name = "Reservations", description = "Idempotent hold, confirm, cancel, and expiry endpoints")
public class ReservationController {

    private final ReservationService reservationService;

    public ReservationController(ReservationService reservationService) {
        this.reservationService = reservationService;
    }

    @GetMapping
    @Operation(summary = "List reservations", description = "Returns all reservations ordered by creation time descending")
    public List<ReservationResponse> listReservations() {
        return reservationService.listReservations();
    }

    @PostMapping("/hold")
    @Operation(summary = "Hold a parking slot", description = "Places a temporary HELD reservation using PESSIMISTIC or OPTIMISTIC locking; idempotent on idempotencyKey")
    public ResponseEntity<ReservationResponse> hold(@Valid @RequestBody HoldRequest request) {
        ReservationResponse response = reservationService.holdResource(request);
        HttpStatus status = response.idempotentReplay() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(response);
    }

    @PostMapping("/hold-batch")
    @Operation(summary = "Atomically hold multiple slots", description = "Locks slots in ascending ID order to prevent deadlocks; all-or-nothing")
    public ResponseEntity<List<ReservationResponse>> holdBatch(@Valid @RequestBody BatchHoldRequest request) {
        List<ReservationResponse> responses = reservationService.holdBatch(request);
        boolean allReplays = responses.stream().allMatch(ReservationResponse::idempotentReplay);
        return ResponseEntity.status(allReplays ? HttpStatus.OK : HttpStatus.CREATED).body(responses);
    }

    @PostMapping("/{id}/confirm")
    @Operation(summary = "Confirm a held reservation", description = "Transitions HELD -> CONFIRMED")
    public ReservationResponse confirm(@PathVariable Long id) {
        return reservationService.confirmReservation(id);
    }

    @PostMapping("/{id}/cancel")
    @Operation(summary = "Cancel a reservation", description = "Transitions HELD/CONFIRMED -> CANCELLED and releases slot to AVAILABLE")
    public ReservationResponse cancel(@PathVariable Long id) {
        return reservationService.cancelReservation(id);
    }

    @PostMapping("/expire-now")
    @Operation(summary = "Trigger hold expiry", description = "Manually runs the stale hold cleanup job")
    public Map<String, Integer> expireNow() {
        int expired = reservationService.expireStaleHolds();
        return Map.of("expiredCount", expired);
    }

    @GetMapping("/audit-logs")
    @Operation(summary = "List state transition audit logs")
    public List<ReservationAuditLog> auditLogs() {
        return reservationService.listAuditLogs();
    }
}
