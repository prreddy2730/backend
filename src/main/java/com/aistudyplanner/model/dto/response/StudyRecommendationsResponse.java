package com.aistudyplanner.model.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class StudyRecommendationsResponse {

    private List<FocusTopicDto> focusTopics;
    private List<VideoRecommendationDto> youtubeRecommendations;
    private List<MaterialQuizSuggestionDto> materialQuizRecommendations;
    private List<StudyActionDto> smartStudyActions;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class FocusTopicDto {
        private UUID subjectId;
        private String subjectName;
        private String topic;
        private String reason;
        private String urgency; // HIGH, MEDIUM, NORMAL
        private String searchQuery;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MaterialQuizSuggestionDto {
        private UUID materialId;
        private String materialTitle;
        private String subjectName;
        private String topicHint;
        private boolean hasQuiz;
        private Integer lastScore;
        private Integer totalQuestions;
        private String processingStatus;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class StudyActionDto {
        private String id;
        private String title;
        private String description;
        private String actionType; // QUIZ, VIDEO, AI_TUTOR, TIMETABLE
        private String targetRoute;
        private String badge;
        private String query;
    }
}
