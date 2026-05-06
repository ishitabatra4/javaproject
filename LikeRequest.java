package com.grid07.assignment.dto;

import lombok.Data;

// DTO for liking a post
@Data
public class LikeRequest {
    private Long userId;        // The human who is liking
    private String authorType;  // Should always be "USER" for likes (only humans like)
}
