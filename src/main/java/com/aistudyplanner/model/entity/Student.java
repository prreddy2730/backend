package com.aistudyplanner.model.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@org.hibernate.annotations.DynamicUpdate
@Table(name = "students")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Student {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", updatable = false, nullable = false)
    private UUID id;

    @Column(name = "firebase_uid", unique = true, nullable = false, length = 128)
    private String firebaseUid;

    @Column(name = "phone_number", unique = true, length = 20)
    private String phoneNumber;

    @Column(name = "full_name", length = 100)
    private String fullName;

    @Column(name = "email", length = 150)
    private String email;

    @Column(name = "college_name", length = 200)
    private String collegeName;

    @Column(name = "semester")
    private Integer semester;

    @Column(name = "department", length = 100)
    private String department;

    @Builder.Default
    @Column(name = "available_hours_per_day", precision = 4, scale = 1)
    private BigDecimal availableHoursPerDay = BigDecimal.valueOf(4.0);

    /** Exact HH:mm start or a legacy named study window. */
    @Builder.Default
    @Column(name = "preferred_study_time", length = 20)
    private String preferredStudyTime = "EVENING";

    @Builder.Default
    @Column(name = "is_premium")
    private Boolean isPremium = false;

    @Builder.Default
    @Column(name = "email_notifications")
    private Boolean emailNotifications = true;

    @Builder.Default
    @Column(name = "push_notifications")
    private Boolean pushNotifications = false;

    @Builder.Default
    @Column(name = "study_streak")
    private Integer studyStreak = 0;

    @Column(name = "last_active_date")
    private LocalDate lastActiveDate;

    // Lazy and excluded from serialization. Two devices can check in simultaneously.
    @ElementCollection
    @CollectionTable(name = "student_visit_days", joinColumns = @JoinColumn(name = "student_id"))
    @Column(name = "active_date", nullable = false)
    @org.hibernate.annotations.SQLInsert(sql = "insert into student_visit_days (student_id, active_date) values (?, ?) on conflict do nothing")
    @com.fasterxml.jackson.annotation.JsonIgnore
    @ToString.Exclude @EqualsAndHashCode.Exclude @Builder.Default
    private java.util.Set<LocalDate> visitDays = new java.util.HashSet<>();

    @Column(name = "profile_picture_url", columnDefinition = "TEXT")
    private String profilePictureUrl;

    @Column(name = "calendar_sync_token", unique = true, length = 128)
    @com.fasterxml.jackson.annotation.JsonIgnore
    private String calendarSyncToken;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private OffsetDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private OffsetDateTime updatedAt;

    // Relationships
    @OneToMany(mappedBy = "student", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @Builder.Default
    @ToString.Exclude
    private List<Subject> subjects = new ArrayList<>();

    @OneToMany(mappedBy = "student", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @Builder.Default
    @ToString.Exclude
    private List<Marks> marks = new ArrayList<>();

    @OneToMany(mappedBy = "student", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @Builder.Default
    @ToString.Exclude
    private List<Exam> exams = new ArrayList<>();

    @OneToMany(mappedBy = "student", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @Builder.Default
    @ToString.Exclude
    private List<Timetable> timetables = new ArrayList<>();

    @OneToMany(mappedBy = "student", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @Builder.Default
    @ToString.Exclude
    private List<Material> materials = new ArrayList<>();

    @OneToOne(mappedBy = "student", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @ToString.Exclude
    private Subscription subscription;
}
