package com.aistudyplanner.service;

import com.aistudyplanner.model.entity.Student;
import java.time.LocalDate;
import java.time.ZoneId;

/** One calendar day per signed-in visit, regardless of server location or repeated requests. */
final class StudyActivity {
    static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");

    private StudyActivity() {}

    static LocalDate today() {
        return LocalDate.now(ZONE);
    }

    static boolean record(Student student, LocalDate today) {
        LocalDate previous = student.getLastActiveDate();
        if (previous != null && previous.isAfter(today)) return false;
        int count = student.getStudyStreak() == null ? 0 : student.getStudyStreak();
        var days = student.getVisitDays();
        boolean added = days.add(today);
        if (student.getCreatedAt() != null) days.add(student.getCreatedAt().atZoneSameInstant(ZONE).toLocalDate());
        // Last activity is dated evidence. An older streak total alone is not.
        if (previous != null) days.add(previous);
        int next = 1;
        while (days.contains(today.minusDays(next))) next++;
        if (today.equals(previous)) next = Math.max(next, count);
        if (today.minusDays(1).equals(previous)) next = Math.max(next, count + 1);
        if (!added && today.equals(previous) && next == count) return false;
        student.setLastActiveDate(today);
        student.setStudyStreak(next);
        return true;
    }
}
