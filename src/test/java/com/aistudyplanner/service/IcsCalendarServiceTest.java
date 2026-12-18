package com.aistudyplanner.service;

import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.model.entity.Subject;
import com.aistudyplanner.model.entity.Timetable;
import com.aistudyplanner.model.entity.TimetableSlot;
import com.aistudyplanner.repository.TimetableRepository;
import com.aistudyplanner.repository.TimetableSlotRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class IcsCalendarServiceTest {

    @Mock
    private TimetableRepository timetableRepository;

    @Mock
    private TimetableSlotRepository timetableSlotRepository;

    @Mock
    private MaterialTopicReader materialTopicReader;

    @InjectMocks
    private IcsCalendarService icsCalendarService;

    private UUID studentId;
    private Student student;
    private Timetable timetable;

    @BeforeEach
    void setUp() {
        studentId = UUID.randomUUID();
        student = Student.builder().id(studentId).fullName("Aswin Student").build();
        timetable = Timetable.builder()
                .id(UUID.randomUUID())
                .student(student)
                .isActive(true)
                .weekStartDate(LocalDate.of(2026, 9, 21))
                .title("Calculus Exam Sprint")
                .build();
    }

    @Test
    @DisplayName("generateIcsForActiveTimetable: returns valid RFC 5545 calendar with slot events and provenance")
    void testGenerateIcs_WithActiveTimetableAndSlots() {
        Subject math = Subject.builder().id(UUID.randomUUID()).subjectName("Mathematics").build();

        TimetableSlot slot1 = TimetableSlot.builder()
                .id(UUID.randomUUID())
                .timetable(timetable)
                .subject(math)
                .slotDate(LocalDate.of(2026, 9, 21))
                .startTime(LocalTime.of(9, 0))
                .endTime(LocalTime.of(9, 45))
                .topic("Calculus - Sequences")
                .build();

        TimetableSlot slot2 = TimetableSlot.builder()
                .id(UUID.randomUUID())
                .timetable(timetable)
                .subject(math)
                .slotDate(LocalDate.of(2026, 9, 22))
                .startTime(LocalTime.of(9, 0))
                .endTime(LocalTime.of(9, 45))
                .topic("Calculus - Limits")
                .build();

        when(timetableRepository.findByStudentIdAndIsActiveTrue(studentId)).thenReturn(Optional.of(timetable));
        when(timetableSlotRepository.findAllByTimetableIdOrderBySlotDate(timetable.getId()))
                .thenReturn(List.of(slot1, slot2));

        when(materialTopicReader.resolveTopicDetail(eq(studentId), eq(math.getId()), eq("Calculus - Sequences"), eq("Mathematics")))
                .thenReturn(MaterialTopicReader.TopicDetail.builder()
                        .materialId(UUID.randomUUID())
                        .materialTitle("MATHEMATICS.pdf")
                        .chapter("Calculus")
                        .sourcePage("Page 12")
                        .phase("LEARN")
                        .difficulty("MEDIUM")
                        .difficultyScore(50)
                        .whatToStudy(List.of("Sequences definition", "Convergence test"))
                        .build());

        when(materialTopicReader.resolveTopicDetail(eq(studentId), eq(math.getId()), eq("Calculus - Limits"), eq("Mathematics")))
                .thenReturn(MaterialTopicReader.TopicDetail.builder()
                        .materialId(UUID.randomUUID())
                        .materialTitle("MATHEMATICS.pdf")
                        .chapter("Calculus")
                        .sourcePage("Page 25")
                        .phase("LEARN")
                        .difficulty("HARD")
                        .difficultyScore(75)
                        .whatToStudy(List.of("Epsilon-delta proofs", "L'Hopital rule"))
                        .build());

        String ics = icsCalendarService.generateIcsForActiveTimetable(studentId);

        assertNotNull(ics);
        assertTrue(ics.startsWith("BEGIN:VCALENDAR"));
        assertTrue(ics.endsWith("END:VCALENDAR\r\n"));
        assertTrue(ics.contains("VERSION:2.0"));
        assertTrue(ics.contains("PRODID:-//AI Study Planner//Academic Horizon Engine//EN"));

        // Slot 1 assertions
        assertTrue(ics.contains("DTSTART:20260921T090000"));
        assertTrue(ics.contains("DTEND:20260921T094500"));
        assertTrue(ics.contains("SUMMARY:Mathematics: [LEARN] Calculus - Sequences"));
        assertTrue(ics.contains("Source Material: MATHEMATICS.pdf"));
        assertTrue(ics.contains("Page: Page 12"));
        assertTrue(ics.contains("Sequences definition\\, Convergence test"));

        // Slot 2 assertions
        assertTrue(ics.contains("DTSTART:20260922T090000"));
        assertTrue(ics.contains("DTEND:20260922T094500"));
        assertTrue(ics.contains("SUMMARY:Mathematics: [LEARN] Calculus - Limits"));
        assertTrue(ics.contains("Page: Page 25"));
    }

    @Test
    @DisplayName("generateIcsForActiveTimetable: returns clean empty calendar when student has no active timetable")
    void testGenerateIcs_WithoutActiveTimetable() {
        when(timetableRepository.findByStudentIdAndIsActiveTrue(studentId)).thenReturn(Optional.empty());

        String ics = icsCalendarService.generateIcsForActiveTimetable(studentId);

        assertNotNull(ics);
        assertTrue(ics.startsWith("BEGIN:VCALENDAR"));
        assertTrue(ics.endsWith("END:VCALENDAR\r\n"));
        assertFalse(ics.contains("BEGIN:VEVENT"));
    }

    @Test
    @DisplayName("generateIcsForActiveTimetable(tz): emits requested timezone instead of hardcoded UTC and single-escaped newlines")
    void testGenerateIcs_WithTimezone() {
        Subject cs = Subject.builder().id(UUID.randomUUID()).subjectName("Algorithms").build();
        TimetableSlot slot = TimetableSlot.builder()
                .id(UUID.randomUUID())
                .timetable(timetable)
                .subject(cs)
                .slotDate(LocalDate.of(2026, 12, 18))
                .startTime(LocalTime.of(17, 0))
                .endTime(LocalTime.of(18, 30))
                .topic("Dynamic Programming")
                .build();

        when(timetableRepository.findByStudentIdAndIsActiveTrue(studentId)).thenReturn(Optional.of(timetable));
        when(timetableSlotRepository.findAllByTimetableIdOrderBySlotDate(timetable.getId())).thenReturn(List.of(slot));
        when(materialTopicReader.resolveTopicDetail(eq(studentId), eq(cs.getId()), eq("Dynamic Programming"), eq("Algorithms")))
                .thenReturn(MaterialTopicReader.TopicDetail.builder().phase("LEARN").whatToStudy(List.of("Memoization")).build());

        String ics = icsCalendarService.generateIcsForActiveTimetable(studentId, "Asia/Kolkata");

        assertTrue(ics.contains("X-WR-TIMEZONE:Asia/Kolkata"));
        assertTrue(ics.contains("DTSTART:20261218T170000"));
        assertTrue(ics.contains("Subject: Algorithms\\nTopic: Dynamic Programming"));
        assertFalse(ics.contains("\\\\n"));
    }
}
