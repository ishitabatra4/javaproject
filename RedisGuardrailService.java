package com.grid07.assignment.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Collections;

/**
 * RedisGuardrailService
 *
 * Implements all Phase 2 + Phase 3 Redis logic:
 *   - Virality Score (real-time)
 *   - Horizontal Cap  (max 100 bot replies per post) — ATOMIC via Lua script
 *   - Vertical Cap    (max depth 20)
 *   - Cooldown Cap    (bot → human, once per 10 min)
 *   - Notification throttling + pending list
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RedisGuardrailService {

    private final RedisTemplate<String, String> redisTemplate;

    // ---------------------------------------------------------------
    // Redis key patterns
    // ---------------------------------------------------------------
    private static final String VIRALITY_KEY      = "post:%d:virality_score";
    private static final String BOT_COUNT_KEY     = "post:%d:bot_count";
    private static final String COOLDOWN_KEY      = "cooldown:bot_%d:human_%d";
    private static final String NOTIF_COOLDOWN    = "notif_cooldown:user_%d";
    private static final String PENDING_NOTIFS    = "user:%d:pending_notifs";

    // Caps
    private static final long   MAX_BOT_REPLIES   = 100L;
    private static final int    MAX_DEPTH          = 20;
    private static final long   COOLDOWN_MINUTES   = 10L;
    private static final long   NOTIF_COOLDOWN_MIN = 15L;

    // ---------------------------------------------------------------
    // Phase 2.1 — Virality Score
    // ---------------------------------------------------------------

    /**
     * Increment virality score based on interaction type.
     * Bot Reply = +1, Human Like = +20, Human Comment = +50
     */
    public void updateViralityScore(Long postId, InteractionType type) {
        String key = String.format(VIRALITY_KEY, postId);
        long points = switch (type) {
            case BOT_REPLY       -> 1L;
            case HUMAN_LIKE      -> 20L;
            case HUMAN_COMMENT   -> 50L;
        };
        Long newScore = redisTemplate.opsForValue().increment(key, points);
        log.info("[Virality] post:{} += {} pts → total={}", postId, points, newScore);
    }

    public Long getViralityScore(Long postId) {
        String val = redisTemplate.opsForValue().get(String.format(VIRALITY_KEY, postId));
        return val == null ? 0L : Long.parseLong(val);
    }

    // ---------------------------------------------------------------
    // Phase 2.2 — Horizontal Cap  (ATOMIC via Lua script)
    //
    //  WHY LUA?
    //  A plain "get → check → increment" is NOT atomic:
    //    Thread A reads 99  → context switch
    //    Thread B reads 99  → both increment → final value 101
    //
    //  Lua scripts run as a single atomic unit inside Redis,
    //  preventing any race condition.
    // ---------------------------------------------------------------

    /**
     * Lua script:
     *   1. Read the current bot count for the post.
     *   2. If >= 100, return 0 (REJECT).
     *   3. Otherwise, INCR and return 1 (ALLOW).
     *
     * The entire operation is atomic — no other command can
     * interleave between the GET and the INCR.
     */
    private static final String ATOMIC_INCR_IF_BELOW_CAP_LUA = """
            local current = redis.call('GET', KEYS[1])
            if current and tonumber(current) >= tonumber(ARGV[1]) then
                return 0
            end
            redis.call('INCR', KEYS[1])
            return 1
            """;

    /**
     * Attempt to reserve a bot reply slot for the given post.
     *
     * @return true if allowed (counter was below 100 and has been incremented),
     *         false if the cap is already reached.
     */
    public boolean tryIncrementBotCount(Long postId) {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>(
                ATOMIC_INCR_IF_BELOW_CAP_LUA, Long.class);

        String key = String.format(BOT_COUNT_KEY, postId);
        Long result = redisTemplate.execute(
                script,
                Collections.singletonList(key),
                String.valueOf(MAX_BOT_REPLIES)
        );

        boolean allowed = (result != null && result == 1L);
        if (!allowed) {
            log.warn("[HorizontalCap] post:{} has reached {} bot replies — REJECTED", postId, MAX_BOT_REPLIES);
        }
        return allowed;
    }

    public Long getBotCount(Long postId) {
        String val = redisTemplate.opsForValue().get(String.format(BOT_COUNT_KEY, postId));
        return val == null ? 0L : Long.parseLong(val);
    }

    // ---------------------------------------------------------------
    // Phase 2.3 — Vertical Cap
    // ---------------------------------------------------------------

    /**
     * A simple depth check — no Redis needed, just a rule enforced here.
     * @return true if the depth is within the allowed limit.
     */
    public boolean isDepthAllowed(int depthLevel) {
        if (depthLevel > MAX_DEPTH) {
            log.warn("[VerticalCap] depth {} exceeds max {} — REJECTED", depthLevel, MAX_DEPTH);
            return false;
        }
        return true;
    }

    // ---------------------------------------------------------------
    // Phase 2.4 — Cooldown Cap
    // ---------------------------------------------------------------

    /**
     * Check if a bot is on cooldown for a specific human.
     * A Redis key is set with a 10-minute TTL on first interaction.
     *
     * @return true if the bot is allowed to interact (not on cooldown).
     */
    public boolean checkAndSetCooldown(Long botId, Long humanId) {
        String key = String.format(COOLDOWN_KEY, botId, humanId);

        // SETNX = SET if Not eXists — atomic, returns true only if key was absent
        Boolean wasAbsent = redisTemplate.opsForValue()
                .setIfAbsent(key, "1", Duration.ofMinutes(COOLDOWN_MINUTES));

        if (Boolean.FALSE.equals(wasAbsent)) {
            log.warn("[CooldownCap] bot:{} → human:{} is on cooldown — REJECTED", botId, humanId);
            return false;
        }

        log.info("[CooldownCap] bot:{} → human:{} cooldown set for {} min", botId, humanId, COOLDOWN_MINUTES);
        return true;
    }

    // ---------------------------------------------------------------
    // Phase 3 — Notification Throttling
    // ---------------------------------------------------------------

    /**
     * Handle notification logic when a bot interacts with a user's post.
     *
     * - If user has NO notification cooldown → log "Push Notification Sent" + set cooldown.
     * - If user HAS cooldown → push to their pending_notifs Redis list.
     */
    public void handleBotNotification(Long userId, String notificationMessage) {
        String cooldownKey = String.format(NOTIF_COOLDOWN, userId);
        String pendingKey  = String.format(PENDING_NOTIFS, userId);

        Boolean cooldownExists = redisTemplate.hasKey(cooldownKey);

        if (Boolean.FALSE.equals(cooldownExists)) {
            // No cooldown active — send immediately
            log.info("[Notification] Push Notification Sent to User {}: {}", userId, notificationMessage);
            // Set a 15-minute cooldown for this user
            redisTemplate.opsForValue()
                    .set(cooldownKey, "1", Duration.ofMinutes(NOTIF_COOLDOWN_MIN));
        } else {
            // Cooldown active — buffer into pending list
            redisTemplate.opsForList().rightPush(pendingKey, notificationMessage);
            log.info("[Notification] User {} is on cooldown — queued: {}", userId, notificationMessage);
        }
    }

    // ---------------------------------------------------------------
    // Phase 3.2 — CRON Sweeper support
    // ---------------------------------------------------------------

    /**
     * Retrieve all pending notification messages for a user and clear the list.
     * This is called by the CRON sweeper.
     */
    public java.util.List<String> popAllPendingNotifications(Long userId) {
        String pendingKey = String.format(PENDING_NOTIFS, userId);
        Long size = redisTemplate.opsForList().size(pendingKey);
        if (size == null || size == 0) return java.util.Collections.emptyList();

        // Pop all messages at once
        java.util.List<String> messages = redisTemplate.opsForList().range(pendingKey, 0, -1);
        redisTemplate.delete(pendingKey);
        return messages == null ? java.util.Collections.emptyList() : messages;
    }

    /**
     * Find all users who have pending notifications.
     * Scans Redis for keys matching "user:*:pending_notifs".
     */
    public java.util.Set<String> findAllUsersWithPendingNotifs() {
        return redisTemplate.keys("user:*:pending_notifs");
    }

    // ---------------------------------------------------------------
    // Enum for interaction type
    // ---------------------------------------------------------------
    public enum InteractionType {
        BOT_REPLY,
        HUMAN_LIKE,
        HUMAN_COMMENT
    }
}
