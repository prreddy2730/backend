package com.aistudyplanner.service;

import com.aistudyplanner.exception.ResourceNotFoundException;
import com.aistudyplanner.model.dto.response.CalendarSyncInfoResponse;
import com.aistudyplanner.model.dto.response.CalendarSyncInfoResponse.GoogleQuickEvent;
import com.aistudyplanner.model.dto.response.CalendarSyncInfoResponse.ReminderItem;
import com.aistudyplanner.model.entity.*;
import com.aistudyplanner.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Service
@RequiredArgsConstructor
public class CalendarSyncService {

    private final StudentRepository studentRepository;
    private final TimetableRepository timetableRepository;
    private final TimetableSlotRepository timetableSlotRepository;
    private final ExamRepository examRepository;
    private final StudyReminderRepository reminderRepository;
    private final IcsCalendarService icsCalendarService;

    private static final DateTimeFormatter GCAL_FMT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss");

    @Transactional
    public CalendarSyncInfoResponse getSyncInfo(UUID studentId) {
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student not found"));

        if (student.getCalendarSyncToken() == null || student.getCalendarSyncToken().isBlank()) {
            student.setCalendarSyncToken(UUID.randomUUID().toString().replace("-", ""));
            studentRepository.save(student);
        }

        Timetable active = timetableRepository.findByStudentIdAndIsActiveTrue(studentId).orElse(null);
        List<TimetableSlot> slots = active != null
                ? timetableSlotRepository.findAllByTimetableIdOrderBySlotDate(active.getId())
                : List.of();
        List<Exam> exams = examRepository.findUpcomingExams(studentId, LocalDate.now());
        List<StudyReminder> reminders = reminderRepository.findAllByStudentIdOrderByRemindAtAsc(studentId);

        List<GoogleQuickEvent> quickEvents = new ArrayList<>();
        if (exams != null) {
            exams.stream().limit(4).forEach(ex -> {
                LocalDate date = ex.getExamDate();
                String sub = ex.getSubject() != null ? ex.getSubject().getSubjectName() : "Exam";
                String title = sub + ": " + (ex.getExamName() != null ? ex.getExamName() : "Exam");
                String start = date.format(DateTimeFormatter.BASIC_ISO_DATE) + "T090000";
                String end = date.format(DateTimeFormatter.BASIC_ISO_DATE) + "T110000";
                String gcalUrl = buildGoogleCalendarTemplateUrl(
                        title,
                        start + "/" + end,
                        "Syllabus: " + (ex.getSyllabusCovered() != null ? ex.getSyllabusCovered() : "Full course")
                );
                quickEvents.add(GoogleQuickEvent.builder()
                        .id("exam-" + ex.getId())
                        .title(title)
                        .type("EXAM")
                        .startLabel(date.toString())
                        .googleCalendarUrl(gcalUrl)
                        .build());
            });
        }

        slots.stream().filter(s -> !Boolean.TRUE.equals(s.getIsCompleted())).limit(5).forEach(s -> {
            LocalDate date = s.getSlotDate();
            if (date == null && active != null && active.getWeekStartDate() != null && s.getDayOfWeek() != null) {
                date = active.getWeekStartDate().plusDays(s.getDayOfWeek());
            }
            if (date == null) date = LocalDate.now();
            LocalTime st = s.getStartTime() != null ? s.getStartTime() : LocalTime.of(18, 0);
            LocalTime en = s.getEndTime() != null ? s.getEndTime() : st.plusMinutes(45);
            String sub = s.getSubject() != null ? s.getSubject().getSubjectName() : "Study";
            String title = sub + " — " + (s.getTopic() != null ? s.getTopic() : "Focus Session");
            String start = date.atTime(st).format(GCAL_FMT);
            String end = date.atTime(en).format(GCAL_FMT);
            quickEvents.add(GoogleQuickEvent.builder()
                    .id("slot-" + s.getId())
                    .title(title)
                    .type("SLOT")
                    .startLabel(date + " " + st)
                    .googleCalendarUrl(buildGoogleCalendarTemplateUrl(title, start + "/" + end, "Scheduled by AI Study Planner"))
                    .build());
        });

        List<ReminderItem> reminderItems = reminders.stream()
                .map(r -> ReminderItem.builder()
                        .id(r.getId())
                        .title(r.getTitle())
                        .reminderType(r.getReminderType())
                        .remindAt(r.getRemindAt())
                        .leadMinutes(r.getLeadMinutes())
                        .isEnabled(r.getIsEnabled())
                        .notes(r.getNotes())
                        .build())
                .toList();

        return CalendarSyncInfoResponse.builder()
                .feedToken(student.getCalendarSyncToken())
                .feedPath("/api/calendar/feed/" + student.getCalendarSyncToken() + ".ics")
                .activeSlotsCount(slots.size())
                .upcomingExamsCount(exams != null ? exams.size() : 0)
                .upcomingGoogleEvents(quickEvents)
                .reminders(reminderItems)
                .build();
    }

