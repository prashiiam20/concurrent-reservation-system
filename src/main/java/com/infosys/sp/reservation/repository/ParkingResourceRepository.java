package com.infosys.sp.reservation.repository;

import com.infosys.sp.reservation.domain.ParkingResource;
import com.infosys.sp.reservation.domain.ResourceStatus;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ParkingResourceRepository extends JpaRepository<ParkingResource, Long> {

    List<ParkingResource> findAllByOrderByIdAsc();

    List<ParkingResource> findByStatusOrderByIdAsc(ResourceStatus status);

    /**
     * Pessimistic row-level lock: emits SELECT ... FOR UPDATE with a 3s lock timeout.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints({@QueryHint(name = "jakarta.persistence.lock.timeout", value = "3000")})
    @Query("SELECT r FROM ParkingResource r WHERE r.id = :id")
    Optional<ParkingResource> findByIdWithPessimisticLock(@Param("id") Long id);

    /**
     * Deadlock-free batch lock: locks multiple resources in deterministic ascending ID order.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints({@QueryHint(name = "jakarta.persistence.lock.timeout", value = "3000")})
    @Query("SELECT r FROM ParkingResource r WHERE r.id IN :ids ORDER BY r.id ASC")
    List<ParkingResource> findAllByIdInWithPessimisticLock(@Param("ids") List<Long> ids);

    /**
     * Optimistic compare-and-swap update: succeeds (returns 1) iff the slot is still
     * AVAILABLE and its version matches what the caller observed.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE ParkingResource r
               SET r.status = com.infosys.sp.reservation.domain.ResourceStatus.HELD,
                   r.version = r.version + 1
             WHERE r.id = :id
               AND r.version = :expectedVersion
               AND r.status = com.infosys.sp.reservation.domain.ResourceStatus.AVAILABLE
            """)
    int tryOptimisticHold(@Param("id") Long id, @Param("expectedVersion") Integer expectedVersion);
}
