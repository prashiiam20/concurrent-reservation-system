package com.infosys.sp.reservation.service;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class HoldExpiryScheduler {

    private final ReservationService reservationService;

    public HoldExpiryScheduler(ReservationService reservationService) {
        this.reservationService = reservationService;
    }

    @Scheduled(fixedDelayString = "${reservation.expiry-poll-ms:10000}")
    public void cleanupExpiredHolds() {
        reservationService.expireStaleHolds();
    }
}
