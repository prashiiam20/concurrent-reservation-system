package com.infosys.sp.reservation.repository;

import com.infosys.sp.reservation.domain.Reservation;
import com.infosys.sp.reservation.domain.ReservationStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ReservationRepository extends JpaRepository<Reservation, Long> {

    Optional<Reservation> findByIdempotencyKey(String idempotencyKey);

    Optional<Reservation> findByResourceIdAndStatusIn(Long resourceId, Collection<ReservationStatus> statuses);

    List<Reservation> findAllByOrderByCreatedAtDesc();

    @Query("""
            SELECT r FROM Reservation r
             WHERE r.status = com.infosys.sp.reservation.domain.ReservationStatus.HELD
               AND r.holdExpiresAt < :now
            """)
    List<Reservation> findExpiredHolds(@Param("now") OffsetDateTime now);
}
