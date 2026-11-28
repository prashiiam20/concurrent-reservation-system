package com.infosys.sp.reservation.repository;

import com.infosys.sp.reservation.domain.ReservationAuditLog;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ReservationAuditLogRepository extends JpaRepository<ReservationAuditLog, Long> {
    List<ReservationAuditLog> findTop50ByOrderByCreatedAtDesc();
}
