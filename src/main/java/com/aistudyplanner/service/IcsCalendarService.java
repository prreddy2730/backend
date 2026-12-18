package com.aistudyplanner.service;

import com.aistudyplanner.model.entity.StudyReminder;
import com.aistudyplanner.model.entity.Subject;
import com.aistudyplanner.model.entity.Timetable;
import com.aistudyplanner.model.entity.TimetableSlot;
import com.aistudyplanner.repository.ExamRepository;
import com.aistudyplanner.repository.StudyReminderRepository;
import com.aistudyplanner.repository.TimetableRepository;
import com.aistudyplanner.repository.TimetableSlotRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class IcsCalendarService {

    private final TimetableRepository timetableRepository;
    private final TimetableSlotRepository timetableSlotRepository;
    private final MaterialTopicReader materialTopicReader;

    @Autowired(required = false)
    private ExamRepository examRepository;

    @Autowired(required = false)
    private StudyReminderRepository studyReminderRepository;

    private static final DateTimeFormatter UTC_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'");
    private static final DateTimeFormatter LOCAL_ICS_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss");

    /**
     * Generates an RFC 5545 compliant .ics calendar feed for the student's active study plan.
     */
    @Transactional(readOnly = true)
    public String generateIcsForActiveTimetable(UUID studentId) {
        return generateIcsForActiveTimetable(studentId, null);
    }

    /**
     * Generates an RFC 5545 compliant .ics calendar feed for the student's active study plan
     * with an optional client IANA timezone (so floating local slot times are not forced to UTC).
     */
    @Transactional(readOnly = true)
    public String generateIcsForActiveTimetable(UUID studentId, String timezone) {
        String safeTz = sanitizeTimezone(timezone);
        Timetable timetable = timetableRepository.findByStudentIdAndIsActiveTrue(studentId)
                .orElse(null);

        if (timetable == null) {
            return generateEmptyCalendar(safeTz);
        }

        List<TimetableSlot> slots = timetableSlotRepository.findAllByTimetableIdOrderBySlotDate(timetable.getId());
        if (slots.isEmpty()) {
            slots = timetableSlotRepository.findAllByTimetableIdOrderByDayOfWeekAscStartTimeAsc(timetable.getId());
        }

        StringBuilder ics = new StringBuilder();
        ics.append("BEGIN:VCALENDAR\r\n");
        ics.append("VERSION:2.0\r\n");
        ics.append("PRODID:-//AI Study Planner//Academic Horizon Engine//EN\r\n");
        ics.append("CALSCALE:GREGORIAN\r\n");
        ics.append("METHOD:PUBLISH\r\n");
        ics.append("X-WR-CALNAME:AI Study Plan\r\n");
        if (safeTz != null) {
            ics.append("X-WR-TIMEZONE:").append(safeTz).append("\r\n");
        }

        String nowStamp = OffsetDateTime.now(ZoneOffset.UTC).format(UTC_FORMATTER);

        for (TimetableSlot slot : slots) {
            LocalDate slotDate = slot.getSlotDate();
            if (slotDate == null && timetable.getWeekStartDate() != null && slot.getDayOfWeek() != null) {
                slotDate = timetable.getWeekStartDate().plusDays(slot.getDayOfWeek());
            }
            if (slotDate == null) {
                continue;
            }

            LocalTime startTime = slot.getStartTime() != null ? slot.getStartTime() : LocalTime.of(9, 0);
            LocalTime endTime = slot.getEndTime() != null ? slot.getEndTime() : startTime.plusMinutes(45);

            String startStr = slotDate.format(DateTimeFormatter.BASIC_ISO_DATE) + "T" + startTime.format(DateTimeFormatter.ofPattern("HHmmss"));
            String endStr = slotDate.format(DateTimeFormatter.BASIC_ISO_DATE) + "T" + endTime.format(DateTimeFormatter.ofPattern("HHmmss"));

            Subject subject = slot.getSubject();
            String subjectName = subject != null ? subject.getSubjectName() : "Study Session";
            String topic = slot.getTopic() != null ? slot.getTopic() : "General Study";

            var detail = materialTopicReader.resolveTopicDetail(
                    studentId,
                    subject != null ? subject.getId() : null,
                    topic,
                    subjectName
            );

            String phaseBadge = detail.getPhase() != null ? "[" + detail.getPhase() + "] " : "";
            String summary = escapeIcsText(subjectName + ": " + phaseBadge + topic);

            StringBuilder desc = new StringBuilder();
            desc.append("Subject: ").append(subjectName).append("\n");
            desc.append("Topic: ").append(topic).append("\n");
            if (detail.getPhase() != null) {
                desc.append("Phase: ").append(detail.getPhase()).append("\n");
            }
            if (detail.getMaterialTitle() != null) {
                desc.append("Source Material: ").append(detail.getMaterialTitle()).append("\n");
            }
            if (detail.getSourcePage() != null) {
                desc.append("Page: ").append(detail.getSourcePage()).append("\n");
            } else if (detail.getChapter() != null) {
                desc.append("Chapter: ").append(detail.getChapter()).append("\n");
            }
            if (detail.getWhatToStudy() != null && !detail.getWhatToStudy().isEmpty()) {
                desc.append("What to study: ").append(String.join(", ", detail.getWhatToStudy())).append("\n");
            }

            ics.append("BEGIN:VEVENT\r\n");
            ics.append("UID:slot-").append(slot.getId() != null ? slot.getId() : UUID.randomUUID()).append("@aistudyplanner.com\r\n");
            ics.append("DTSTAMP:").append(nowStamp).append("\r\n");
            ics.append("DTSTART:").append(startStr).append("\r\n");
            ics.append("DTEND:").append(endStr).append("\r\n");
            ics.append("SUMMARY:").append(summary).append("\r\n");
            ics.append("DESCRIPTION:").append(escapeIcsText(desc.toString())).append("\r\n");
            ics.append("LOCATION:AI Study Planner\r\n");
            ics.append("STATUS:CONFIRMED\r\n");
            ics.append("END:VEVENT\r\n");
        }

        ics.append("END:VCALENDAR\r\n");
        return ics.toString();
    }

    /**
     * Generates a combined RFC 5545 feed containing active study timetable slots, upcoming exam alerts,
     * and enabled custom study reminders.
     */
    @Transactional(readOnly = true)
    public String generateIcsForActiveTimetableAndExams(UUID studentId) {
        return generateIcsForActiveTimetableAndExams(studentId, null);
    }

    /**
     * Timezone-aware variant of combined RFC 5545 feed.
     */
    @Transactional(readOnly = true)
    public String generateIcsForActiveTimetableAndExams(UUID studentId, String timezone) {
        String safeTz = sanitizeTimezone(timezone);
        String base = generateIcsForActiveTimetable(studentId, safeTz);
        String nowStamp = OffsetDateTime.now(ZoneOffset.UTC).format(UTC_FORMATTER);
        StringBuilder extraEvents = new StringBuilder();

        if (examRepository != null) {
            var exams = examRepository.findUpcomingExams(studentId, LocalDate.now());
            if (exams != null && !exams.isEmpty()) {
                for (var ex : exams) {
                    LocalDate date = ex.getExamDate();
                    if (date == null) continue;
                    String startStr = date.format(DateTimeFormatter.BASIC_ISO_DATE) + "T090000";
                    String endStr = date.format(DateTimeFormatter.BASIC_ISO_DATE) + "T110000";
                    String subName = ex.getSubject() != null ? ex.getSubject().getSubjectName() : "Exam";
                    String title = escapeIcsText("[EXAM] " + subName + " - " + (ex.getExamName() != null ? ex.getExamName() : "Exam"));
                    String syllabus = ex.getSyllabusCovered() != null ? ex.getSyllabusCovered() : "Course syllabus";
                    extraEvents.append("BEGIN:VEVENT\r\n")
                            .append("UID:exam-").append(ex.getId()).append("@aistudyplanner.com\r\n")
                            .append("DTSTAMP:").append(nowStamp).append("\r\n")
                            .append("DTSTART:").append(startStr).append("\r\n")
                            .append("DTEND:").append(endStr).append("\r\n")
                            .append("SUMMARY:").append(title).append("\r\n")
                            .append("DESCRIPTION:").append(escapeIcsText("Exam Reminder\nSyllabus: " + syllabus)).append("\r\n")
                            .append("BEGIN:VALARM\r\nTRIGGER:-P1D\r\nACTION:DISPLAY\r\nDESCRIPTION:Exam Tomorrow: ").append(title).append("\r\nEND:VALARM\r\n")
                            .append("BEGIN:VALARM\r\nTRIGGER:-PT2H\r\nACTION:DISPLAY\r\nDESCRIPTION:Exam in 2 hours: ").append(title).append("\r\nEND:VALARM\r\n")
                            .append("END:VEVENT\r\n");
                }
            }
        }

        if (studyReminderRepository != null) {
            List<StudyReminder> reminders = studyReminderRepository.findAllByStudentIdOrderByRemindAtAsc(studentId);
            ZoneId targetZone = resolveZoneOrDefault(safeTz);
            if (reminders != null) {
                for (StudyReminder r : reminders) {
                    if (Boolean.FALSE.equals(r.getIsEnabled()) || r.getRemindAt() == null) continue;
                    String startStr;
                    String endStr;
                    if (safeTz != null) {
                        ZonedDateTime zdt = r.getRemindAt().atZoneSameInstant(targetZone);
                        startStr = zdt.format(LOCAL_ICS_FORMATTER);
                        endStr = zdt.plusMinutes(30).format(LOCAL_ICS_FORMATTER);
                    } else {
                        OffsetDateTime utc = r.getRemindAt().withOffsetSameInstant(ZoneOffset.UTC);
                        startStr = utc.format(UTC_FORMATTER);
                        endStr = utc.plusMinutes(30).format(UTC_FORMATTER);
                    }
                    String remTitle = escapeIcsText("[REMINDER] " + (r.getTitle() != null ? r.getTitle() : "Study Reminder"));
                    int lead = r.getLeadMinutes() != null ? Math.max(0, r.getLeadMinutes()) : 30;
                    extraEvents.append("BEGIN:VEVENT\r\n")
                            .append("UID:reminder-").append(r.getId()).append("@aistudyplanner.com\r\n")
                            .append("DTSTAMP:").append(nowStamp).append("\r\n")
                            .append("DTSTART:").append(startStr).append("\r\n")
                            .append("DTEND:").append(endStr).append("\r\n")
                            .append("SUMMARY:").append(remTitle).append("\r\n")
                            .append("DESCRIPTION:").append(escapeIcsText("Study Reminder (" + r.getReminderType() + ")")).append("\r\n")
                            .append("BEGIN:VALARM\r\nTRIGGER:-PT").append(lead).append("M\r\nACTION:DISPLAY\r\nDESCRIPTION:").append(remTitle).append("\r\nEND:VALARM\r\n")
                            .append("END:VEVENT\r\n");
                }
            }
        }

        if (extraEvents.isEmpty()) {
            return base;
        }
        return base.replace("END:VCALENDAR\r\n", extraEvents + "END:VCALENDAR\r\n");
    }

    private String generateEmptyCalendar(String safeTz) {
        StringBuilder sb = new StringBuilder();
        sb.append("BEGIN:VCALENDAR\r\n")
                .append("VERSION:2.0\r\n")
                .append("PRODID:-//AI Study Planner//Academic Horizon Engine//EN\r\n")
                .append("CALSCALE:GREGORIAN\r\n")
                .append("METHOD:PUBLISH\r\n")
                .append("X-WR-CALNAME:AI Study Plan\r\n");
        if (safeTz != null) {
            sb.append("X-WR-TIMEZONE:").append(safeTz).append("\r\n");
        }
        sb.append("END:VCALENDAR\r\n");
        return sb.toString();
    }

    private String sanitizeTimezone(String timezone) {
        if (timezone == null || timezone.isBlank()) return null;
        try {
            return ZoneId.of(timezone.trim()).getId();
        } catch (Exception ignored) {
            return null;
        }
    }

    private ZoneId resolveZoneOrDefault(String safeTz) {
        if (safeTz != null) {
            return ZoneId.of(safeTz);
        }
        return ZoneOffset.UTC;
    }

    private String escapeIcsText(String text) {
        if (text == null) return "";
        return text.replace("\\", "\\\\")
                   .replace(";", "\\;")
                   .replace(",", "\\,")
                   .replace("\r", "")
                   .replace("\n", "\\n");
    }
}
