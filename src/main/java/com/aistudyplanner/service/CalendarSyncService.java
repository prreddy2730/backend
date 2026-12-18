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
            exams.stream().filter(ex -> ex.getExamDate() != null).limit(4).forEach(ex -> {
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
        return generateFeedByToken(rawToken, null);
    }

    @Transactional(readOnly = true)
    public String generateFeedByToken(String rawToken, String timezone) {
        String cleanToken = rawToken != null ? rawToken.replace(".ics", "").trim() : "";
        Student student = studentRepository.findByCalendarSyncToken(cleanToken)
                .orElseThrow(() -> new ResourceNotFoundException("Calendar feed token not found"));
        return icsCalendarService.generateIcsForActiveTimetableAndExams(student.getId(), timezone);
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
     * Parses pasted/uploaded Google Calendar .ics text to extract busy external VEVENT summaries & dates,
     * unfolding RFC 5545 folded lines and unescaping text.
     */
    public List<Map<String, String>> parseExternalIcsEvents(String icsContent) {
        return parseExternalIcsEvents(null, icsContent);
    }

    @Transactional(readOnly = true)
    public List<Map<String, String>> parseExternalIcsEvents(UUID studentId, String icsContent) {
        if (icsContent == null || icsContent.isBlank()) return List.of();

        // Unfold RFC 5545 multi-line fields (\r\n or \n followed by space/tab)
        String unfolded = icsContent
                .replace("\r\n ", "")
                .replace("\r\n\t", "")
                .replace("\n ", "")
                .replace("\n\t", "");

        List<TimetableSlot> activeSlots = List.of();
        Timetable activeTimetable = null;
        if (studentId != null) {
            activeTimetable = timetableRepository.findByStudentIdAndIsActiveTrue(studentId).orElse(null);
            if (activeTimetable != null) {
                activeSlots = timetableSlotRepository.findAllByTimetableIdOrderBySlotDate(activeTimetable.getId());
            }
        }

        List<Map<String, String>> events = new ArrayList<>();
        String[] blocks = unfolded.split("(?i)BEGIN:VEVENT");
        for (int i = 1; i < blocks.length; i++) {
            String block = blocks[i];
            int endIdx = block.toUpperCase(Locale.ROOT).indexOf("END:VEVENT");
            if (endIdx > 0) block = block.substring(0, endIdx);
            String summary = extractIcsField(block, "SUMMARY");
            String dtstart = extractIcsField(block, "DTSTART");
            String dtend = extractIcsField(block, "DTEND");
            if (summary != null && !summary.isBlank()) {
                Map<String, String> item = new LinkedHashMap<>();
                item.put("summary", unescapeIcsText(summary));
                String cleanStart = dtstart != null ? formatReadableIcsTime(dtstart) : "";
                String cleanEnd = dtend != null ? formatReadableIcsTime(dtend) : "";
                item.put("start", cleanStart);
                item.put("end", cleanEnd);
                String conflict = detectConflict(dtstart, dtend, activeSlots, activeTimetable);
                if (conflict != null) {
                    item.put("conflict", conflict);
                }
                events.add(item);
            }
        }

        // Prioritize most recent/upcoming events (Google exports often place oldest years first)
        events.sort((a, b) -> b.getOrDefault("start", "").compareTo(a.getOrDefault("start", "")));
        return events.size() > 60 ? events.subList(0, 60) : events;
    }

    private String detectConflict(String dtstart, String dtend, List<TimetableSlot> slots, Timetable activeTimetable) {
        if (dtstart == null || slots == null || slots.isEmpty()) return null;
        String digits = dtstart.replaceAll("[^0-9]", "");
        if (digits.length() < 8) return null;
        try {
            LocalDate eventDate = LocalDate.parse(digits.substring(0, 8), DateTimeFormatter.BASIC_ISO_DATE);
            LocalTime evStart = digits.length() >= 12
                    ? LocalTime.of(Integer.parseInt(digits.substring(8, 10)), Integer.parseInt(digits.substring(10, 12)))
                    : LocalTime.MIN;
            LocalTime evEnd = LocalTime.MAX;
            if (dtend != null) {
                String endDigits = dtend.replaceAll("[^0-9]", "");
                if (endDigits.length() >= 12) {
                    evEnd = LocalTime.of(Integer.parseInt(endDigits.substring(8, 10)), Integer.parseInt(endDigits.substring(10, 12)));
                }
            }
            for (TimetableSlot slot : slots) {
                LocalDate slotDate = slot.getSlotDate();
                if (slotDate == null && activeTimetable != null && activeTimetable.getWeekStartDate() != null && slot.getDayOfWeek() != null) {
                    slotDate = activeTimetable.getWeekStartDate().plusDays(slot.getDayOfWeek());
                }
                if (!eventDate.equals(slotDate)) continue;
                LocalTime sStart = slot.getStartTime() != null ? slot.getStartTime() : LocalTime.of(9, 0);
                LocalTime sEnd = slot.getEndTime() != null ? slot.getEndTime() : sStart.plusMinutes(45);
                if (evStart.isBefore(sEnd) && evEnd.isAfter(sStart)) {
                    String subName = slot.getSubject() != null ? slot.getSubject().getSubjectName() : "Study";
                    return "Overlaps " + subName + " (" + sStart + "-" + sEnd + ")";
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private String formatReadableIcsTime(String raw) {
        String clean = raw.trim();
        String digits = clean.replaceAll("[^0-9]", "");
        if (digits.length() >= 12) {
            return digits.substring(0, 4) + "-" + digits.substring(4, 6) + "-" + digits.substring(6, 8)
                    + " " + digits.substring(8, 10) + ":" + digits.substring(10, 12)
                    + (clean.endsWith("Z") ? " UTC" : "");
        }
        if (digits.length() >= 8) {
            return digits.substring(0, 4) + "-" + digits.substring(4, 6) + "-" + digits.substring(6, 8);
        }
        return clean;
    }

    private String unescapeIcsText(String text) {
        if (text == null) return "";
        return text.replace("\\n", "\n")
                .replace("\\N", "\n")
                .replace("\\,", ",")
                .replace("\\;", ";")
                .replace("\\\\", "\\");
    }

    private String extractIcsField(String block, String key) {
        String upperKey = key.toUpperCase(Locale.ROOT);
        for (String line : block.split("\\r?\\n")) {
            String upperLine = line.toUpperCase(Locale.ROOT);
            if (upperLine.startsWith(upperKey + ":") || upperLine.startsWith(upperKey + ";")) {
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
