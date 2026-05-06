package com.grid07.assignment.service;

import com.grid07.assignment.dto.CreateCommentRequest;
import com.grid07.assignment.dto.CreatePostRequest;
import com.grid07.assignment.entity.Comment;
import com.grid07.assignment.entity.Post;
import com.grid07.assignment.repository.CommentRepository;
import com.grid07.assignment.repository.PostRepository;
import com.grid07.assignment.service.RedisGuardrailService.InteractionType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
@RequiredArgsConstructor
@Slf4j
public class PostService {

    private final PostRepository         postRepository;
    private final CommentRepository      commentRepository;
    private final RedisGuardrailService  redisGuardrailService;

    // ---------------------------------------------------------------
    // Phase 1: Create a new post
    // ---------------------------------------------------------------
    @Transactional
    public Post createPost(CreatePostRequest req) {
        Post post = new Post();
        post.setAuthorId(req.getAuthorId());
        post.setAuthorType(req.getAuthorType().toUpperCase());
        post.setContent(req.getContent());
        return postRepository.save(post);
    }

    // ---------------------------------------------------------------
    // Phase 1 + Phase 2: Add a comment (with all guardrails)
    // ---------------------------------------------------------------
    @Transactional
    public Comment addComment(Long postId, CreateCommentRequest req) {

        // Check the post exists in PostgreSQL
        postRepository.findById(postId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Post not found: " + postId));

        boolean isBot = "BOT".equalsIgnoreCase(req.getAuthorType());

        if (isBot) {
            // ---- Guardrail 1: Vertical Cap ----
            if (!redisGuardrailService.isDepthAllowed(req.getDepthLevel())) {
                throw new ResponseStatusException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "Vertical cap exceeded: comment depth cannot be > 20");
            }

            // ---- Guardrail 2: Cooldown Cap ----
            // humanUserId must be provided in the request when a bot is commenting
            if (req.getHumanUserId() != null) {
                boolean allowed = redisGuardrailService.checkAndSetCooldown(
                        req.getAuthorId(), req.getHumanUserId());
                if (!allowed) {
                    throw new ResponseStatusException(
                            HttpStatus.TOO_MANY_REQUESTS,
                            "Cooldown cap: bot cannot interact with this user again for 10 minutes");
                }
            }

            // ---- Guardrail 3: Horizontal Cap (ATOMIC) ----
            // This MUST be the last Redis check before the DB write.
            // The Lua script atomically increments only if count < 100.
            boolean slotAvailable = redisGuardrailService.tryIncrementBotCount(postId);
            if (!slotAvailable) {
                throw new ResponseStatusException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "Horizontal cap exceeded: post already has 100 bot replies");
            }

            // ---- Save to PostgreSQL (only if all guardrails pass) ----
            Comment comment = buildComment(postId, req);
            Comment saved = commentRepository.save(comment);

            // ---- Update virality score (+1 for bot reply) ----
            redisGuardrailService.updateViralityScore(postId, InteractionType.BOT_REPLY);

            // ---- Send notification to post owner (Phase 3) ----
            // Here we use the humanUserId as the post owner for notification
            if (req.getHumanUserId() != null) {
                String botName = "Bot#" + req.getAuthorId();
                redisGuardrailService.handleBotNotification(
                        req.getHumanUserId(),
                        botName + " replied to your post");
            }

            return saved;

        } else {
            // Human comment — no guardrails needed, just save + update virality
            Comment comment = buildComment(postId, req);
            Comment saved = commentRepository.save(comment);
            redisGuardrailService.updateViralityScore(postId, InteractionType.HUMAN_COMMENT);
            return saved;
        }
    }

    // ---------------------------------------------------------------
    // Phase 1 + Phase 2: Like a post
    // ---------------------------------------------------------------
    @Transactional
    public void likePost(Long postId, Long userId) {
        postRepository.findById(postId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Post not found: " + postId));

        // Update virality score (+20 for human like)
        redisGuardrailService.updateViralityScore(postId, InteractionType.HUMAN_LIKE);
        log.info("[Like] User {} liked post {}. Virality score updated.", userId, postId);
    }

    // ---------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------
    private Comment buildComment(Long postId, CreateCommentRequest req) {
        Comment comment = new Comment();
        comment.setPostId(postId);
        comment.setAuthorId(req.getAuthorId());
        comment.setAuthorType(req.getAuthorType().toUpperCase());
        comment.setContent(req.getContent());
        comment.setDepthLevel(req.getDepthLevel());
        return comment;
    }

    public List<Post> getAllPosts() {
        return postRepository.findAll();
    }

    public List<Comment> getCommentsByPost(Long postId) {
        return commentRepository.findByPostId(postId);
    }
}
