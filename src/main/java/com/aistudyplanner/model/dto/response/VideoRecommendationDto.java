package com.aistudyplanner.model.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class VideoRecommendationDto {
    private String videoId;
    private String title;
    private String channelName;
    private String duration;
    private String thumbnailUrl;
    private String watchUrl;
    private String embedUrl;
    private String subjectName;
    private String topic;
    private String reason;
}
