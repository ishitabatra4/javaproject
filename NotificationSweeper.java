package com.grid07.assignment.scheduler;

import com.grid07.assignment.service.RedisGuardrailService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * NotificationSweeper
 *
 * Runs every 5 minutes (simulating the 15-minute production sweep).
 * Scans Redis for all users with pending notifications,
 * pops the messages, and logs a summarized notification.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class NotificationSweeper {

    private final RedisGuardrailService redisGuardrailService;

    // Regex to extract userId from key "user:{id}:pending_notifs"
    private static final Pattern USER_ID_PATTERN = Pattern.compile("user:(\\d+):pending_notifs");

    /**
     * Runs every 5 minutes.
     * cron = "0 *\/5 * * * *"  means: at second 0, every 5 minutes.
     */
    @Scheduled(cron = "0 */5 * * * *")
    public void sweepPendingNotifications() {
        log.info("[CRON Sweeper] Starting notification sweep...");

        // Find all Redis keys matching "user:*:pending_notifs"
        Set<String> keys = redisGuardrailService.findAllUsersWithPendingNotifs();
        if (keys == null || keys.isEmpty()) {
            log.info("[CRON Sweeper] No pending notifications found.");
            return;
        }

        for (String key : keys) {
            Matcher matcher = USER_ID_PATTERN.matcher(key);
            if (!matcher.matches()) continue;

            Long userId = Long.parseLong(matcher.group(1));
            List<String> messages = redisGuardrailService.popAllPendingNotifications(userId);

            if (messages.isEmpty()) continue;

            // Build the summarized message
            // e.g. "Summarized Push Notification: Bot X and [N] others interacted with your posts."
            String firstMessage = messages.get(0);
            int others = messages.size() - 1;

            String summary;
            if (others == 0) {
                summary = "Summarized Push Notification: " + firstMessage;
            } else {
                summary = "Summarized Push Notification: " + firstMessage
                        + " and [" + others + "] others interacted with your posts.";
            }

            log.info("[CRON Sweeper] User {} → {}", userId, summary);
        }

        log.info("[CRON Sweeper] Sweep complete.");
    }
}
