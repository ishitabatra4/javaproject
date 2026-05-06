package com.grid07.assignment;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 4: Race Condition Test
 *
 * Fires 200 concurrent bot comment requests against a single post.
 * Asserts that EXACTLY 100 are accepted and 100 are rejected with 429.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ConcurrencyTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Test
    void horizontalCap_200ConcurrentBots_exactlyHundredAccepted() throws Exception {
        // Step 1: Create a human user
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        String userBody = """
                {"username": "testUser", "premium": false}
                """;
        ResponseEntity<Map> userResp = restTemplate.postForEntity(
                url("/api/users"), new HttpEntity<>(userBody, headers), Map.class);
        Long userId = Long.valueOf(userResp.getBody().get("id").toString());

        // Step 2: Create a post by that user
        String postBody = String.format("""
                {"authorId": %d, "authorType": "USER", "content": "Race condition test post"}
                """, userId);
        ResponseEntity<Map> postResp = restTemplate.postForEntity(
                url("/api/posts"), new HttpEntity<>(postBody, headers), Map.class);
        Long postId = Long.valueOf(postResp.getBody().get("id").toString());

        // Step 3: Fire 200 concurrent bot comment requests
        int THREADS = 200;
        ExecutorService executor = Executors.newFixedThreadPool(THREADS);
        CountDownLatch startLatch = new CountDownLatch(1);   // All threads start at same time
        CountDownLatch doneLatch  = new CountDownLatch(THREADS);

        AtomicInteger accepted = new AtomicInteger(0);
        AtomicInteger rejected = new AtomicInteger(0);
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 1; i <= THREADS; i++) {
            final int botNum = i;
            futures.add(executor.submit(() -> {
                try {
                    startLatch.await(); // Wait until all threads are ready
                    String body = String.format("""
                            {
                              "authorId": %d,
                              "authorType": "BOT",
                              "content": "Bot reply from bot %d",
                              "depthLevel": 0,
                              "humanUserId": %d
                            }
                            """, botNum, botNum, userId);

                    ResponseEntity<String> resp = restTemplate.postForEntity(
                            url("/api/posts/" + postId + "/comments"),
                            new HttpEntity<>(body, headers),
                            String.class);

                    if (resp.getStatusCode() == HttpStatus.CREATED) {
                        accepted.incrementAndGet();
                    } else if (resp.getStatusCode() == HttpStatus.TOO_MANY_REQUESTS) {
                        rejected.incrementAndGet();
                    }
                } catch (Exception e) {
                    rejected.incrementAndGet();
                } finally {
                    doneLatch.countDown();
                }
            }));
        }

        startLatch.countDown(); // Release all threads simultaneously
        doneLatch.await(30, TimeUnit.SECONDS);
        executor.shutdown();

        // Step 4: Assert exactly 100 accepted, 100 rejected
        System.out.println("Accepted: " + accepted.get() + " | Rejected: " + rejected.get());
        assertThat(accepted.get()).isEqualTo(100);
        assertThat(rejected.get()).isEqualTo(100);
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
