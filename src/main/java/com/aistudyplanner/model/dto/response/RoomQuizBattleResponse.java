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
public class RoomQuizBattleResponse {
    private UUID id;
    private String roomCode;
    private String startedByName;
    private UUID materialId;
    private String topic;
    private Integer totalQuestions;
    private String status;
    private List<QuizQuestion> questions;
    private List<LeaderboardEntry> leaderboard;
    private Boolean hasSubmitted;
    private Integer myScorePercent;
    private OffsetDateTime createdAt;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LeaderboardEntry {
        private int rank;
        private UUID studentId;
        private String studentName;
        private Integer scorePercent;
        private Integer correctCount;
        private Integer totalQuestions;
        private Integer timeTakenSeconds;
        private OffsetDateTime submittedAt;
    }
}
