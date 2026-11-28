package com.infosys.sp.reservation.service;

import com.infosys.sp.reservation.domain.*;
import com.infosys.sp.reservation.dto.BatchHoldRequest;
import com.infosys.sp.reservation.dto.HoldRequest;
import com.infosys.sp.reservation.dto.ReservationResponse;
import com.infosys.sp.reservation.dto.ResourceResponse;
import com.infosys.sp.reservation.exception.InvalidStateTransitionException;
import com.infosys.sp.reservation.exception.ResourceConflictException;
import com.infosys.sp.reservation.exception.ResourceNotFoundException;
import com.infosys.sp.reservation.repository.ParkingResourceRepository;
import com.infosys.sp.reservation.repository.ReservationAuditLogRepository;
import com.infosys.sp.reservation.repository.ReservationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class ReservationService {

    private static final Logger log = LoggerFactory.getLogger(ReservationService.class);

    private final ParkingResourceRepository resourceRepository;
    private final ReservationRepository reservationRepository;
    private final ReservationAuditLogRepository auditLogRepository;
    private final TransactionTemplate writeTxTemplate;
    private final TransactionTemplate readTxTemplate;
    private final long holdTtlSeconds;
    private final int defaultOptimisticMaxRetries;

    public ReservationService(
            ParkingResourceRepository resourceRepository,
            ReservationRepository reservationRepository,
            ReservationAuditLogRepository auditLogRepository,
            PlatformTransactionManager txManager,
            @Value("${reservation.hold-ttl-seconds:300}") long holdTtlSeconds,
            @Value("${reservation.optimistic-max-retries:3}") int defaultOptimisticMaxRetries) {
        this.resourceRepository = resourceRepository;
        this.reservationRepository = reservationRepository;
        this.auditLogRepository = auditLogRepository;
        this.holdTtlSeconds = holdTtlSeconds;
        this.defaultOptimisticMaxRetries = defaultOptimisticMaxRetries;

        this.writeTxTemplate = new TransactionTemplate(txManager);
        this.writeTxTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);

        this.readTxTemplate = new TransactionTemplate(txManager);
        this.readTxTemplate.setReadOnly(true);
    }

    @Transactional(readOnly = true)
    public List<ResourceResponse> listResources(ResourceStatus status) {
        List<ParkingResource> list = (status == null)
                ? resourceRepository.findAllByOrderByIdAsc()
                : resourceRepository.findByStatusOrderByIdAsc(status);
        return list.stream().map(ResourceResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public List<ReservationResponse> listReservations() {
        return reservationRepository.findAllByOrderByCreatedAtDesc().stream()
                .map(r -> ReservationResponse.from(r, false))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ReservationAuditLog> listAuditLogs() {
        return auditLogRepository.findTop50ByOrderByCreatedAtDesc();
    }

    /**
     * Places a temporary HELD reservation using PESSIMISTIC or OPTIMISTIC locking.
     * Race-proof idempotency: if two identical requests with the same
     * idempotencyKey
     * collide on the UNIQUE constraint, the loser replays the winner's reservation
     * (200 OK).
     * Optimistic CAS conflicts retry with bounded exponential backoff + jitter.
     */
    public ReservationResponse holdResource(HoldRequest request) {
        Optional<Reservation> existing = readTxTemplate.execute(
                status -> reservationRepository.findByIdempotencyKey(request.idempotencyKey()));
        if (existing != null && existing.isPresent()) {
            return ReservationResponse.from(existing.get(), true);
        }

        LockingStrategy strategy = request.resolvedStrategy();
        int maxRetries = (strategy == LockingStrategy.OPTIMISTIC)
                ? (request.maxRetries() != null ? Math.max(0, request.maxRetries()) : defaultOptimisticMaxRetries)
                : 0;

        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            try {
                return writeTxTemplate.execute(txStatus -> switch (strategy) {
                    case PESSIMISTIC -> holdWithPessimisticLock(request);
                    case OPTIMISTIC -> holdWithOptimisticLock(request);
                });
            } catch (OptimisticCasConflictException ex) {
                if (attempt >= maxRetries) {
                    throw new ResourceConflictException(ex.getMessage());
                }
                sleepWithJitter(attempt);
            } catch (DataIntegrityViolationException ex) {
                Optional<Reservation> winner = readTxTemplate.execute(
                        txStatus -> reservationRepository.findByIdempotencyKey(request.idempotencyKey()));
                if (winner != null && winner.isPresent()) {
                    return ReservationResponse.from(winner.get(), true);
                }
                throw ex;
            }
        }
        throw new ResourceConflictException("Unable to acquire hold after retries");
    }

    /**
     * Deadlock-free multi-slot atomic hold:
     * Deduplicates and sorts resourceIds in ascending order before acquiring
     * SELECT ... FOR UPDATE row locks, eliminating circular-wait deadlocks.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public List<ReservationResponse> holdBatch(BatchHoldRequest request) {
        List<Long> sortedIds = request.resourceIds().stream()
                .distinct()
                .sorted()
                .toList();

        List<ParkingResource> resources = resourceRepository.findAllByIdInWithPessimisticLock(sortedIds);
        if (resources.size() != sortedIds.size()) {
            throw new ResourceNotFoundException("One or more requested slots do not exist");
        }

        for (ParkingResource resource : resources) {
            if (resource.getStatus() != ResourceStatus.AVAILABLE) {
                throw new ResourceConflictException(
                        "Batch aborted: slot " + resource.getName() + " is currently " + resource.getStatus());
            }
        }

        OffsetDateTime expiresAt = OffsetDateTime.now().plusSeconds(holdTtlSeconds);
        List<ReservationResponse> responses = new ArrayList<>(resources.size());

        for (ParkingResource resource : resources) {
            String itemKey = request.idempotencyKey() + ":" + resource.getId();
            Optional<Reservation> existing = reservationRepository.findByIdempotencyKey(itemKey);
            if (existing.isPresent()) {
                responses.add(ReservationResponse.from(existing.get(), true));
                continue;
            }

            resource.setStatus(ResourceStatus.HELD);
            resourceRepository.save(resource);

            Reservation reservation = reservationRepository.save(new Reservation(
                    resource.getId(),
                    request.userId(),
                    ReservationStatus.HELD,
                    LockingStrategy.PESSIMISTIC,
                    itemKey,
                    expiresAt));

            auditLogRepository.save(new ReservationAuditLog(
                    reservation.getId(),
                    resource.getId(),
                    ResourceStatus.AVAILABLE.name(),
                    ReservationStatus.HELD.name(),
                    request.userId(),
                    LockingStrategy.PESSIMISTIC.name(),
                    "Batch hold (sorted lock order)"));
            responses.add(ReservationResponse.from(reservation, false));
        }
        return responses;
    }

    private ReservationResponse holdWithPessimisticLock(HoldRequest request) {
        ParkingResource resource = resourceRepository.findByIdWithPessimisticLock(request.resourceId())
                .orElseThrow(() -> new ResourceNotFoundException("Resource not found: " + request.resourceId()));

        if (resource.getStatus() != ResourceStatus.AVAILABLE) {
            throw new ResourceConflictException(
                    "Slot " + resource.getName() + " is currently " + resource.getStatus());
        }

        resource.setStatus(ResourceStatus.HELD);
        resourceRepository.save(resource);

        Reservation reservation = createHeldReservation(request, LockingStrategy.PESSIMISTIC);
        auditLogRepository.save(new ReservationAuditLog(
                reservation.getId(),
                resource.getId(),
                ResourceStatus.AVAILABLE.name(),
                ReservationStatus.HELD.name(),
                request.userId(),
                LockingStrategy.PESSIMISTIC.name(),
                "Held via SELECT ... FOR UPDATE"));

        return ReservationResponse.from(reservation, false);
    }

    private ReservationResponse holdWithOptimisticLock(HoldRequest request) {
        ParkingResource resource = resourceRepository.findById(request.resourceId())
                .orElseThrow(() -> new ResourceNotFoundException("Resource not found: " + request.resourceId()));

        if (resource.getStatus() != ResourceStatus.AVAILABLE) {
            throw new ResourceConflictException(
                    "Slot " + resource.getName() + " is currently " + resource.getStatus());
        }

        int updated = resourceRepository.tryOptimisticHold(resource.getId(), resource.getVersion());
        if (updated == 0) {
            throw new OptimisticCasConflictException(
                    "Optimistic lock conflict on slot " + resource.getName() + "; concurrent update detected");
        }

        Reservation reservation = createHeldReservation(request, LockingStrategy.OPTIMISTIC);
        auditLogRepository.save(new ReservationAuditLog(
                reservation.getId(),
                resource.getId(),
                ResourceStatus.AVAILABLE.name(),
                ReservationStatus.HELD.name(),
                request.userId(),
                LockingStrategy.OPTIMISTIC.name(),
                "Held via optimistic version=" + resource.getVersion()));

        return ReservationResponse.from(reservation, false);
    }

    private void sleepWithJitter(int attempt) {
        long baseMs = 5L * (1L << Math.min(attempt, 4));
        long jitterMs = ThreadLocalRandom.current().nextLong(2, 12);
        try {
            Thread.sleep(baseMs + jitterMs);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    private static final class OptimisticCasConflictException extends RuntimeException {
        OptimisticCasConflictException(String message) {
            super(message);
        }
    }

    private Reservation createHeldReservation(HoldRequest request, LockingStrategy strategy) {
        OffsetDateTime expiresAt = OffsetDateTime.now().plusSeconds(holdTtlSeconds);
        Reservation reservation = new Reservation(
                request.resourceId(),
                request.userId(),
                ReservationStatus.HELD,
                strategy,
                request.idempotencyKey(),
                expiresAt);
        return reservationRepository.save(reservation);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ReservationResponse confirmReservation(Long reservationId) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation not found: " + reservationId));

        ParkingResource resource = resourceRepository.findByIdWithPessimisticLock(reservation.getResourceId())
                .orElseThrow(() -> new ResourceNotFoundException("Resource not found: " + reservation.getResourceId()));

        if (reservation.getStatus() == ReservationStatus.CONFIRMED) {
            return ReservationResponse.from(reservation, true);
        }
        if (reservation.getStatus() != ReservationStatus.HELD) {
            throw new InvalidStateTransitionException(
                    "Cannot confirm reservation in status " + reservation.getStatus());
        }
        if (reservation.getHoldExpiresAt() != null && reservation.getHoldExpiresAt().isBefore(OffsetDateTime.now())) {
            throw new InvalidStateTransitionException("Reservation hold has already expired");
        }

        OffsetDateTime now = OffsetDateTime.now();
        reservation.setStatus(ReservationStatus.CONFIRMED);
        reservation.setConfirmedAt(now);
        reservation.setHoldExpiresAt(null);
        reservationRepository.save(reservation);

        resource.setStatus(ResourceStatus.CONFIRMED);
        resourceRepository.save(resource);

        auditLogRepository.save(new ReservationAuditLog(
                reservation.getId(),
                resource.getId(),
                ReservationStatus.HELD.name(),
                ReservationStatus.CONFIRMED.name(),
                reservation.getUserId(),
                reservation.getLockingStrategy().name(),
                "Reservation confirmed"));

        return ReservationResponse.from(reservation, false);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ReservationResponse cancelReservation(Long reservationId) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation not found: " + reservationId));

        ParkingResource resource = resourceRepository.findByIdWithPessimisticLock(reservation.getResourceId())
                .orElseThrow(() -> new ResourceNotFoundException("Resource not found: " + reservation.getResourceId()));

        if (reservation.getStatus() == ReservationStatus.CANCELLED) {
            return ReservationResponse.from(reservation, true);
        }
        if (reservation.getStatus() != ReservationStatus.HELD
                && reservation.getStatus() != ReservationStatus.CONFIRMED) {
            throw new InvalidStateTransitionException(
                    "Cannot cancel reservation in status " + reservation.getStatus());
        }

        String previousStatus = reservation.getStatus().name();
        reservation.setStatus(ReservationStatus.CANCELLED);
        reservation.setHoldExpiresAt(null);
        reservationRepository.save(reservation);

        resource.setStatus(ResourceStatus.AVAILABLE);
        resourceRepository.save(resource);

        auditLogRepository.save(new ReservationAuditLog(
                reservation.getId(),
                resource.getId(),
                previousStatus,
                ReservationStatus.CANCELLED.name(),
                reservation.getUserId(),
                reservation.getLockingStrategy().name(),
                "Reservation cancelled; slot released"));

        return ReservationResponse.from(reservation, false);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int expireStaleHolds() {
        List<Reservation> expired = reservationRepository.findExpiredHolds(OffsetDateTime.now());
        int count = 0;
        for (Reservation reservation : expired) {
            ParkingResource resource = resourceRepository.findByIdWithPessimisticLock(reservation.getResourceId())
                    .orElse(null);
            if (resource == null) {
                continue;
            }
            if (reservation.getStatus() != ReservationStatus.HELD) {
                continue;
            }
            reservation.setStatus(ReservationStatus.EXPIRED);
            reservationRepository.save(reservation);

            if (resource.getStatus() == ResourceStatus.HELD) {
                resource.setStatus(ResourceStatus.AVAILABLE);
                resourceRepository.save(resource);
            }

            auditLogRepository.save(new ReservationAuditLog(
                    reservation.getId(),
                    resource.getId(),
                    ReservationStatus.HELD.name(),
                    ReservationStatus.EXPIRED.name(),
                    reservation.getUserId(),
                    reservation.getLockingStrategy().name(),
                    "Hold expired by background scheduler"));
            count++;
        }
        if (count > 0) {
            log.info("Expired {} stale HELD reservation(s)", count);
        }
        return count;
    }
}
