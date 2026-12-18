package com.aistudyplanner.model.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "focus_sessions")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FocusSession {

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

    @Column(name = "timetable_slot_id")
    private UUID timetableSlotId;

    @Column(name = "topic", length = 255)
    private String topic;

    @Column(name = "mode", nullable = false, length = 30)
    @Builder.Default
    private String mode = "POMODORO";

    @Column(name = "focus_minutes", nullable = false)
    @Builder.Default
    private Integer focusMinutes = 25;

    @Column(name = "break_minutes", nullable = false)
    @Builder.Default
    private Integer breakMinutes = 5;

    @Column(name = "completed_blocks", nullable = false)
    @Builder.Default
    private Integer completedBlocks = 1;

    @Column(name = "distraction_count", nullable = false)
    @Builder.Default
    private Integer distractionCount = 0;

    @Column(name = "soundscape", nullable = false, length = 40)
    @Builder.Default
    private String soundscape = "off";

    @Column(name = "completed", nullable = false)
    @Builder.Default
    private Boolean completed = true;

    @Column(name = "started_at", nullable = false)
    @Builder.Default
    private OffsetDateTime startedAt = OffsetDateTime.now();

    @Column(name = "ended_at")
    private OffsetDateTime endedAt;
}
