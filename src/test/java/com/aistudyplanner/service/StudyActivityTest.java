package com.aistudyplanner.service;

import com.aistudyplanner.model.entity.Student;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StudyActivityTest {
    private final LocalDate today = LocalDate.of(2026, 12, 14);

    @Test void countsEachIndianDateOnceAndResetsAfterGap() {
        Student student = Student.builder().build();
        assertEquals(today, Instant.parse("2026-12-13T18:30:00Z").atZone(StudyActivity.ZONE).toLocalDate());
        assertTrue(StudyActivity.record(student, today.minusDays(1)));
        assertEquals(1, student.getStudyStreak());
        assertTrue(StudyActivity.record(student, today));
        assertFalse(StudyActivity.record(student, today));
        assertEquals(2, student.getStudyStreak());
        StudyActivity.record(student, today.plusDays(2));
        assertEquals(1, student.getStudyStreak());
    }

    @Test void repairsOldZeroBasedRegistrationWithoutInventingActivity() {
        Student student = Student.builder().lastActiveDate(today.minusDays(1)).studyStreak(0).build();
        StudyActivity.record(student, today);
        assertEquals(2, student.getStudyStreak());
        student.setCreatedAt(OffsetDateTime.parse("2026-12-13T09:00:00Z"));
        student.setStudyStreak(1);
        StudyActivity.record(student, today);
        assertEquals(2, student.getStudyStreak());
    }

    @Test void keepsLegacyTotalWithoutMakingUpCalendarDates() {
        Student student = Student.builder().lastActiveDate(today.minusDays(1)).studyStreak(12).build();
        StudyActivity.record(student, today);
        assertEquals(13, student.getStudyStreak());
        assertEquals(java.util.Set.of(today.minusDays(1), today), student.getVisitDays());
        assertFalse(StudyActivity.record(student, today));
        StudyActivity.record(student, today.plusDays(2));
        assertEquals(1, student.getStudyStreak());
    }

    @Test void consecutiveDailyLoginsIncrementStreakWithoutFabricatingMissingDays() {
        Student student = Student.builder().build();
        assertTrue(StudyActivity.record(student, today.minusDays(2)));
        assertEquals(1, student.getStudyStreak());
        assertTrue(StudyActivity.record(student, today.minusDays(1)));
        assertEquals(2, student.getStudyStreak());
        assertTrue(StudyActivity.record(student, today));
        assertEquals(3, student.getStudyStreak());
        assertFalse(StudyActivity.record(student, today));
        assertEquals(3, student.getStudyStreak());
    }
}