    @Transactional
    public String rotateSyncToken(UUID studentId) {
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student not found"));
        String token = UUID.randomUUID().toString().replace("-", "");
        student.setCalendarSyncToken(token);
        studentRepository.save(student);
        return token;
    }

    @Transactional(readOnly = true)
    public String generateFeedByToken(String rawToken) {
        String cleanToken = rawToken != null ? rawToken.replace(".ics", "").trim() : "";
        Student student = studentRepository.findByCalendarSyncToken(cleanToken)
                .orElseThrow(() -> new ResourceNotFoundException("Calendar feed token not found"));
        return icsCalendarService.generateIcsForActiveTimetableAndExams(student.getId());
    }

    @Transactional
    public ReminderItem createReminder(
            UUID studentId,
            String title,
            String reminderType,
            OffsetDateTime remindAt,
            Integer leadMinutes,
            String notes) {
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student not found"));
        StudyReminder saved = reminderRepository.save(StudyReminder.builder()
                .student(student)
                .title(title.trim())
                .reminderType(reminderType != null ? reminderType : "CUSTOM")
                .remindAt(remindAt != null ? remindAt : OffsetDateTime.now().plusHours(2))
                .leadMinutes(leadMinutes != null ? leadMinutes : 30)
                .isEnabled(true)
                .notes(notes)
                .build());
        return ReminderItem.builder()
                .id(saved.getId())
                .title(saved.getTitle())
                .reminderType(saved.getReminderType())
                .remindAt(saved.getRemindAt())
                .leadMinutes(saved.getLeadMinutes())
                .isEnabled(saved.getIsEnabled())
                .notes(saved.getNotes())
                .build();
    }

    @Transactional
    public ReminderItem updateReminder(
            UUID studentId,
            UUID reminderId,
            String title,
            String reminderType,
            OffsetDateTime remindAt,
            Integer leadMinutes,
            Boolean isEnabled,
            String notes) {
        StudyReminder r = reminderRepository.findByIdAndStudentId(reminderId, studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Reminder not found"));
        if (title != null && !title.isBlank()) {
            r.setTitle(title.trim());
        }
        if (reminderType != null && !reminderType.isBlank()) {
            r.setReminderType(reminderType.trim().toUpperCase(Locale.ROOT));
        }
        if (remindAt != null) {
            r.setRemindAt(remindAt);
        }
        if (leadMinutes != null) {
            r.setLeadMinutes(Math.max(0, leadMinutes));
        }
        if (isEnabled != null) {
            r.setIsEnabled(isEnabled);
        }
        if (notes != null) {
            r.setNotes(notes);
        }
        StudyReminder saved = reminderRepository.save(r);
        return ReminderItem.builder()
                .id(saved.getId())
                .title(saved.getTitle())
                .reminderType(saved.getReminderType())
                .remindAt(saved.getRemindAt())
                .leadMinutes(saved.getLeadMinutes())
                .isEnabled(saved.getIsEnabled())
                .notes(saved.getNotes())
                .build();
    }

    @Transactional
    public void deleteReminder(UUID studentId, UUID reminderId) {
        StudyReminder r = reminderRepository.findByIdAndStudentId(reminderId, studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Reminder not found"));
        reminderRepository.delete(r);
    }

    /**
     * Parses pasted/uploaded Google Calendar .ics text to extract busy external VEVENT summaries & dates.
     */
    public List<Map<String, String>> parseExternalIcsEvents(String icsContent) {
        if (icsContent == null || icsContent.isBlank()) return List.of();
        List<Map<String, String>> events = new ArrayList<>();
        String[] blocks = icsContent.split("BEGIN:VEVENT");
        for (int i = 1; i < blocks.length && events.size() < 25; i++) {
            String block = blocks[i];
            int endIdx = block.indexOf("END:VEVENT");
            if (endIdx > 0) block = block.substring(0, endIdx);
            String summary = extractIcsField(block, "SUMMARY");
            String dtstart = extractIcsField(block, "DTSTART");
            String dtend = extractIcsField(block, "DTEND");
            if (summary != null) {
                Map<String, String> item = new LinkedHashMap<>();
                item.put("summary", summary);
                item.put("start", dtstart != null ? dtstart : "");
                item.put("end", dtend != null ? dtend : "");
                events.add(item);
            }
        }
        return events;
    }

    private String extractIcsField(String block, String key) {
        for (String line : block.split("\\r?\\n")) {
            if (line.startsWith(key + ":") || line.startsWith(key + ";")) {
                int colon = line.indexOf(':');
                if (colon >= 0 && colon + 1 < line.length()) {
                    return line.substring(colon + 1).trim();
                }
            }
        }
        return null;
    }

    private String buildGoogleCalendarTemplateUrl(String title, String dates, String details) {
        return "https://calendar.google.com/calendar/render?action=TEMPLATE"
                + "&text=" + URLEncoder.encode(title, StandardCharsets.UTF_8)
                + "&dates=" + URLEncoder.encode(dates, StandardCharsets.UTF_8)
                + "&details=" + URLEncoder.encode(details, StandardCharsets.UTF_8);
    }
}
