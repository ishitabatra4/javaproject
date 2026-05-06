package com.grid07.assignment.controller;

import com.grid07.assignment.dto.CreateCommentRequest;
import com.grid07.assignment.dto.CreatePostRequest;
import com.grid07.assignment.dto.LikeRequest;
import com.grid07.assignment.entity.Comment;
import com.grid07.assignment.entity.Post;
import com.grid07.assignment.service.PostService;
import com.grid07.assignment.service.RedisGuardrailService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/posts")
@RequiredArgsConstructor
public class PostController {

    private final PostService           postService;
    private final RedisGuardrailService redisGuardrailService;

    // ---------------------------------------------------------------
    // POST /api/posts  — Create a new post
    // ---------------------------------------------------------------
    @PostMapping
    public ResponseEntity<Post> createPost(@RequestBody CreatePostRequest req) {
        Post post = postService.createPost(req);
        return ResponseEntity.status(HttpStatus.CREATED).body(post);
    }

    // ---------------------------------------------------------------
    // GET /api/posts  — List all posts
    // ---------------------------------------------------------------
    @GetMapping
    public ResponseEntity<List<Post>> getAllPosts() {
        return ResponseEntity.ok(postService.getAllPosts());
    }

    // ---------------------------------------------------------------
    // POST /api/posts/{postId}/comments  — Add a comment
    // ---------------------------------------------------------------
    @PostMapping("/{postId}/comments")
    public ResponseEntity<Comment> addComment(
            @PathVariable Long postId,
            @RequestBody CreateCommentRequest req) {
        Comment comment = postService.addComment(postId, req);
        return ResponseEntity.status(HttpStatus.CREATED).body(comment);
    }

    // ---------------------------------------------------------------
    // GET /api/posts/{postId}/comments  — Get all comments for a post
    // ---------------------------------------------------------------
    @GetMapping("/{postId}/comments")
    public ResponseEntity<List<Comment>> getComments(@PathVariable Long postId) {
        return ResponseEntity.ok(postService.getCommentsByPost(postId));
    }

    // ---------------------------------------------------------------
    // POST /api/posts/{postId}/like  — Like a post (human only)
    // ---------------------------------------------------------------
    @PostMapping("/{postId}/like")
    public ResponseEntity<Map<String, Object>> likePost(
            @PathVariable Long postId,
            @RequestBody LikeRequest req) {
        postService.likePost(postId, req.getUserId());
        Long virality = redisGuardrailService.getViralityScore(postId);
        return ResponseEntity.ok(Map.of(
                "message", "Post liked successfully",
                "postId", postId,
                "viralityScore", virality
        ));
    }

    // ---------------------------------------------------------------
    // GET /api/posts/{postId}/virality  — Check virality score
    // ---------------------------------------------------------------
    @GetMapping("/{postId}/virality")
    public ResponseEntity<Map<String, Object>> getVirality(@PathVariable Long postId) {
        Long score    = redisGuardrailService.getViralityScore(postId);
        Long botCount = redisGuardrailService.getBotCount(postId);
        return ResponseEntity.ok(Map.of(
                "postId", postId,
                "viralityScore", score,
                "botReplyCount", botCount
        ));
    }
}
