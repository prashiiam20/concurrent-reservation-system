package com.infosys.sp.reservation;

import com.infosys.sp.reservation.domain.LockingStrategy;
import com.infosys.sp.reservation.dto.HoldRequest;
import com.infosys.sp.reservation.dto.ReservationResponse;
import com.infosys.sp.reservation.service.ReservationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Integration concurrency test against PostgreSQL.
 * Run with: mvn test (requires PostgreSQL running on localhost:5432/reservation_db)
 */
@SpringBootTest
@ActiveProfiles("test")
class ReservationConcurrencyTest {

    @Autowired
    private ReservationService reservationService;

    @Test
    void pessimisticLock_50ConcurrentRequestsOnSameSlot_exactlyOneWins() throws InterruptedException {
        runSameSlotRace(1L, LockingStrategy.PESSIMISTIC, 50);
    }

    @Test
    void optimisticLock_50ConcurrentRequestsOnSameSlot_exactlyOneWins() throws InterruptedException {
        runSameSlotRace(2L, LockingStrategy.OPTIMISTIC, 50);
    }

    private void runSameSlotRace(Long resourceId, LockingStrategy strategy, int threads) throws InterruptedException {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger(0);
        AtomicInteger conflicts = new AtomicInteger(0);
        List<ReservationResponse> created = new CopyOnWriteArrayList<>();

        for (int i = 0; i < threads; i++) {
            final long userId = 5000L + i;
            pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    ReservationResponse res = reservationService.holdResource(
                            new HoldRequest(resourceId, userId, UUID.randomUUID().toString(), strategy)
                    );
                    created.add(res);
                    successes.incrementAndGet();
                } catch (Exception ex) {
                    conflicts.incrementAndGet();
                }
            });
        }

        ready.await();
        start.countDown();
        pool.shutdown();
        pool.awaitTermination(30, TimeUnit.SECONDS);

        assertEquals(1, successes.get(), "Exactly 1 thread must win the slot");
        assertEquals(threads - 1, conflicts.get(), "Remaining threads must receive conflict");

        // Cleanup so test is repeatable
        for (ReservationResponse r : new ArrayList<>(created)) {
            reservationService.cancelReservation(r.id());
        }
    }
}
