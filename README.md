# Grid07 Backend Intern Assignment
### Spring Boot Microservice — API Gateway & Guardrail System

---

## Tech Stack
- Java 17, Spring Boot 3.2
- PostgreSQL 15 (source of truth)
- Redis 7 (gatekeeper / real-time counters)
- Docker (for local infra)

---

## Quick Start

### Step 1: Start infrastructure (PostgreSQL + Redis)
```bash
docker-compose up -d
```
Wait ~10 seconds for both containers to be healthy.

### Step 2: Run the Spring Boot app
```bash
./mvnw spring-boot:run
```
The API will start on `http://localhost:8080`

### Step 3: Import Postman Collection
Import `Grid07_Postman_Collection.json` into Postman.

---

## API Endpoints

| Method | Endpoint | Description |
|--------|----------|-------------|
| POST | `/api/users` | Create a user |
| POST | `/api/bots` | Create a bot |
| POST | `/api/posts` | Create a post |
| GET  | `/api/posts` | List all posts |
| POST | `/api/posts/{id}/comments` | Add a comment (with guardrails) |
| GET  | `/api/posts/{id}/comments` | List comments |
| POST | `/api/posts/{id}/like` | Like a post |
| GET  | `/api/posts/{id}/virality` | Get virality score |

---

## How Thread Safety is Guaranteed — Phase 2 Atomic Locks

This is the most critical part of the design.

### The Problem: Race Conditions
A naive "check then increment" approach is NOT safe under concurrent load:
```
Thread A: GET bot_count → 99  ← context switch here
Thread B: GET bot_count → 99
Thread A: INCR bot_count → 100 ✓
Thread B: INCR bot_count → 101 ✗ ← cap violated!
```

### The Solution: Lua Script (Atomic Operation)
Redis executes Lua scripts as a **single, uninterruptible unit**. No other command
can interleave between the GET and the INCR inside a Lua script.

```lua
local current = redis.call('GET', KEYS[1])
if current and tonumber(current) >= tonumber(ARGV[1]) then
    return 0   -- REJECT
end
redis.call('INCR', KEYS[1])
return 1       -- ALLOW
```

This script is called via `redisTemplate.execute(script, keys, args)` in
`RedisGuardrailService.tryIncrementBotCount()`.

Under 200 concurrent threads, Redis will serialize all Lua executions.
Exactly 100 will see a count below 100 and be allowed. The remaining 100
will see count >= 100 and be rejected with HTTP 429.

### The Three Guardrails in Order of Execution

1. **Vertical Cap** — Checked first (no Redis needed, just a number check).
   Rejects if `depthLevel > 20`.

2. **Cooldown Cap** — Uses `SETNX` (SET if Not eXists) with a 10-minute TTL.
   `setIfAbsent()` in Spring Data Redis is atomic by design.

3. **Horizontal Cap** — Uses the Lua script described above.
   Checked LAST, just before the PostgreSQL write, so the DB is only written
   to if all three guardrails pass.

### Why Redis, Not Java Memory?
- Java `HashMap` or `static int` counters would be reset on app restart.
- In a multi-instance deployment, each JVM would have its own counter — 
  leading to 100 × N replicas allowed, not 100 total.
- Redis is a shared, external store — all instances see the same counter.

---

## Phase 3: Notification Engine

- `handleBotNotification()` checks a per-user cooldown key in Redis.
- If no cooldown exists → logs "Push Notification Sent" + sets 15-min TTL key.
- If cooldown exists → pushes message to `user:{id}:pending_notifs` Redis list.
- `NotificationSweeper` runs every 5 minutes via `@Scheduled(cron = "0 */5 * * * *")`.
- It scans `user:*:pending_notifs` keys, pops all messages, and logs a summary.

---

## Phase 4: Race Condition Test

Run the concurrency test:
```bash
./mvnw test -Dtest=ConcurrencyTest
```
Fires 200 threads simultaneously using a `CountDownLatch` barrier.
Asserts exactly 100 accepted and 100 rejected.
