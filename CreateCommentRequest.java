package com.grid07.assignment.dto;

import lombok.Data;

// DTO for adding a comment to a post
@Data
public class CreateCommentRequest {
    private Long authorId;
    private String authorType;   // "USER" or "BOT"
    private String content;
    private int depthLevel;      // 0 = direct comment, 1+ = reply to comment
    private Long humanUserId;    // Required when authorType = "BOT" to enforce cooldown
}
