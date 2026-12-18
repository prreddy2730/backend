package com.aistudyplanner.service;

import com.aistudyplanner.exception.ResourceNotFoundException;
import com.aistudyplanner.model.dto.response.FocusAnalyticsResponse;
import com.aistudyplanner.model.dto.response.FocusAnalyticsResponse.FocusSessionItem;
import com.aistudyplanner.model.entity.FocusSession;
import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.repository.FocusSessionRepository;
import com.aistudyplanner.repository.StudentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class FocusSessionService {

    private final FocusSessionRepository focusSessionRepository;
    private final StudentRepository studentRepository;

    @Transactional
    public FocusSessionItem logFocusSession(
            UUID studentId,
            UUID subjectId,
            UUID timetableSlotId,
            String topic,
            String mode,
            Integer focusMinutes,
            Integer breakMinutes,
            Integer completedBlocks,
            Integer distractionCount,
            String soundscape,
            Boolean completed) {
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student not found"));

        int mins = focusMinutes != null ? Math.max(1, Math.min(240, focusMinutes)) : 25;
        int brk = breakMinutes != null ? Math.max(0, Math.min(60, breakMinutes)) : 5;
        int blocks = completedBlocks != null ? Math.max(1, completedBlocks) : 1;
        int distractions = distractionCount != null ? Math.max(0, distractionCount) : 0;
        boolean done = completed == null || completed;

        FocusSession entity = FocusSession.builder()
                .student(student)
                .subjectId(subjectId)
                .timetableSlotId(timetableSlotId)
                .topic(topic != null && !topic.isBlank() ? topic.trim() : "Deep Focus Block")
                .mode(mode != null && !mode.isBlank() ? mode.trim().toUpperCase(Locale.ROOT) : "POMODORO")
                .focusMinutes(mins)
                .breakMinutes(brk)
                .completedBlocks(blocks)
                .distractionCount(distractions)
                .soundscape(soundscape != null && !soundscape.isBlank() ? soundscape : "off")
                .completed(done)
                .startedAt(OffsetDateTime.now().minusMinutes(mins))
                .endedAt(OffsetDateTime.now())
                .build();

        FocusSession saved = focusSessionRepository.save(entity);

        if (done && mins >= 10) {
            StudyActivity.record(student, StudyActivity.today());
            studentRepository.save(student);
        }

        return toItem(saved);
    }

    @Transactional(readOnly = true)
    public FocusAnalyticsResponse getAnalytics(UUID studentId) {
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student not found"));

        List<FocusSession> all = focusSessionRepository.findAllByStudentIdOrderByStartedAtDesc(studentId);
        LocalDate today = LocalDate.now();
        OffsetDateTime weekAgo = OffsetDateTime.now().minusDays(7);

        int todayMins = 0;
        int weekMins = 0;
        int totalMins = 0;
        int totalBreaks = 0;
        int completedBlocks = 0;
        int distractions = 0;
        Map<String, Integer> soundCounts = new HashMap<>();

        for (FocusSession s : all) {
            int mins = s.getFocusMinutes() != null ? s.getFocusMinutes() : 0;
            int brk = s.getBreakMinutes() != null ? s.getBreakMinutes() : 0;
            int blk = s.getCompletedBlocks() != null ? s.getCompletedBlocks() : 1;
            int dist = s.getDistractionCount() != null ? s.getDistractionCount() : 0;

            totalMins += mins;
            totalBreaks += brk;
            if (Boolean.TRUE.equals(s.getCompleted())) {
                completedBlocks += blk;
            }
            distractions += dist;

            if (s.getStartedAt() != null) {
                if (s.getStartedAt().toLocalDate().equals(today)) {
                    todayMins += mins;
                }
                if (s.getStartedAt().isAfter(weekAgo)) {
                    weekMins += mins;
                }
            }

            if (s.getSoundscape() != null && !"off".equalsIgnoreCase(s.getSoundscape())) {
                soundCounts.merge(s.getSoundscape(), 1, Integer::sum);
            }
        }

        String favSound = soundCounts.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse("brown_noise");

        int totalActions = completedBlocks + distractions;
        int efficiency = totalActions == 0
                ? 100
                : Math.max(40, Math.min(100, (int) Math.round((completedBlocks * 100.0) / totalActions)));

        List<FocusSessionItem> recent = all.stream().limit(10).map(this::toItem).toList();

        return FocusAnalyticsResponse.builder()
                .todayFocusMinutes(todayMins)
                .weekFocusMinutes(weekMins)
                .totalFocusMinutes(totalMins)
                .totalBreakMinutes(totalBreaks)
                .completedBlocks(completedBlocks)
                .totalDistractions(distractions)
                .focusEfficiencyScore(efficiency)
                .favoriteSoundscape(favSound)
                .currentStreak(student.getStudyStreak() != null ? student.getStudyStreak() : 0)
                .recentSessions(recent)
                .build();
    }

    @Transactional
    public FocusSessionItem updateFocusSession(
            UUID studentId,
            UUID sessionId,
            String topic,
            String mode,
            Integer focusMinutes,
            Integer breakMinutes,
            Integer distractionCount) {
        FocusSession session = focusSessionRepository.findByIdAndStudentId(sessionId, studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Focus session not found"));

        if (topic != null && !topic.isBlank()) {
            session.setTopic(topic.trim());
        }
        if (mode != null && !mode.isBlank()) {
            session.setMode(mode.trim().toUpperCase(Locale.ROOT));
        }
        if (focusMinutes != null) {
            session.setFocusMinutes(Math.max(1, Math.min(240, focusMinutes)));
        }
        if (breakMinutes != null) {
            session.setBreakMinutes(Math.max(0, Math.min(60, breakMinutes)));
        }
        if (distractionCount != null) {
            session.setDistractionCount(Math.max(0, distractionCount));
        }

        return toItem(focusSessionRepository.save(session));
    }

    @Transactional
    public void deleteFocusSession(UUID studentId, UUID sessionId) {
        FocusSession session = focusSessionRepository.findByIdAndStudentId(sessionId, studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Focus session not found"));
        focusSessionRepository.delete(session);
    }

    private FocusSessionItem toItem(FocusSession s) {
        return FocusSessionItem.builder()
                .id(s.getId())
                .subjectId(s.getSubjectId())
                .topic(s.getTopic())
                .mode(s.getMode())
                .focusMinutes(s.getFocusMinutes())
                .breakMinutes(s.getBreakMinutes())
                .completedBlocks(s.getCompletedBlocks())
                .distractionCount(s.getDistractionCount())
                .soundscape(s.getSoundscape())
                .completed(s.getCompleted())
                .startedAt(s.getStartedAt())
                .build();
    }
}
