package com.aistudyplanner.model.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "material_quizzes")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MaterialQuiz {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", updatable = false, nullable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "material_id", nullable = false)
    @ToString.Exclude
    private Material material;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "student_id", nullable = false)
    @ToString.Exclude
    private Student student;

    @Column(name = "title", nullable = false, length = 255)
    private String title;

    @Column(name = "difficulty", nullable = false, length = 20)
    @Builder.Default
    private String difficulty = "MEDIUM";

    @Column(name = "focus_topic", length = 200)
    private String focusTopic;

    @Column(name = "quiz_questions", nullable = false, columnDefinition = "TEXT")
    private String quizQuestions;

    @Column(name = "total_questions", nullable = false)
    private Integer totalQuestions;

    @Column(name = "last_score")
    private Integer lastScore;

    @Column(name = "attempts_count", nullable = false)
    @Builder.Default
    private Integer attemptsCount = 0;

    @Column(name = "last_selected_answers", columnDefinition = "TEXT")
    private String lastSelectedAnswers;

    @Column(name = "completed_at")
    private OffsetDateTime completedAt;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private OffsetDateTime createdAt;
}
