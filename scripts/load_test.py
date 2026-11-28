#!/usr/bin/env python3
"""
Concurrency & Benchmark Script for Anti-Double-Booking Reservation System.
Spawns N simultaneous threads hitting POST /api/reservations/hold and verifies:
  1. Same-slot contention: exactly 1 succeeds (201), N-1 return 409 Conflict.
  2. Multi-slot parallelism: K threads hitting K distinct slots all succeed (201).
  3. Idempotency: duplicate requests with the same idempotencyKey return 200 OK replay.
  4. Latency comparison: Pessimistic (FOR UPDATE) vs Optimistic (Version CAS).
"""

import concurrent.futures
import json
import statistics
import time
import urllib.error
import urllib.request
import uuid

BASE_URL = "http://localhost:8080"


def post_json(path: str, payload: dict | None = None) -> tuple[int, dict, float]:
    url = f"{BASE_URL}{path}"
    data = json.dumps(payload).encode("utf-8") if payload is not None else None
    req = urllib.request.Request(
        url,
        data=data,
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    t0 = time.perf_counter()
    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            body = json.loads(resp.read().decode("utf-8"))
            return resp.status, body, (time.perf_counter() - t0) * 1000
    except urllib.error.HTTPError as e:
        body = json.loads(e.read().decode("utf-8") or "{}")
        return e.code, body, (time.perf_counter() - t0) * 1000


def get_json(path: str) -> list | dict:
    with urllib.request.urlopen(f"{BASE_URL}{path}", timeout=10) as resp:
        return json.loads(resp.read().decode("utf-8"))


def percentile(values: list[float], pct: float) -> float:
    if not values:
        return 0.0
    ordered = sorted(values)
    idx = min(len(ordered) - 1, max(0, int(round((pct / 100.0) * (len(ordered) - 1)))))
    return ordered[idx]


def run_same_slot_race(resource_id: int, strategy: str, concurrency: int = 50) -> None:
    def worker(i: int):
        return post_json(
            "/api/reservations/hold",
            {
                "resourceId": resource_id,
                "userId": 2000 + i,
                "idempotencyKey": str(uuid.uuid4()),
                "strategy": strategy,
            },
        )

    with concurrent.futures.ThreadPoolExecutor(max_workers=concurrency) as pool:
        results = list(pool.map(worker, range(concurrency)))

    wins = [r for r in results if r[0] == 201]
    conflicts = [r for r in results if r[0] == 409]
    latencies = [r[2] for r in results]

    assert len(wins) == 1, f"Expected 1 winner, got {len(wins)}"
    assert len(conflicts) == concurrency - 1, f"Expected {concurrency - 1} conflicts, got {len(conflicts)}"

    avg_ms = statistics.mean(latencies)
    p99_ms = percentile(latencies, 99)
    print(
        f"[{strategy}] Same-slot {concurrency} threads on slot {resource_id}: "
        f"1 Created (201), {len(conflicts)} Conflicts (409) | avg={avg_ms:.1f}ms, p99={p99_ms:.1f}ms"
    )

    # Clean up winning reservation so subsequent runs start clean
    res_id = wins[0][1]["id"]
    post_json(f"/api/reservations/{res_id}/cancel")


def run_distinct_slots_test(resource_ids: list[int], strategy: str = "PESSIMISTIC") -> None:
    def worker(rid: int):
        return post_json(
            "/api/reservations/hold",
            {
                "resourceId": rid,
                "userId": 3000 + rid,
                "idempotencyKey": str(uuid.uuid4()),
                "strategy": strategy,
            },
        )

    with concurrent.futures.ThreadPoolExecutor(max_workers=len(resource_ids)) as pool:
        results = list(pool.map(worker, resource_ids))

    wins = [r for r in results if r[0] == 201]
    assert len(wins) == len(resource_ids), f"Expected all {len(resource_ids)} slots to succeed, got {len(wins)}"
    print(f"[{strategy}] Distinct-slot {len(resource_ids)} threads: {len(wins)} Created (201), 0 Conflicts")

    for r in wins:
        post_json(f"/api/reservations/{r[1]['id']}/cancel")


def run_idempotency_test(resource_id: int) -> None:
    key = str(uuid.uuid4())
    payload = {
        "resourceId": resource_id,
        "userId": 999,
        "idempotencyKey": key,
        "strategy": "PESSIMISTIC",
    }
    # Fire 10 simultaneous requests with the EXACT same idempotencyKey
    with concurrent.futures.ThreadPoolExecutor(max_workers=10) as pool:
        results = list(pool.map(lambda _: post_json("/api/reservations/hold", payload), range(10)))

    created = [r for r in results if r[0] == 201]
    replays = [r for r in results if r[0] == 200 and r[1].get("idempotentReplay") is True]
    all_ids = {r[1]["id"] for r in results if r[0] in (200, 201)}
    assert len(created) == 1 and len(replays) == 9 and len(all_ids) == 1, (
        f"Expected 1x201 + 9x200 replay with same id, got statuses={[r[0] for r in results]}"
    )
    res_id = next(iter(all_ids))
    print(f"[IDEMPOTENCY-RACE] 10 concurrent identical keys -> 1x201, 9x200 replay, same reservationId={res_id}")
    post_json(f"/api/reservations/{res_id}/cancel")


def run_batch_deadlock_test(slot_a: int, slot_b: int) -> None:
    # Two concurrent threads request [slot_a, slot_b] in opposite orders [A, B] vs [B, A]
    p1 = {"resourceIds": [slot_a, slot_b], "userId": 701, "idempotencyKey": str(uuid.uuid4())}
    p2 = {"resourceIds": [slot_b, slot_a], "userId": 702, "idempotencyKey": str(uuid.uuid4())}

    with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
        f1 = pool.submit(post_json, "/api/reservations/hold-batch", p1)
        f2 = pool.submit(post_json, "/api/reservations/hold-batch", p2)
        r1, r2 = f1.result(), f2.result()

    statuses = sorted([r1[0], r2[0]])
    assert statuses == [201, 409], f"Expected [201, 409] for opposing batch holds, got {statuses}"
    winner = r1[1] if r1[0] == 201 else r2[1]
    print(f"[BATCH-DEADLOCK-FREE] Opposing orders [{slot_a},{slot_b}] vs [{slot_b},{slot_a}] -> 1x201, 1x409, 0 deadlocks")
    for item in winner:
        post_json(f"/api/reservations/{item['id']}/cancel")


if __name__ == "__main__":
    slots = get_json("/api/resources")
    available_ids = [s["id"] for s in slots if s["status"] == "AVAILABLE"]
    if len(available_ids) < 2:
        raise SystemExit("Need at least 2 AVAILABLE slots. Reset or cancel existing reservations first.")

    print("=== Anti-Double-Booking Concurrency Verification ===")
    run_same_slot_race(available_ids[0], "PESSIMISTIC", concurrency=50)
    run_same_slot_race(available_ids[0], "OPTIMISTIC", concurrency=50)
    run_distinct_slots_test(available_ids, "PESSIMISTIC")
    run_idempotency_test(available_ids[0])
    run_batch_deadlock_test(available_ids[0], available_ids[1])
    print("ALL CONCURRENCY CHECKS PASSED (0 double-bookings, 0 deadlocks).")
