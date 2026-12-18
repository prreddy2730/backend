package com.aistudyplanner.service;

import com.aistudyplanner.model.entity.Subject;
import com.aistudyplanner.model.entity.Timetable;
import com.aistudyplanner.model.entity.TimetableSlot;
import com.aistudyplanner.repository.ExamRepository;
import com.aistudyplanner.repository.StudentRepository;
import com.aistudyplanner.repository.StudyReminderRepository;
import com.aistudyplanner.repository.TimetableRepository;
import com.aistudyplanner.repository.TimetableSlotRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class CalendarSyncServiceTest {

    @Mock private StudentRepository studentRepository;
    @Mock private TimetableRepository timetableRepository;
    @Mock private TimetableSlotRepository timetableSlotRepository;
    @Mock private ExamRepository examRepository;
    @Mock private StudyReminderRepository reminderRepository;
    @Mock private IcsCalendarService icsCalendarService;

    @InjectMocks
    private CalendarSyncService calendarSyncService;

    @Test
    void parseExternalIcsEvents_unfoldsFoldedLinesAndDetectsSlotConflict() {
        UUID studentId = UUID.randomUUID();
        Timetable active = Timetable.builder().id(UUID.randomUUID()).isActive(true).build();
        Subject ml = Subject.builder().id(UUID.randomUUID()).subjectName("Machine Learning").build();
        TimetableSlot slot = TimetableSlot.builder()
                .id(UUID.randomUUID())
                .timetable(active)
                .subject(ml)
                .slotDate(LocalDate.of(2026, 12, 18))
                .startTime(LocalTime.of(17, 0))
                .endTime(LocalTime.of(18, 30))
                .build();

        when(timetableRepository.findByStudentIdAndIsActiveTrue(studentId)).thenReturn(Optional.of(active));
        when(timetableSlotRepository.findAllByTimetableIdOrderBySlotDate(active.getId())).thenReturn(List.of(slot));

        String ics = "BEGIN:VCALENDAR\r\n" +
                "BEGIN:VEVENT\r\n" +
                "SUMMARY:Team Standup\\, Engineering\r\n" +
                "  Sync\r\n" +
                "DTSTART;TZID=Asia/Kolkata:20261218T173000\r\n" +
                "DTEND;TZID=Asia/Kolkata:20261218T180000\r\n" +
                "END:VEVENT\r\n" +
                "END:VCALENDAR\r\n";

        List<Map<String, String>> parsed = calendarSyncService.parseExternalIcsEvents(studentId, ics);
        assertEquals(1, parsed.size());
        assertEquals("Team Standup, Engineering Sync", parsed.get(0).get("summary"));
        assertEquals("2026-12-18 17:30", parsed.get(0).get("start"));
        assertNotNull(parsed.get(0).get("conflict"));
        assertTrue(parsed.get(0).get("conflict").contains("Machine Learning"));
    }
}
