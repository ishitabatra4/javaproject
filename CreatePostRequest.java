package com.grid07.assignment.dto;

import lombok.Data;

// DTO for creating a post
@Data
public class CreatePostRequest {
    private Long authorId;
    private String authorType; // "USER" or "BOT"
    private String content;
}
