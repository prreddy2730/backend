package com.aistudyplanner.model.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "mock_exams")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MockExam {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", updatable = false, nullable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "student_id", nullable = false)
    @ToString.Exclude
    private Student student;

    @Column(name = "subject_id")
    private UUID subjectId;

    @Column(name = "exam_id")
    private UUID examId;

    @Column(name = "title", nullable = false, length = 255)
    private String title;

    @Column(name = "syllabus_topics", columnDefinition = "TEXT")
    private String syllabusTopics;

    @Column(name = "duration_minutes", nullable = false)
    @Builder.Default
    private Integer durationMinutes = 30;

    @Column(name = "total_marks", nullable = false)
    @Builder.Default
    private Integer totalMarks = 20;

    @Column(name = "sections_json", nullable = false, columnDefinition = "TEXT")
    private String sectionsJson;

    @Column(name = "questions_json", nullable = false, columnDefinition = "TEXT")
    private String questionsJson;

    @Column(name = "status", nullable = false, length = 20)
    @Builder.Default
    private String status = "READY";

    @Column(name = "score_percent")
    private Integer scorePercent;

    @Column(name = "earned_marks")
    private Integer earnedMarks;

    @Column(name = "weak_topics_json", columnDefinition = "TEXT")
    private String weakTopicsJson;

    @Column(name = "diagnosis_summary", columnDefinition = "TEXT")
    private String diagnosisSummary;

    @Column(name = "time_spent_seconds")
    private Integer timeSpentSeconds;

    @Column(name = "answers_json", columnDefinition = "TEXT")
    private String answersJson;

    @Column(name = "started_at")
    private OffsetDateTime startedAt;

    @Column(name = "completed_at")
    private OffsetDateTime completedAt;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private OffsetDateTime createdAt;
}
