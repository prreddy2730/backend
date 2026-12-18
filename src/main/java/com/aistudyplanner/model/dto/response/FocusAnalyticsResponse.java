package com.aistudyplanner.model.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FocusAnalyticsResponse {
    private int todayFocusMinutes;
    private int weekFocusMinutes;
    private int totalFocusMinutes;
    private int totalBreakMinutes;
    private int completedBlocks;
    private int totalDistractions;
    private int focusEfficiencyScore;
    private String favoriteSoundscape;
    private int currentStreak;
    private List<FocusSessionItem> recentSessions;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class FocusSessionItem {
        private UUID id;
        private UUID subjectId;
        private String topic;
        private String mode;
        private Integer focusMinutes;
        private Integer breakMinutes;
        private Integer completedBlocks;
        private Integer distractionCount;
        private String soundscape;
        private Boolean completed;
        private OffsetDateTime startedAt;
    }
}
