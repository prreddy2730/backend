package com.aistudyplanner.service;

import com.aistudyplanner.exception.ResourceNotFoundException;
import com.aistudyplanner.model.dto.response.TimetableResponse;
import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.model.entity.Subject;
import com.aistudyplanner.model.entity.Timetable;
import com.aistudyplanner.model.entity.TimetableSlot;
import com.aistudyplanner.repository.ExamRepository;
import com.aistudyplanner.repository.MarksRepository;
import com.aistudyplanner.repository.StudentRepository;
import com.aistudyplanner.repository.SubjectRepository;
import com.aistudyplanner.repository.TimetableRepository;
import com.aistudyplanner.repository.TimetableSlotRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TimetableLifecycleIntegrationTest {

    @Mock
    private TimetableRepository timetableRepository;

    @Mock
    private TimetableSlotRepository timetableSlotRepository;

    @Mock
    private SubjectRepository subjectRepository;

    @Mock
    private MarksRepository marksRepository;

    @Mock
    private ExamRepository examRepository;

    @Mock
    private StudentRepository studentRepository;

    @Mock
    private MaterialTopicReader materialTopicReader;

    @Mock
    private GroqService groqService;

    private TimetableService timetableService;

    private Student student;
    private UUID studentId;
    private Timetable activeTimetable;
    private UUID activeTimetableId;

    @BeforeEach
    void setUp() {
        timetableService = new TimetableService(
                timetableRepository,
                timetableSlotRepository,
                subjectRepository,
                marksRepository,
                examRepository,
                studentRepository,
                materialTopicReader,
                groqService
        );

        studentId = UUID.randomUUID();
        student = Student.builder()
                .id(studentId)
                .email("student@test.com")
                .availableHoursPerDay(java.math.BigDecimal.valueOf(2.0))
                .preferredStudyTime("EVENING")
                .build();

        activeTimetableId = UUID.randomUUID();
        activeTimetable = Timetable.builder()
                .id(activeTimetableId)
                .student(student)
                .title("Study Plan: 2026-09-01 to 2026-09-14")
                .weekStartDate(LocalDate.of(2026, 9, 1))
                .isAiGenerated(true)
                .isActive(true)
                .createdAt(OffsetDateTime.now())
                .slots(new ArrayList<>())
                .build();
    }

    @Test
    void archiveActiveTimetable_setsIsActiveFalse_withoutDeletingData() {
        when(timetableRepository.findByStudentIdAndIsActiveTrue(studentId))
                .thenReturn(Optional.of(activeTimetable));
        when(timetableRepository.save(any(Timetable.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        timetableService.archiveActiveTimetable(studentId);

        assertFalse(activeTimetable.getIsActive(), "Archived timetable must have isActive = false");
        verify(timetableRepository).save(activeTimetable);
        verify(timetableRepository, never()).delete(any());
        verify(timetableSlotRepository, never()).delete(any());
    }

    @Test
    void archiveActiveTimetable_throwsNotFound_whenNoActiveTimetable() {
        when(timetableRepository.findByStudentIdAndIsActiveTrue(studentId))
                .thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () ->
                timetableService.archiveActiveTimetable(studentId)
        );
    }

    @Test
    void getTimetableHistory_returnsOnlyArchivedTimetablesWithAggregatedStats() {
        Timetable archivedTimetable = Timetable.builder()
                .id(UUID.randomUUID())
                .student(student)
                .title("Past Study Plan: 2026-08-15 to 2026-08-28")
                .weekStartDate(LocalDate.of(2026, 8, 15))
                .isAiGenerated(true)
                .isActive(false)
                .createdAt(OffsetDateTime.now().minusDays(20))
                .slots(new ArrayList<>())
                .build();

        Subject sub = Subject.builder().id(UUID.randomUUID()).subjectName("Physics").build();

        TimetableSlot completedSlot = TimetableSlot.builder()
                .id(UUID.randomUUID())
                .timetable(archivedTimetable)
                .subject(sub)
                .slotDate(LocalDate.of(2026, 8, 16))
                .startTime(LocalTime.of(17, 0))
                .endTime(LocalTime.of(18, 0))
                .isCompleted(true)
                .build();

        TimetableSlot missedSlot = TimetableSlot.builder()
                .id(UUID.randomUUID())
                .timetable(archivedTimetable)
                .subject(sub)
                .slotDate(LocalDate.of(2026, 8, 17))
                .startTime(LocalTime.of(17, 0))
                .endTime(LocalTime.of(18, 0))
                .isCompleted(false)
                .build();

        archivedTimetable.getSlots().add(completedSlot);
        archivedTimetable.getSlots().add(missedSlot);

        when(timetableRepository.findAllByStudentIdWithSlots(studentId))
                .thenReturn(List.of(activeTimetable, archivedTimetable));

        List<TimetableResponse> history = timetableService.getTimetableHistory(studentId);

        assertEquals(1, history.size(), "Only archived timetables should be in history");
        TimetableResponse histResponse = history.get(0);
        assertEquals(archivedTimetable.getId(), histResponse.getId());
        assertFalse(histResponse.getIsActive());
        assertEquals(2, histResponse.getTotalSessions());
        assertEquals(1, histResponse.getCompletedSessions());
        assertEquals(1, histResponse.getMissedSessions());
    }

    @Test
    void getTimetableById_validatesOwnership() {
        UUID otherStudentId = UUID.randomUUID();
        when(timetableRepository.findById(activeTimetableId))
                .thenReturn(Optional.of(activeTimetable));

        // When requesting by rightful student: success
        when(timetableSlotRepository.findAllByTimetableIdOrderBySlotDate(activeTimetableId))
                .thenReturn(new ArrayList<>());
        TimetableResponse res = timetableService.getTimetableById(studentId, activeTimetableId);
        assertNotNull(res);
        assertEquals(activeTimetableId, res.getId());

        // When requesting by different student: throws IllegalArgumentException
        assertThrows(IllegalArgumentException.class, () ->
                timetableService.getTimetableById(otherStudentId, activeTimetableId)
        );
    }
}
