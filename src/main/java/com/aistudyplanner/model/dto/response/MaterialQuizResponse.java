package com.aistudyplanner.model.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MaterialQuizResponse {
    private UUID id;
    private UUID materialId;
    private String materialTitle;
    private String subjectName;
    private String title;
    private String difficulty;
    private String focusTopic;
    private List<QuizQuestion> questions;
    private Integer totalQuestions;
    private Integer lastScore;
    private Integer correctCount;
    private Integer attemptsCount;
    private Map<String, Integer> lastSelectedAnswers;
    private OffsetDateTime completedAt;
    private OffsetDateTime createdAt;
}
