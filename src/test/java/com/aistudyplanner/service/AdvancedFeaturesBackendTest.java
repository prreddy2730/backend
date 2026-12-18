package com.aistudyplanner.service;

import com.aistudyplanner.model.dto.response.CalendarSyncInfoResponse;
import com.aistudyplanner.model.dto.response.FocusAnalyticsResponse;
import com.aistudyplanner.model.dto.response.MockExamResponse;
import com.aistudyplanner.model.dto.response.QuizQuestion;
import com.aistudyplanner.model.dto.response.RoomQuizBattleResponse;
import com.aistudyplanner.model.entity.*;
import com.aistudyplanner.repository.*;
import com.aistudyplanner.service.ai.AiProviderGateway;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AdvancedFeaturesBackendTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Mock private StudyRoomRepository studyRoomRepository;
    @Mock private StudyRoomParticipantRepository participantRepository;
    @Mock private StudyRoomMessageRepository messageRepository;
    @Mock private StudyRoomQuizBattleRepository battleRepository;
    @Mock private StudyRoomQuizScoreRepository scoreRepository;
    @Mock private StudentRepository studentRepository;
    @Mock private MaterialQuizService materialQuizService;
    @Mock private AiProviderGateway aiProviderGateway;
    @Mock private FocusSessionRepository focusSessionRepository;
    @Mock private TimetableRepository timetableRepository;
    @Mock private TimetableSlotRepository timetableSlotRepository;
    @Mock private ExamRepository examRepository;
    @Mock private StudyReminderRepository reminderRepository;
    @Mock private IcsCalendarService icsCalendarService;
    @Mock private MockExamRepository mockExamRepository;
    @Mock private SubjectRepository subjectRepository;
    @Mock private MaterialRepository materialRepository;

    @Test
    void roomQuizBattleLaunchesAndUpdatesLeaderboard() throws Exception {
        UUID studentId = UUID.randomUUID();
        UUID roomId = UUID.randomUUID();
        UUID battleId = UUID.randomUUID();
        Student student = Student.builder().id(studentId).fullName("Rohan").build();
        StudyRoom room = StudyRoom.builder().id(roomId).roomCode("ROOM1").owner(student).subjectName("DBMS").topic("Normalization").build();

        when(studentRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(studyRoomRepository.findByRoomCodeIgnoreCase("ROOM1")).thenReturn(Optional.of(room));
        when(aiProviderGateway.complete(any())).thenThrow(new RuntimeException("offline test fallback"));
        when(battleRepository.save(any(StudyRoomQuizBattle.class))).thenAnswer(inv -> {
            StudyRoomQuizBattle b = inv.getArgument(0);
            b.setId(battleId);
            return b;
        });
        when(scoreRepository.findAllByBattleIdOrderByScorePercentDescTimeTakenSecondsAsc(battleId))
                .thenReturn(List.of());

        RoomQuizBattleService service = new RoomQuizBattleService(
                studyRoomRepository, participantRepository, messageRepository,
                battleRepository, scoreRepository, studentRepository,
                materialQuizService, aiProviderGateway, objectMapper);

        RoomQuizBattleResponse launched = service.launchBattle(studentId, "ROOM1", null, "BCNF");
        assertThat(launched.getQuestions()).hasSize(5);
        assertThat(launched.getTopic()).isEqualTo("BCNF");

        StudyRoomQuizBattle savedBattle = StudyRoomQuizBattle.builder()
                .id(battleId)
                .room(room)
                .startedBy(student)
                .startedByName("Rohan")
                .topic("BCNF")
                .questionsJson(objectMapper.writeValueAsString(launched.getQuestions()))
                .totalQuestions(5)
                .status("ACTIVE")
                .build();
        when(battleRepository.findByIdAndRoomId(battleId, roomId)).thenReturn(Optional.of(savedBattle));
        when(scoreRepository.findByBattleIdAndStudentId(battleId, studentId)).thenReturn(Optional.empty());
        when(scoreRepository.save(any(StudyRoomQuizScore.class))).thenAnswer(inv -> inv.getArgument(0));
        when(scoreRepository.findAllByBattleIdOrderByScorePercentDescTimeTakenSecondsAsc(battleId))
                .thenReturn(List.of(StudyRoomQuizScore.builder()
                        .battle(savedBattle)
                        .student(student)
                        .studentName("Rohan")
                        .scorePercent(80)
                        .correctCount(4)
                        .totalQuestions(5)
                        .timeTakenSeconds(42)
                        .build()));

        QuizQuestion q1 = launched.getQuestions().get(0);
        RoomQuizBattleResponse submitted = service.submitAnswers(
                studentId, "ROOM1", battleId, Map.of(String.valueOf(q1.getId()), q1.getCorrectOptionIndex()), 42);
        assertThat(submitted.getLeaderboard()).hasSize(1);
        assertThat(submitted.getLeaderboard().get(0).getScorePercent()).isEqualTo(80);
    }

    @Test
    void focusSessionServiceLogsBlockUpdatesStreakAndComputesAnalytics() {
        UUID studentId = UUID.randomUUID();
        Student student = Student.builder().id(studentId).studyStreak(3).build();
        when(studentRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(focusSessionRepository.save(any(FocusSession.class))).thenAnswer(inv -> {
            FocusSession f = inv.getArgument(0);
            f.setId(UUID.randomUUID());
            return f;
        });

        FocusSessionService service = new FocusSessionService(focusSessionRepository, studentRepository);
        var logged = service.logFocusSession(studentId, null, null, "Graphs", "POMODORO", 25, 5, 1, 1, "brown_noise", true);
        assertThat(logged.getFocusMinutes()).isEqualTo(25);
        assertThat(logged.getSoundscape()).isEqualTo("brown_noise");

        when(focusSessionRepository.findAllByStudentIdOrderByStartedAtDesc(studentId)).thenReturn(List.of(
                FocusSession.builder().id(UUID.randomUUID()).student(student).focusMinutes(25).breakMinutes(5)
                        .completedBlocks(1).distractionCount(1).soundscape("brown_noise").completed(true)
                        .startedAt(OffsetDateTime.now()).build()
        ));
        FocusAnalyticsResponse analytics = service.getAnalytics(studentId);
        assertThat(analytics.getTodayFocusMinutes()).isEqualTo(25);
        assertThat(analytics.getFavoriteSoundscape()).isEqualTo("brown_noise");
        assertThat(analytics.getFocusEfficiencyScore()).isEqualTo(50);
    }

    @Test
    void calendarSyncParsesExternalIcsAndIssuesFeedToken() {
        UUID studentId = UUID.randomUUID();
        Student student = Student.builder().id(studentId).build();
        when(studentRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(timetableRepository.findByStudentIdAndIsActiveTrue(studentId)).thenReturn(Optional.empty());
        when(examRepository.findUpcomingExams(any(), any())).thenReturn(List.of(
                Exam.builder().id(UUID.randomUUID()).examName("OS Midterm").examDate(LocalDate.now().plusDays(5)).build()
        ));
        when(reminderRepository.findAllByStudentIdOrderByRemindAtAsc(studentId)).thenReturn(List.of());

        CalendarSyncService cal = new CalendarSyncService(
                studentRepository, timetableRepository, timetableSlotRepository,
                examRepository, reminderRepository, icsCalendarService);
        CalendarSyncInfoResponse info = cal.getSyncInfo(studentId);
        assertThat(info.getFeedToken()).isNotBlank();
        assertThat(info.getUpcomingGoogleEvents()).hasSize(1);

        String sampleIcs = "BEGIN:VCALENDAR\nBEGIN:VEVENT\nSUMMARY:Doctor Appointment\nDTSTART:20261220T140000Z\nDTEND:20261220T150000Z\nEND:VEVENT\nEND:VCALENDAR";
        var parsed = cal.parseExternalIcsEvents(sampleIcs);
        assertThat(parsed).hasSize(1);
        assertThat(parsed.get(0).get("summary")).isEqualTo("Doctor Appointment");
    }

    @Test
    void mockExamServiceGeneratesTimedSectionsAndDiagnosesWeakTopics() throws Exception {
        UUID studentId = UUID.randomUUID();
        UUID mockId = UUID.randomUUID();
        Student student = Student.builder().id(studentId).fullName("Test").build();
        when(studentRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(materialRepository.findAllByStudentIdOrderByCreatedAtDesc(studentId)).thenReturn(List.of());
        when(aiProviderGateway.complete(any())).thenThrow(new RuntimeException("fallback"));
        when(mockExamRepository.save(any(MockExam.class))).thenAnswer(inv -> {
            MockExam e = inv.getArgument(0);
            if (e.getId() == null) e.setId(mockId);
            return e;
        });

        MockExamService service = new MockExamService(
                mockExamRepository, studentRepository, subjectRepository,
                examRepository, materialRepository, aiProviderGateway, objectMapper);

        MockExamResponse generated = service.generateMockExam(studentId, null, null, 30, 9, "Paging, Deadlocks, Scheduling");
        assertThat(generated.getQuestions()).hasSize(9);
        assertThat(generated.getSections()).hasSize(3);

        MockExam stored = MockExam.builder()
                .id(mockId)
                .student(student)
                .title(generated.getTitle())
                .syllabusTopics(generated.getSyllabusTopics())
                .durationMinutes(30)
                .totalMarks(generated.getTotalMarks())
                .sectionsJson(objectMapper.writeValueAsString(generated.getSections()))
                .questionsJson(objectMapper.writeValueAsString(generated.getQuestions()))
                .status("READY")
                .build();
        when(mockExamRepository.findByIdAndStudentId(mockId, studentId)).thenReturn(Optional.of(stored));

        MockExamResponse graded = service.submitMockExam(studentId, mockId, Map.of("1", 0), 480);
        assertThat(graded.getStatus()).isEqualTo("COMPLETED");
        assertThat(graded.getSectionBreakdown()).hasSize(3);
        assertThat(graded.getWeakTopics()).isNotEmpty();

        MockExamResponse renamed = service.updateMockExam(studentId, mockId, "Updated OS Mock", "Deadlocks");
        assertThat(renamed.getTitle()).isEqualTo("Updated OS Mock");
        service.deleteMockExam(studentId, mockId);
        verify(mockExamRepository).delete(stored);
    }

    @Test
    void focusCalendarAndBattleCrudOperationsWorkCleanly() {
        UUID studentId = UUID.randomUUID();
        UUID focusId = UUID.randomUUID();
        FocusSession existingFocus = FocusSession.builder()
                .id(focusId)
                .topic("Graphs")
                .mode("POMODORO")
                .focusMinutes(25)
                .breakMinutes(5)
                .distractionCount(1)
                .completed(true)
                .build();
        when(focusSessionRepository.findByIdAndStudentId(focusId, studentId)).thenReturn(Optional.of(existingFocus));
        when(focusSessionRepository.save(any(FocusSession.class))).thenAnswer(inv -> inv.getArgument(0));

        FocusSessionService focusService = new FocusSessionService(focusSessionRepository, studentRepository);
        var updatedFocus = focusService.updateFocusSession(studentId, focusId, "Shortest Paths", "DEEP_50", 50, 10, 0);
        assertThat(updatedFocus.getTopic()).isEqualTo("Shortest Paths");
        assertThat(updatedFocus.getFocusMinutes()).isEqualTo(50);
        focusService.deleteFocusSession(studentId, focusId);
        verify(focusSessionRepository).delete(existingFocus);

        UUID reminderId = UUID.randomUUID();
        StudyReminder reminder = StudyReminder.builder()
                .id(reminderId)
                .title("Revise SQL")
                .reminderType("CUSTOM")
                .remindAt(OffsetDateTime.now().plusHours(1))
                .leadMinutes(15)
                .isEnabled(true)
                .build();
        when(reminderRepository.findByIdAndStudentId(reminderId, studentId)).thenReturn(Optional.of(reminder));
        when(reminderRepository.save(any(StudyReminder.class))).thenAnswer(inv -> inv.getArgument(0));

        CalendarSyncService calService = new CalendarSyncService(
                studentRepository, timetableRepository, timetableSlotRepository,
                examRepository, reminderRepository, icsCalendarService);
        var updatedRem = calService.updateReminder(studentId, reminderId, "Revise BCNF", "EXAM", null, 30, false, "Chapter 4");
        assertThat(updatedRem.getTitle()).isEqualTo("Revise BCNF");
        assertThat(updatedRem.getIsEnabled()).isFalse();
    }
}
