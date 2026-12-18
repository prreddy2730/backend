package com.aistudyplanner.service;

import com.aistudyplanner.model.dto.response.SubjectResponse;
import com.aistudyplanner.model.entity.Exam;
import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.model.entity.Subject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Exam Lifecycle & Subject Mapping Tests")
class ExamLifecycleTest {

    @Test
    @DisplayName("Subject with expired past exam (yesterday) must remain ACTIVE and have null upcoming exam days")
    void testSubjectWithExpiredExamDoesNotShowExamToday() {
        LocalDate today = LocalDate.now();
        LocalDate yesterday = today.minusDays(1);

        Student student = Student.builder()
                .id(UUID.randomUUID())
                .fullName("Test Student")
                .build();

        Subject subject = Subject.builder()
                .id(UUID.randomUUID())
                .student(student)
                .subjectName("Applied Maths")
                .subjectCode("MATH101")
                .credits(4)
                .difficultyLevel(3)
                .build();

        Exam expiredExam = Exam.builder()
                .id(UUID.randomUUID())
                .subject(subject)
                .student(student)
                .examName("Maths Midterm")
                .examDate(yesterday)
                .isCompleted(false)
                .build();

        List<Exam> exams = new ArrayList<>();
        exams.add(expiredExam);
        subject.setExams(exams);

        SubjectResponse response = StudentMapper.toSubjectResponse(subject);

        assertThat(response).isNotNull();
        assertThat(response.getSubjectName()).isEqualTo("Applied Maths");
        assertThat(response.getNextExamDate()).isNull();
        assertThat(response.getDaysUntilExam()).isNull();
    }

    @Test
    @DisplayName("Subject with exam today must have daysUntilExam = 0")
    void testSubjectWithExamTodayHasZeroDays() {
        LocalDate today = LocalDate.now();

        Student student = Student.builder()
                .id(UUID.randomUUID())
                .fullName("Test Student")
                .build();

        Subject subject = Subject.builder()
                .id(UUID.randomUUID())
                .student(student)
                .subjectName("Java Programming")
                .subjectCode("CS102")
                .credits(4)
                .difficultyLevel(2)
                .build();

        Exam todayExam = Exam.builder()
                .id(UUID.randomUUID())
                .subject(subject)
                .student(student)
                .examName("Java Final")
                .examDate(today)
                .isCompleted(false)
                .build();

        List<Exam> exams = new ArrayList<>();
        exams.add(todayExam);
        subject.setExams(exams);

        SubjectResponse response = StudentMapper.toSubjectResponse(subject);

        assertThat(response).isNotNull();
        assertThat(response.getNextExamDate()).isEqualTo(today);
        assertThat(response.getDaysUntilExam()).isEqualTo(0L);
    }

    @Test
    @DisplayName("Subject with upcoming exam in 5 days must have daysUntilExam = 5")
    void testSubjectWithUpcomingExamHasPositiveDays() {
        LocalDate today = LocalDate.now();
        LocalDate futureDate = today.plusDays(5);

        Student student = Student.builder()
                .id(UUID.randomUUID())
                .fullName("Test Student")
                .build();

        Subject subject = Subject.builder()
                .id(UUID.randomUUID())
                .student(student)
                .subjectName("Database Systems")
                .subjectCode("CS301")
                .credits(3)
                .difficultyLevel(4)
                .build();

        Exam futureExam = Exam.builder()
                .id(UUID.randomUUID())
                .subject(subject)
                .student(student)
                .examName("DB Quiz")
                .examDate(futureDate)
                .isCompleted(false)
                .build();

        List<Exam> exams = new ArrayList<>();
        exams.add(futureExam);
        subject.setExams(exams);

        SubjectResponse response = StudentMapper.toSubjectResponse(subject);

        assertThat(response).isNotNull();
        assertThat(response.getNextExamDate()).isEqualTo(futureDate);
        assertThat(response.getDaysUntilExam()).isEqualTo(5L);
    }

    @Test
    @DisplayName("Subject with both past exam and upcoming exam selects only the upcoming exam")
    void testSubjectWithPastAndUpcomingExamsPicksUpcoming() {
        LocalDate today = LocalDate.now();
        LocalDate pastDate = today.minusDays(10);
        LocalDate upcomingDate = today.plusDays(3);

        Student student = Student.builder()
                .id(UUID.randomUUID())
                .fullName("Test Student")
                .build();

        Subject subject = Subject.builder()
                .id(UUID.randomUUID())
                .student(student)
                .subjectName("Physics")
                .subjectCode("PHY101")
                .credits(4)
                .difficultyLevel(4)
                .build();

        Exam pastExam = Exam.builder()
                .id(UUID.randomUUID())
                .subject(subject)
                .student(student)
                .examName("Physics Quiz 1")
                .examDate(pastDate)
                .isCompleted(true)
                .build();

        Exam upcomingExam = Exam.builder()
                .id(UUID.randomUUID())
                .subject(subject)
                .student(student)
                .examName("Physics Midterm")
                .examDate(upcomingDate)
                .isCompleted(false)
                .build();

        List<Exam> exams = new ArrayList<>();
        exams.add(pastExam);
        exams.add(upcomingExam);
        subject.setExams(exams);

        SubjectResponse response = StudentMapper.toSubjectResponse(subject);

        assertThat(response).isNotNull();
        assertThat(response.getNextExamDate()).isEqualTo(upcomingDate);
        assertThat(response.getDaysUntilExam()).isEqualTo(3L);
        assertThat(response.getIsCompleted()).isFalse();
        assertThat(response.getTotalExams()).isEqualTo(2);
        assertThat(response.getCompletedExams()).isEqualTo(1);
    }

    @Test
    @DisplayName("Subject where all exams are completed/past has isCompleted = true and records lastExamDate")
    void testSubjectWithAllExamsFinishedIsMarkedCompleted() {
        LocalDate today = LocalDate.now();
        LocalDate pastDate1 = today.minusDays(5);
        LocalDate pastDate2 = today.minusDays(1);

        Student student = Student.builder()
                .id(UUID.randomUUID())
                .fullName("Test Student")
                .build();

        Subject subject = Subject.builder()
                .id(UUID.randomUUID())
                .student(student)
                .subjectName("Applied Maths")
                .subjectCode("MATH101")
                .credits(4)
                .difficultyLevel(3)
                .build();

        Exam exam1 = Exam.builder()
                .id(UUID.randomUUID())
                .subject(subject)
                .student(student)
                .examName("Maths Midterm")
                .examDate(pastDate1)
                .isCompleted(true)
                .build();

        Exam exam2 = Exam.builder()
                .id(UUID.randomUUID())
                .subject(subject)
                .student(student)
                .examName("Maths Final")
                .examDate(pastDate2)
                .isCompleted(false) // Passed date
                .build();

        List<Exam> exams = new ArrayList<>();
        exams.add(exam1);
        exams.add(exam2);
        subject.setExams(exams);

        SubjectResponse response = StudentMapper.toSubjectResponse(subject);

        assertThat(response).isNotNull();
        assertThat(response.getNextExamDate()).isNull();
        assertThat(response.getDaysUntilExam()).isNull();
        assertThat(response.getIsCompleted()).isTrue();
        assertThat(response.getTotalExams()).isEqualTo(2);
        assertThat(response.getCompletedExams()).isEqualTo(2);
        assertThat(response.getLastExamDate()).isEqualTo(pastDate2);
    }
}
