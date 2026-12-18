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
public class MockExamResponse {
    private UUID id;
    private UUID subjectId;
    private UUID examId;
    private String title;
    private String syllabusTopics;
    private Integer durationMinutes;
    private Integer totalMarks;
    private String status;
    private List<SectionInfo> sections;
    private List<MockExamQuestion> questions;
    private Integer scorePercent;
    private Integer earnedMarks;
    private List<SectionBreakdown> sectionBreakdown;
    private List<WeakTopicDiagnosis> weakTopics;
    private String diagnosisSummary;
    private Integer timeSpentSeconds;
    private Map<String, Integer> submittedAnswers;
    private OffsetDateTime completedAt;
    private OffsetDateTime createdAt;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SectionInfo {
        private String name;
        private String focusArea;
        private Integer questionCount;
        private Integer totalMarks;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MockExamQuestion {
        private Integer id;
        private String section;
        private String topic;
        private Integer marks;
        private String difficulty;
        private String question;
        private List<String> options;
        private Integer correctOptionIndex;
        private String explanation;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SectionBreakdown {
        private String section;
        private int correctCount;
        private int totalCount;
        private int earnedMarks;
        private int maxMarks;
        private int accuracyPercent;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class WeakTopicDiagnosis {
        private String topic;
        private int accuracyPercent;
        private int wrongCount;
        private String recommendation;
    }
}
