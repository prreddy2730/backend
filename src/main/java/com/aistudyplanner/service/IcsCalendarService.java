package com.aistudyplanner.service;

import com.aistudyplanner.model.entity.Subject;
import com.aistudyplanner.model.entity.Timetable;
import com.aistudyplanner.model.entity.TimetableSlot;
import com.aistudyplanner.repository.ExamRepository;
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

    private static final DateTimeFormatter UTC_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'");

    /**
     * Generates an RFC 5545 compliant .ics calendar feed for the student's active study plan.
     */
    @Transactional(readOnly = true)
    public String generateIcsForActiveTimetable(UUID studentId) {
        Timetable timetable = timetableRepository.findByStudentIdAndIsActiveTrue(studentId)
                .orElse(null);

        if (timetable == null) {
            return generateEmptyCalendar();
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
        ics.append("X-WR-TIMEZONE:UTC\r\n");

        String nowStamp = OffsetDateTime.now().format(UTC_FORMATTER);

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
            desc.append("Subject: ").append(subjectName).append("\\n");
            desc.append("Topic: ").append(topic).append("\\n");
            if (detail.getPhase() != null) {
                desc.append("Phase: ").append(detail.getPhase()).append("\\n");
            }
            if (detail.getMaterialTitle() != null) {
                desc.append("Source Material: ").append(detail.getMaterialTitle()).append("\\n");
            }
            if (detail.getSourcePage() != null) {
                desc.append("Page: ").append(detail.getSourcePage()).append("\\n");
            } else if (detail.getChapter() != null) {
                desc.append("Chapter: ").append(detail.getChapter()).append("\\n");
            }
            if (detail.getWhatToStudy() != null && !detail.getWhatToStudy().isEmpty()) {
                desc.append("What to study: ").append(String.join(", ", detail.getWhatToStudy())).append("\\n");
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
     * Generates a combined RFC 5545 feed containing active study timetable slots AND upcoming exam alerts.
     */
    @Transactional(readOnly = true)
    public String generateIcsForActiveTimetableAndExams(UUID studentId) {
        String base = generateIcsForActiveTimetable(studentId);
        if (examRepository == null) {
            return base;
        }
        var exams = examRepository.findUpcomingExams(studentId, LocalDate.now());
        if (exams == null || exams.isEmpty()) {
            return base;
        }
        String nowStamp = OffsetDateTime.now().format(UTC_FORMATTER);
        StringBuilder examEvents = new StringBuilder();
        for (var ex : exams) {
            LocalDate date = ex.getExamDate();
            if (date == null) continue;
            String startStr = date.format(DateTimeFormatter.BASIC_ISO_DATE) + "T090000";
            String endStr = date.format(DateTimeFormatter.BASIC_ISO_DATE) + "T110000";
            String subName = ex.getSubject() != null ? ex.getSubject().getSubjectName() : "Exam";
            String title = escapeIcsText("[EXAM] " + subName + " - " + (ex.getExamName() != null ? ex.getExamName() : "Exam"));
            String syllabus = ex.getSyllabusCovered() != null ? ex.getSyllabusCovered() : "Course syllabus";
            examEvents.append("BEGIN:VEVENT\r\n")
                    .append("UID:exam-").append(ex.getId()).append("@aistudyplanner.com\r\n")
                    .append("DTSTAMP:").append(nowStamp).append("\r\n")
                    .append("DTSTART:").append(startStr).append("\r\n")
                    .append("DTEND:").append(endStr).append("\r\n")
                    .append("SUMMARY:").append(title).append("\r\n")
                    .append("DESCRIPTION:").append(escapeIcsText("Exam Reminder\\nSyllabus: " + syllabus)).append("\r\n")
                    .append("BEGIN:VALARM\r\nTRIGGER:-P1D\r\nACTION:DISPLAY\r\nDESCRIPTION:Exam Tomorrow: ").append(title).append("\r\nEND:VALARM\r\n")
                    .append("BEGIN:VALARM\r\nTRIGGER:-PT2H\r\nACTION:DISPLAY\r\nDESCRIPTION:Exam in 2 hours: ").append(title).append("\r\nEND:VALARM\r\n")
                    .append("END:VEVENT\r\n");
        }
        return base.replace("END:VCALENDAR\r\n", examEvents + "END:VCALENDAR\r\n");
    }

    private String generateEmptyCalendar() {
        return "BEGIN:VCALENDAR\r\n" +
                "VERSION:2.0\r\n" +
                "PRODID:-//AI Study Planner//Academic Horizon Engine//EN\r\n" +
                "CALSCALE:GREGORIAN\r\n" +
                "METHOD:PUBLISH\r\n" +
                "X-WR-CALNAME:AI Study Plan\r\n" +
                "END:VCALENDAR\r\n";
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
