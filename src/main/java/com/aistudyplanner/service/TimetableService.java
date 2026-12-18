package com.aistudyplanner.service;

import com.aistudyplanner.exception.ResourceNotFoundException;
import com.aistudyplanner.model.dto.request.GenerateTimetableRequest;
import com.aistudyplanner.model.dto.request.SlotRequest;
import com.aistudyplanner.model.dto.request.TimetableRequest;
import com.aistudyplanner.model.dto.response.SlotResponse;
import com.aistudyplanner.model.dto.response.TimetableResponse;
import com.aistudyplanner.model.StudyTimeWindow;
import com.aistudyplanner.model.entity.Exam;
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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@Slf4j
public class TimetableService {

    private final TimetableRepository timetableRepository;
    private final TimetableSlotRepository timetableSlotRepository;
    private final SubjectRepository subjectRepository;
    private final MarksRepository marksRepository;
    private final ExamRepository examRepository;
    private final StudentRepository studentRepository;
    private final MaterialTopicReader materialTopicReader;
    private final GroqService groqService;
    private final com.aistudyplanner.repository.StudyEvidenceSubmissionRepository evidenceRepository;

    @org.springframework.beans.factory.annotation.Autowired
    public TimetableService(
            TimetableRepository timetableRepository,
            TimetableSlotRepository timetableSlotRepository,
            SubjectRepository subjectRepository,
            MarksRepository marksRepository,
            ExamRepository examRepository,
            StudentRepository studentRepository,
            MaterialTopicReader materialTopicReader,
            GroqService groqService,
            com.aistudyplanner.repository.StudyEvidenceSubmissionRepository evidenceRepository
    ) {
        this.timetableRepository = timetableRepository;
        this.timetableSlotRepository = timetableSlotRepository;
        this.subjectRepository = subjectRepository;
        this.marksRepository = marksRepository;
        this.examRepository = examRepository;
        this.studentRepository = studentRepository;
        this.materialTopicReader = materialTopicReader;
        this.groqService = groqService;
        this.evidenceRepository = evidenceRepository;
    }

    public TimetableService(
            TimetableRepository timetableRepository,
            TimetableSlotRepository timetableSlotRepository,
            SubjectRepository subjectRepository,
            MarksRepository marksRepository,
            ExamRepository examRepository,
            StudentRepository studentRepository,
            MaterialTopicReader materialTopicReader,
            GroqService groqService
    ) {
        this(timetableRepository, timetableSlotRepository, subjectRepository, marksRepository, examRepository, studentRepository, materialTopicReader, groqService, null);
    }

    @Transactional
    public TimetableResponse generateAiTimetable(UUID studentId, GenerateTimetableRequest request) {
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student not found"));

        LocalDate startDate = request.getStartDate();
        double availableHours = (request.getAvailableHoursPerDay() != null && request.getAvailableHoursPerDay().doubleValue() > 0)
                ? request.getAvailableHoursPerDay().doubleValue()
                : (student.getAvailableHoursPerDay() != null
                    ? student.getAvailableHoursPerDay().doubleValue()
                    : com.aistudyplanner.util.Constants.DEFAULT_AVAILABLE_HOURS_PER_DAY);

        // Resolve the subjects to plan for FIRST — the exam deadline that defines the planning
        // horizon must be read from these specific subjects.
        List<Subject> allSubjects = subjectRepository.findAllByStudentId(studentId, org.springframework.data.domain.PageRequest.of(0, 100));
        if (allSubjects.isEmpty()) {
            throw new IllegalArgumentException("No subjects found. Please add subjects first.");
        }
        List<Subject> subjects;
        if (request.getSubjectIds() != null && !request.getSubjectIds().isEmpty()) {
            final List<UUID> requestedIds = request.getSubjectIds();
            subjects = allSubjects.stream()
                    .filter(s -> requestedIds.contains(s.getId()))
                    .collect(Collectors.toList());
            if (subjects.isEmpty()) {
                throw new IllegalArgumentException("None of the selected subjects were found for this student.");
            }
        } else {
            subjects = allSubjects;
        }

        // Upcoming, not-yet-completed exams for these subjects (earliest first). The exam date is the
        // real deadline, so this drives BOTH the planning horizon and subject prioritisation.
        List<Exam> upcomingExams = findUpcomingExamsForSubjects(studentId, subjects, startDate);

        // ---- Planning horizon: START -> the actual deadline. There is NO fixed maximum window. ----
        // Precedence:
        //   1) an explicit target deadline the user typed into the UI (their explicit choice wins);
        //   2) otherwise the FURTHEST upcoming exam for the selected subjects, so a 7/30/60/90-day-away
        //      exam yields a 7/30/60/90-day plan and a long horizon is never truncated to a fixed cap;
        //   3) otherwise an explicitly requested duration (there are no exams to plan around);
        //   4) otherwise a short default.
        LocalDate endDate;
        int actualDurationDays;
        LocalDate latestExamDate = upcomingExams.stream()
                .map(Exam::getExamDate)
                .max(Comparator.naturalOrder())
                .orElse(null);

        boolean useDeadlines = request.getUseDeadlines() == null || Boolean.TRUE.equals(request.getUseDeadlines());

        if (request.getTargetDeadlineDate() != null) {
            endDate = request.getTargetDeadlineDate();
            actualDurationDays = (int) ChronoUnit.DAYS.between(startDate, endDate);
            if (actualDurationDays < 1) {
                throw new IllegalArgumentException("Target deadline must be after start date");
            }
        } else if (useDeadlines && latestExamDate != null && latestExamDate.isAfter(startDate)) {
            // Dynamic horizon: span every day from the start up to the last exam.
            endDate = latestExamDate;
            actualDurationDays = (int) ChronoUnit.DAYS.between(startDate, endDate);
            log.info("Planning horizon derived from exam deadline: {} preparation days (start {} -> exam {})",
                    actualDurationDays, startDate, endDate);
        } else if (request.getDurationDays() != null) {
            actualDurationDays = request.getDurationDays();
            endDate = startDate.plusDays(actualDurationDays);
        } else {
            actualDurationDays = com.aistudyplanner.util.Constants.DAYS_PER_WEEK * 2;
            endDate = startDate.plusDays(actualDurationDays);
        }

        log.info("Generating timetable from {} to {} ({} days)", startDate, endDate, actualDurationDays);

        // Optional per-subject syllabus supplied in the generator wizard updates & persists onto Subject
        if (request.getSubjectSyllabi() != null && !request.getSubjectSyllabi().isEmpty()) {
            for (Subject subj : subjects) {
                String provided = request.getSubjectSyllabi().get(subj.getId());
                if (provided != null) {
                    String trimmed = provided.trim();
                    if (!trimmed.isEmpty() && !trimmed.equals(subj.getSyllabus())) {
                        subj.setSyllabus(trimmed);
                        subjectRepository.save(subj);
                    }
                }
            }
        }

        // Subject weights: weaker performance + higher difficulty + nearer exams => more sessions.
        Map<UUID, Double> subjectWeights = calculateSubjectWeights(studentId, subjects, upcomingExams, startDate);

        // Revision-before-each-exam: for any exam that falls INSIDE the plan (before the last study
        // day) reserve the day before it as revision for that subject. The final exam (at the horizon
        // end) is already covered by the generator's final-day revision.
        Map<UUID, LocalDate> examEveBySubject = buildExamEveMap(upcomingExams, startDate, endDate);

        // Deactivate all other timetables
        deactivateExistingTimetables(studentId);

        // Create new timetable with start date
        Timetable timetable = createNewTimetable(student, startDate, actualDurationDays);

        // Generate slots for actual duration.
        // Time source = the student's preferred study window; pace/session length = the requested style.
        List<TimetableSlot> slots = generateTimetableSlotsForDuration(
            timetable,
            subjects,
            subjectWeights,
            availableHours,
            startDate,
            actualDurationDays,
            request.getStyle(),
            examEveBySubject
        );
        timetableSlotRepository.saveAll(slots);

        log.info("Generated {} slots for {} days", slots.size(), actualDurationDays);

        return getTimetable(studentId);
    }

    /**
     * Upcoming, not-yet-completed exams for the given subjects on/after {@code fromDate}, earliest
     * first. Null-safe against a repository that returns no page (e.g. an unstubbed mock in tests).
     */
    private List<Exam> findUpcomingExamsForSubjects(UUID studentId, List<Subject> subjects, LocalDate fromDate) {
        Set<UUID> subjectIds = subjects.stream().map(Subject::getId).collect(Collectors.toSet());
        org.springframework.data.domain.Page<Exam> page = examRepository
                .findAllByStudentIdOrderByExamDateAsc(studentId, org.springframework.data.domain.PageRequest.of(0, 500));
        if (page == null) {
            return new ArrayList<>();
        }
        return page.getContent().stream()
                .filter(e -> e.getExamDate() != null)
                .filter(e -> !Boolean.TRUE.equals(e.getIsCompleted()))
                .filter(e -> !e.getExamDate().isBefore(fromDate))
                .filter(e -> e.getSubject() != null && subjectIds.contains(e.getSubject().getId()))
                .sorted(Comparator.comparing(Exam::getExamDate))
                .collect(Collectors.toList());
    }

    /**
     * For every subject whose exam falls strictly INSIDE the plan (before the horizon end), map the
     * subject to the day immediately before that exam so the generator can dedicate it to revision.
     * The exam at the horizon end is handled by the generator's final-day revision, so it is skipped
     * here. When a subject has several in-window exams the earliest eve is kept.
     */
    private Map<UUID, LocalDate> buildExamEveMap(List<Exam> upcomingExams, LocalDate startDate, LocalDate endDate) {
        Map<UUID, LocalDate> eves = new HashMap<>();
        for (Exam exam : upcomingExams) {
            if (exam.getSubject() == null || exam.getExamDate() == null) continue;
            LocalDate examDate = exam.getExamDate();
            if (!examDate.isBefore(endDate)) continue;          // only exams before the horizon end
            LocalDate eve = examDate.minusDays(1);
            if (eve.isBefore(startDate)) continue;               // no room to revise before it
            UUID subjectId = exam.getSubject().getId();
            LocalDate existing = eves.get(subjectId);
            if (existing == null || eve.isBefore(existing)) {
                eves.put(subjectId, eve);
            }
        }
        return eves;
    }

    /**
     * Calculate weight for each subject based on performance, difficulty and exam urgency. The exam
     * list is the already-resolved upcoming exams for the selected subjects (no fixed look-ahead cap),
     * so an exam far in the future is still considered — it simply carries no urgency bonus yet.
     *
     * @param referenceDate the day the plan starts; exam urgency is measured from here rather than
     *                      from "now", so a plan that starts next week weights its exams correctly
     */
    private Map<UUID, Double> calculateSubjectWeights(UUID studentId, List<Subject> subjects,
                                                      List<Exam> upcomingExams, LocalDate referenceDate) {
        Map<UUID, Double> subjectAverages = new HashMap<>();
        List<Object[]> avgData = marksRepository.findAveragePercentageBySubject(studentId);
        for (Object[] row : avgData) {
            subjectAverages.put((UUID) row[0], ((Number) row[1]).doubleValue());
        }

        Map<UUID, Double> subjectWeights = new HashMap<>();
        for (Subject subject : subjects) {
            double weight = calculateIndividualWeight(subject, subjectAverages, upcomingExams, referenceDate);
            subjectWeights.put(subject.getId(), weight);
            log.debug("Subject {} weight: {}", subject.getSubjectName(), weight);
        }
        return subjectWeights;
    }

    /**
     * Calculate weight for a single subject. Weaker performance and higher difficulty raise the base
     * weight; a near exam adds an urgency bonus. There is no maximum look-ahead — a distant exam just
     * produces a large day count and therefore no bonus.
     */
    private double calculateIndividualWeight(Subject subject, Map<UUID, Double> subjectAverages,
                                             List<Exam> upcomingExams, LocalDate referenceDate) {
        double avg = subjectAverages.getOrDefault(subject.getId(), 50.0);
        double diffLevel = subject.getDifficultyLevel() != null ? subject.getDifficultyLevel() : com.aistudyplanner.util.Constants.DEFAULT_SUBJECT_DIFFICULTY;
        double weight = (100 - avg) + (diffLevel * 10);

        long minDaysToExam = Long.MAX_VALUE;
        for (Exam exam : upcomingExams) {
            if (exam.getSubject() != null && exam.getSubject().getId().equals(subject.getId()) && exam.getExamDate() != null) {
                long days = ChronoUnit.DAYS.between(referenceDate, exam.getExamDate());
                if (days < minDaysToExam) minDaysToExam = days;
            }
        }

        if (minDaysToExam <= 3) {
            weight += 50;
        } else if (minDaysToExam <= 7) {
            weight += 30;
        }
        return weight;
    }

    /**
     * Deactivate all other timetables for the student
     */
    private void deactivateExistingTimetables(UUID studentId) {
        List<Timetable> existing = timetableRepository.findAllByStudentId(studentId);
        for (Timetable t : existing) {
            t.setIsActive(false);
            timetableRepository.save(t);
        }
    }

    /**
     * Create a new active timetable for the student
     */
    private Timetable createNewTimetable(Student student, LocalDate weekStartDate, int durationDays) {
        String title = String.format("Study Plan: %s to %s", 
            weekStartDate.toString(), 
            weekStartDate.plusDays(durationDays).toString());
            
        Timetable timetable = Timetable.builder()
                .student(student)
                .weekStartDate(weekStartDate)
                .title(title)
                .isAiGenerated(true)
                .isActive(true)
                .build();
        return timetableRepository.save(timetable);
    }

    /**
     * Generate all study slots across the full plan duration.
     *
     * <p>Design (matches the product spec — user settings drive <i>time</i>, materials drive
     * <i>topics</i>, performance/exams drive <i>priority</i>):</p>
     * <ul>
     *   <li><b>When</b>: start times come from the student's preferred {@link StudyTimeWindow}
     *       (no hard-coded clock time). Each day is filled from the window start with fixed-length
     *       sessions separated by a short buffer, never exceeding the window or the requested hours.</li>
     *   <li><b>How long</b>: session length is derived from the requested study {@code style}
     *       (intense/balanced/relaxed).</li>
     *   <li><b>Which subject</b>: a smooth weighted round-robin over subject weights (weaker
     *       performance, higher difficulty, nearer exams → more weight → more sessions) picks the
     *       subject of each session, while still interleaving every subject rather than starving any.</li>
     *   <li><b>What topic</b>: each subject's extracted material topics are consumed <i>in document
     *       order</i> via a per-subject cursor — real topics, progressing, not repeating. Once a
     *       subject's topics are exhausted (and on the final day) sessions become spaced revision.</li>
     * </ul>
     */
    private List<TimetableSlot> generateTimetableSlotsForDuration(
            Timetable timetable,
            List<Subject> subjects,
            Map<UUID, Double> subjectWeights,
            double availableHours,
            LocalDate startDate,
            int durationDays,
            String style,
            Map<UUID, LocalDate> examEveBySubject) {

        List<TimetableSlot> slotsToSave = new ArrayList<>();
        if (subjects.isEmpty() || durationDays <= 0) {
            return slotsToSave;
        }

        // TIME comes from the user's saved preference — never a hard-coded clock time.
        StudyTimeWindow.Schedule window = StudyTimeWindow.resolve(timetable.getStudent().getPreferredStudyTime());
        int sessionMinutes = sessionMinutesForStyle(style);
        int buffer = com.aistudyplanner.util.Constants.BUFFER_BETWEEN_SLOTS_MINUTES;

        // Daily budget = the smaller of what the user asked for and what their window physically allows,
        // so we honour both "available hours per day" and "only study inside my chosen window".
        int requestedDailyMinutes = (int) Math.round(availableHours * 60);
        int dailyMinutes = Math.min(requestedDailyMinutes, window.getWindowMinutes());
        if (dailyMinutes <= 0) {
            dailyMinutes = sessionMinutes;
        }

        // Whole sessions that fit the budget: n*session + (n-1)*buffer <= dailyMinutes.
        int sessionsPerDay = (dailyMinutes + buffer) / (sessionMinutes + buffer);
        int effectiveSessionMinutes = sessionMinutes;
        if (sessionsPerDay < 1) {
            // Window/hours smaller than one full session — still schedule one, clamped to the budget.
            sessionsPerDay = 1;
            effectiveSessionMinutes = Math.max(com.aistudyplanner.util.Constants.MIN_SLOT_DURATION_MINUTES, dailyMinutes);
        }

        // Priority-weighted, evenly-spread ordering of which subject each session belongs to.
        List<Subject> sessionOrder = buildWeightedSessionOrder(subjects, subjectWeights, sessionsPerDay * durationDays);

        Map<UUID, Integer> plannedCountBySubject = new HashMap<>();
        int countCursor = 0;
        for (int dayOffset = 0; dayOffset < durationDays; dayOffset++) {
            LocalDate currentDate = startDate.plusDays(dayOffset);
            boolean isFinalDay = (durationDays > 1 && dayOffset == durationDays - 1);
            for (int s = 0; s < sessionsPerDay && countCursor < sessionOrder.size(); s++, countCursor++) {
                Subject subj = sessionOrder.get(countCursor);
                LocalDate eve = examEveBySubject.get(subj.getId());
                if (!isFinalDay && (eve == null || !eve.equals(currentDate))) {
                    plannedCountBySubject.merge(subj.getId(), 1, Integer::sum);
                }
            }
        }

        // Pre-compute each subject's ordered topic list (materials -> student syllabus -> AI curriculum) and cursors.
        Map<UUID, List<String>> orderedTopics = new HashMap<>();
        Map<UUID, Integer> topicCursor = new HashMap<>();
        Map<UUID, Integer> revisionCursor = new HashMap<>();
        for (Subject subject : subjects) {
            int needed = Math.max(1, plannedCountBySubject.getOrDefault(subject.getId(), 1));
            orderedTopics.put(
                    subject.getId(),
                    resolveTopicsForSubject(timetable.getStudent().getId(), subject, needed, effectiveSessionMinutes)
            );
            topicCursor.put(subject.getId(), 0);
            revisionCursor.put(subject.getId(), 0);
        }

        int globalSession = 0;
        for (int dayOffset = 0; dayOffset < durationDays; dayOffset++) {
            LocalDate currentDate = startDate.plusDays(dayOffset);
            // Store Monday=0 .. Sunday=6 (matches the entity contract and the weekly grid on the client).
            int dayOfWeek = (currentDate.getDayOfWeek().getValue() + 6) % 7;
            boolean isFinalDay = (dayOffset == durationDays - 1);

            LocalTime currentTime = window.getStartTime();
            for (int s = 0; s < sessionsPerDay && globalSession < sessionOrder.size(); s++, globalSession++) {
                Subject subject = sessionOrder.get(globalSession);
                LocalDate examEve = examEveBySubject.get(subject.getId());
                String topic;
                if (examEve != null && examEve.equals(currentDate)) {
                    // The day before this subject's (interior) exam — dedicate the session to revision.
                    topic = revisionTopicForSubject(subject, orderedTopics, revisionCursor);
                } else {
                    topic = nextTopicForSubject(subject, orderedTopics, topicCursor, revisionCursor, isFinalDay);
                }

                TimetableSlot slot = TimetableSlot.builder()
                        .timetable(timetable)
                        .subject(subject)
                        .dayOfWeek(dayOfWeek)
                        .slotDate(currentDate)
                        .startTime(currentTime)
                        .endTime(currentTime.plusMinutes(effectiveSessionMinutes))
                        .topic(topic)
                        .isCompleted(false)
                        .build();
                slotsToSave.add(slot);

                currentTime = currentTime.plusMinutes(effectiveSessionMinutes + buffer);
            }
        }

        log.info("Generated {} slots across {} days ({} sessions/day, {}-min {} sessions, window {} {}-{})",
                slotsToSave.size(), durationDays, sessionsPerDay, effectiveSessionMinutes,
                style, window.name(), window.getStartTime(), window.getEndTime());
        return slotsToSave;
    }

    /** Session length in minutes for the requested study style. */
    private int sessionMinutesForStyle(String style) {
        if (style == null) return com.aistudyplanner.util.Constants.SESSION_MINUTES_BALANCED;
        switch (style.trim().toLowerCase()) {
            case "intense": return com.aistudyplanner.util.Constants.SESSION_MINUTES_INTENSE;
            case "relaxed": return com.aistudyplanner.util.Constants.SESSION_MINUTES_RELAXED;
            case "balanced":
            default:        return com.aistudyplanner.util.Constants.SESSION_MINUTES_BALANCED;
        }
    }

    /**
     * Read a subject's extracted material topics in their natural document order (chapter/topic
     * sequence preserved), formatted as "Chapter - Topic". Returns an empty list when the subject has
     * no processed material, so the caller can fall back cleanly.
     *
     * <p>Delegates to {@link MaterialTopicReader} so the initial generator and the adaptive
     * re-planner produce identical labels — adaptive planning matches candidate topics against the
     * topics on completed slots, which only works while both paths format them the same way.</p>
     */
    private List<String> getOrderedTopicsForSubject(UUID studentId, UUID subjectId) {
        return materialTopicReader.orderedTopics(studentId, subjectId);
    }

    private List<String> resolveTopicsForSubject(UUID studentId, Subject subject, int neededSessions, int sessionMinutes) {
        List<String> materialTopics = getOrderedTopicsForSubject(studentId, subject.getId());
        if (materialTopics != null && !materialTopics.isEmpty()) {
            return materialTopics;
        }

        String syllabus = subject.getSyllabus();
        if (syllabus != null && !syllabus.isBlank()) {
            List<String> parsed = parseSyllabusTopics(syllabus);
            if (!parsed.isEmpty() && parsed.size() >= neededSessions) {
                return parsed;
            }
            if (groqService != null) {
                try {
                    List<String> aiDivided = groqService.generateStructuredCurriculumTopics(
                            subject.getSubjectName(), syllabus, neededSessions, sessionMinutes);
                    if (aiDivided != null && !aiDivided.isEmpty()) {
                        return aiDivided;
                    }
                } catch (Exception ex) {
                    log.debug("AI syllabus division unavailable for {}: {}", subject.getSubjectName(), ex.getMessage());
                }
            }
            if (!parsed.isEmpty()) {
                return divideTopicsAcrossSessions(parsed, neededSessions);
            }
        }

        if (groqService != null) {
            try {
                List<String> aiCurriculum = groqService.generateStructuredCurriculumTopics(
                        subject.getSubjectName(), null, neededSessions, sessionMinutes);
                if (aiCurriculum != null && !aiCurriculum.isEmpty()) {
                    return aiCurriculum;
                }
            } catch (Exception ex) {
                log.debug("AI curriculum generation unavailable for {}: {}", subject.getSubjectName(), ex.getMessage());
            }
        }

        return buildDefaultCurriculumStages(subject.getSubjectName(), neededSessions);
    }

    public static List<String> parseSyllabusTopics(String syllabus) {
        if (syllabus == null || syllabus.isBlank()) {
            return Collections.emptyList();
        }
        String[] rawTokens = syllabus.split("[\\r\\n;,]+");
        List<String> items = new ArrayList<>();
        for (String token : rawTokens) {
            String clean = token.trim()
                    .replaceAll("^[•\\-*\\u2022]+\\s*", "")
                    .replaceAll("^\\d+[.)]\\s*", "")
                    .trim();
            if (!clean.isBlank()) {
                items.add(clean.length() > 190 ? clean.substring(0, 190) : clean);
            }
        }
        return items;
    }

    private static List<String> divideTopicsAcrossSessions(List<String> baseTopics, int neededSessions) {
        if (baseTopics.isEmpty() || neededSessions <= 0) return baseTopics;
        if (baseTopics.size() >= neededSessions) return baseTopics;
        String[] phases = {
                "Core Concepts",
                "Worked Examples & Practice",
                "Problem Solving & Deep Dive",
                "Active Recall & Drills"
        };
        List<String> expanded = new ArrayList<>(neededSessions);
        int repeats = Math.max(1, (int) Math.ceil((double) neededSessions / baseTopics.size()));
        for (String topic : baseTopics) {
            for (int r = 0; r < repeats && expanded.size() < neededSessions; r++) {
                String label = repeats == 1 ? topic : topic + " — " + phases[r % phases.length];
                expanded.add(label.length() > 190 ? label.substring(0, 190) : label);
            }
        }
        return expanded;
    }

    private static List<String> buildDefaultCurriculumStages(String subjectName, int neededSessions) {
        String name = subjectName != null && !subjectName.isBlank() ? subjectName.trim() : "Subject";
        String[] stages = {
                "Foundations & Core Concepts",
                "Key Principles & Terminology",
                "Core Problem-Solving Methods",
                "Applied Examples & Case Study",
                "Analytical & Numerical Practice",
                "Advanced Topics & Edge Cases",
                "Integrated Synthesis & Drills",
                "Exam Preparation & Timed Review"
        };
        int count = Math.max(1, neededSessions);
        List<String> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String stage = stages[i % stages.length];
            String label = name + ": " + stage + (i >= stages.length ? " (Part " + ((i / stages.length) + 1) + ")" : "");
            result.add(label.length() > 190 ? label.substring(0, 190) : label);
        }
        return result;
    }

    /**
     * Next topic label for a subject's session. Walks the ordered topic list once (in order, no
     * repeats) to progress through the material, then switches to spaced revision that cycles back
     * through the same topics. On the final day every session is explicit revision. When a subject
     * has no extracted material, falls back to a subject-specific (non-generic) session label.
     */
    private String nextTopicForSubject(Subject subject, Map<UUID, List<String>> orderedTopics,
                                       Map<UUID, Integer> topicCursor, Map<UUID, Integer> revisionCursor,
                                       boolean isFinalDay) {
        List<String> topics = orderedTopics.getOrDefault(subject.getId(), Collections.emptyList());

        if (topics.isEmpty()) {
            // No processed material for this subject — do NOT invent generic topics; use a clear,
            // subject-specific session label instead. Still honour revision before the exam: the
            // final day becomes explicit revision even when there is nothing extracted to cycle.
            if (isFinalDay) {
                return "Final revision: " + subject.getSubjectName();
            }
            int n = topicCursor.merge(subject.getId(), 1, Integer::sum);
            return subject.getSubjectName() + " — study session " + n;
        }

        int cursor = topicCursor.getOrDefault(subject.getId(), 0);
        if (cursor < topics.size()) {
            topicCursor.put(subject.getId(), cursor + 1);
            return topics.get(cursor);
        }

        // All topics covered → spaced revision, cycling through the material in order.
        int rev = revisionCursor.getOrDefault(subject.getId(), 0);
        revisionCursor.put(subject.getId(), rev + 1);
        String base = topics.get(rev % topics.size());
        String label = (isFinalDay ? "Final revision: " : "Revision: ") + base;
        return label.length() > 200 ? label.substring(0, 200) : label;
    }

    /**
     * Revision label for the day before a subject's (interior) exam — cycles through the subject's
     * material for review, or names the subject when it has no processed material. Kept consistent with
     * the "Revision: " prefix used elsewhere so downstream display/logic treats it uniformly.
     */
    private String revisionTopicForSubject(Subject subject, Map<UUID, List<String>> orderedTopics,
                                           Map<UUID, Integer> revisionCursor) {
        List<String> topics = orderedTopics.getOrDefault(subject.getId(), Collections.emptyList());
        if (topics.isEmpty()) {
            return "Revision: " + subject.getSubjectName();
        }
        int rev = revisionCursor.getOrDefault(subject.getId(), 0);
        revisionCursor.put(subject.getId(), rev + 1);
        String label = "Revision: " + topics.get(rev % topics.size());
        return label.length() > 200 ? label.substring(0, 200) : label;
    }

    /**
     * Build a flat, priority-weighted ordering of which subject each of {@code totalSessions} sessions
     * belongs to, using smooth weighted round-robin. Higher-weight subjects appear proportionally more
     * often, yet every subject with a positive weight is still interleaved throughout the plan.
     */
    private List<Subject> buildWeightedSessionOrder(List<Subject> subjects, Map<UUID, Double> subjectWeights,
                                                    int totalSessions) {
        List<Subject> order = new ArrayList<>();
        if (subjects.isEmpty() || totalSessions <= 0) return order;

        Map<UUID, Double> weights = new HashMap<>();
        double totalWeight = 0.0;
        for (Subject s : subjects) {
            double w = subjectWeights.getOrDefault(s.getId(), 1.0);
            if (w <= 0) w = 1.0;
            weights.put(s.getId(), w);
            totalWeight += w;
        }

        Map<UUID, Double> current = new HashMap<>();
        for (Subject s : subjects) current.put(s.getId(), 0.0);

        for (int i = 0; i < totalSessions; i++) {
            Subject chosen = null;
            for (Subject s : subjects) {
                double cw = current.get(s.getId()) + weights.get(s.getId());
                current.put(s.getId(), cw);
                if (chosen == null || cw > current.get(chosen.getId())) {
                    chosen = s;
                }
            }
            current.put(chosen.getId(), current.get(chosen.getId()) - totalWeight);
            order.add(chosen);
        }
        return order;
    }

    private TimetableResponse mapToTimetableResponse(Timetable timetable, List<TimetableSlot> slots, UUID studentId) {
        LocalDate today = StudyActivity.today();
        List<SlotResponse> slotResponses = slots.stream()
                .map(slot -> toSlotResponse(slot, timetable.getWeekStartDate(), studentId))
                .collect(Collectors.toList());

        int total = slotResponses.size();
        int completed = 0;
        int missed = 0;
        LocalDate maxDate = timetable.getWeekStartDate();

        for (SlotResponse s : slotResponses) {
            if (Boolean.TRUE.equals(s.getIsCompleted())) {
                completed++;
            } else if (s.getDate() != null && s.getDate().isBefore(today)) {
                missed++;
            }
            if (s.getDate() != null && (maxDate == null || s.getDate().isAfter(maxDate))) {
                maxDate = s.getDate();
            }
        }

        return TimetableResponse.builder()
                .id(timetable.getId())
                .title(timetable.getTitle())
                .weekStartDate(timetable.getWeekStartDate())
                .endDate(maxDate)
                .isAiGenerated(timetable.getIsAiGenerated())
                .isActive(timetable.getIsActive())
                .totalSessions(total)
                .completedSessions(completed)
                .missedSessions(missed)
                .slots(slotResponses)
                .createdAt(timetable.getCreatedAt())
                .build();
    }

    @Transactional(readOnly = true)
    public TimetableResponse getTimetable(UUID studentId) {
        Timetable timetable = timetableRepository.findByStudentIdAndIsActiveTrue(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("No active timetable found"));

        // Use true chronological ordering by concrete slotDate
        List<TimetableSlot> slots = timetableSlotRepository.findAllByTimetableIdOrderBySlotDate(timetable.getId());
        return mapToTimetableResponse(timetable, slots, studentId);
    }

    @Transactional(readOnly = true)
    public List<TimetableResponse> getAllTimetables(UUID studentId) {
        List<Timetable> timetables = timetableRepository.findAllByStudentIdWithSlots(studentId);
        return timetables.stream().map(t -> {
            List<TimetableSlot> sortedSlots = t.getSlots() != null
                    ? t.getSlots().stream()
                            .sorted(Comparator.comparing((TimetableSlot s) -> s.getSlotDate() != null ? s.getSlotDate() : LocalDate.MIN)
                                    .thenComparing(s -> s.getStartTime() != null ? s.getStartTime() : LocalTime.MIN))
                            .collect(Collectors.toList())
                    : Collections.emptyList();
            return mapToTimetableResponse(t, sortedSlots, studentId);
        }).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<TimetableResponse> getTimetableHistory(UUID studentId) {
        List<Timetable> timetables = timetableRepository.findAllByStudentIdWithSlots(studentId);
        return timetables.stream()
                .filter(t -> Boolean.FALSE.equals(t.getIsActive()))
                .map(t -> {
                    List<TimetableSlot> sortedSlots = t.getSlots() != null
                            ? t.getSlots().stream()
                                    .sorted(Comparator.comparing((TimetableSlot s) -> s.getSlotDate() != null ? s.getSlotDate() : LocalDate.MIN)
                                            .thenComparing(s -> s.getStartTime() != null ? s.getStartTime() : LocalTime.MIN))
                                    .collect(Collectors.toList())
                            : Collections.emptyList();
                    return mapToTimetableResponse(t, sortedSlots, studentId);
                })
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public TimetableResponse getTimetableById(UUID studentId, UUID timetableId) {
        Timetable timetable = timetableRepository.findById(timetableId)
                .orElseThrow(() -> new ResourceNotFoundException("Timetable not found"));

        if (!timetable.getStudent().getId().equals(studentId)) {
            throw new IllegalArgumentException("Timetable does not belong to student");
        }

        List<TimetableSlot> slots = timetableSlotRepository.findAllByTimetableIdOrderBySlotDate(timetable.getId());
        return mapToTimetableResponse(timetable, slots, studentId);
    }

    @Transactional
    public void archiveActiveTimetable(UUID studentId) {
        Timetable timetable = timetableRepository.findByStudentIdAndIsActiveTrue(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("No active timetable found to archive"));
        timetable.setIsActive(false);
        timetableRepository.save(timetable);
        log.info("Archived active timetable {} for student {}", timetable.getId(), studentId);
    }

    @Transactional
    public SlotResponse moveSlot(UUID studentId, UUID slotId, LocalDate day, LocalTime start) {
        Timetable plan = timetableRepository.lockActiveForMove(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Active plan not found"));
        TimetableSlot slot = plan.getSlots().stream().filter(s -> slotId.equals(s.getId())).findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Session not found in your active plan"));
        moveWithinPlan(plan, slot, day, start, java.time.LocalDateTime.now(StudyActivity.ZONE));
        return toSlotResponse(timetableSlotRepository.save(slot), plan.getWeekStartDate(), studentId);
    }

    private static LocalDate calendarDay(Timetable plan, TimetableSlot slot) {
        if (slot.getSlotDate() != null) return slot.getSlotDate();
        if (slot.getDayOfWeek() == null || plan.getWeekStartDate() == null) return null;
        return plan.getWeekStartDate().plusDays(slot.getDayOfWeek());
    }

    static void moveWithinPlan(Timetable plan, TimetableSlot slot, LocalDate day, LocalTime start,
                               java.time.LocalDateTime now) {
        if (Boolean.TRUE.equals(slot.getIsCompleted()) || slot.getStartTime() == null || slot.getEndTime() == null)
            throw new IllegalArgumentException("Only unfinished, timed sessions can be moved.");
        if (day.atTime(start).isBefore(now) || day.isAfter(now.toLocalDate().plusDays(365))
                || (plan.getWeekStartDate() != null && day.isBefore(plan.getWeekStartDate())))
            throw new IllegalArgumentException("Choose a future time within the next year.");
        long seconds = ChronoUnit.SECONDS.between(slot.getStartTime(), slot.getEndTime());
        if (seconds <= 0 || start.toSecondOfDay() + seconds >= 86400)
            throw new IllegalArgumentException("The session must finish before midnight.");
        LocalTime end = start.plusSeconds(seconds);
        for (TimetableSlot other : plan.getSlots()) {
            if (other == slot || !day.equals(calendarDay(plan, other))) continue;
            if (other.getStartTime() != null && other.getEndTime() != null
                    && start.isBefore(other.getEndTime()) && end.isAfter(other.getStartTime()))
                throw new IllegalArgumentException("Another session already uses that time.");
        }
        slot.setSlotDate(day);
        slot.setDayOfWeek(day.getDayOfWeek().getValue() - 1);
        slot.setStartTime(start);
        slot.setEndTime(end);
    }

    @Transactional
    public SlotResponse updateSlot(UUID studentId, UUID slotId, SlotRequest request) {
        TimetableSlot slot = timetableSlotRepository.findById(slotId)
                .orElseThrow(() -> new ResourceNotFoundException("Slot not found"));

        if (!slot.getTimetable().getStudent().getId().equals(studentId)) {
            throw new IllegalArgumentException("Slot does not belong to student");
        }

        if (request.getSubjectId() != null) {
            Subject subject = subjectRepository.findById(request.getSubjectId())
                    .orElseThrow(() -> new ResourceNotFoundException("Subject not found"));
            slot.setSubject(subject);
        }
        
        if (request.getDayOfWeek() != null) slot.setDayOfWeek(request.getDayOfWeek());
        if (request.getStartTime() != null) slot.setStartTime(request.getStartTime());
        if (request.getEndTime() != null) slot.setEndTime(request.getEndTime());
        if (request.getTopic() != null) slot.setTopic(request.getTopic());

        slot = timetableSlotRepository.save(slot);
        return toSlotResponse(slot, slot.getTimetable().getWeekStartDate(), studentId);
    }

    @Transactional
    public SlotResponse approveSlotCompletion(UUID studentId, UUID slotId, UUID evidenceId) {
        TimetableSlot slot = timetableSlotRepository.findById(slotId)
                .orElseThrow(() -> new ResourceNotFoundException("Slot not found"));

        if (!slot.getTimetable().getStudent().getId().equals(studentId)) {
            throw new IllegalArgumentException("Slot does not belong to student");
        }

        LocalDate slotDate = slot.getSlotDate();
        if (slotDate == null && slot.getTimetable() != null && slot.getTimetable().getWeekStartDate() != null && slot.getDayOfWeek() != null) {
            slotDate = slot.getTimetable().getWeekStartDate().plusDays(slot.getDayOfWeek());
        }

        if (slotDate != null && slotDate.isAfter(StudyActivity.today())) {
            throw new IllegalArgumentException("Cannot complete a future study session scheduled for " + slotDate);
        }

        com.aistudyplanner.model.entity.StudyEvidenceSubmission evidence = evidenceRepository.findByIdAndStudentId(evidenceId, studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Evidence submission not found"));

        if (!evidence.getTimetableSlot().getId().equals(slotId)) {
            throw new IllegalArgumentException("Evidence does not belong to this study session");
        }

        if (evidence.getVerificationStatus() != com.aistudyplanner.model.VerificationStatus.APPROVED) {
            throw new IllegalArgumentException("Cannot complete session: evidence verification status is " + evidence.getVerificationStatus());
        }

        boolean wasCompleted = Boolean.TRUE.equals(slot.getIsCompleted());
        slot.setIsCompleted(true);
        evidence.setIsUsedForCompletion(true);
        evidenceRepository.save(evidence);
        slot = timetableSlotRepository.save(slot);

        if (!wasCompleted) {
            Student student = slot.getTimetable().getStudent();
            if (StudyActivity.record(student, StudyActivity.today())) {
                studentRepository.save(student);
            }
        }

        return toSlotResponse(slot, slot.getTimetable().getWeekStartDate(), studentId);
    }

    @Transactional
    public SlotResponse markSlotComplete(UUID studentId, UUID slotId) {
        TimetableSlot slot = timetableSlotRepository.findById(slotId)
                .orElseThrow(() -> new ResourceNotFoundException("Slot not found"));

        if (!slot.getTimetable().getStudent().getId().equals(studentId)) {
            throw new IllegalArgumentException("Slot does not belong to student");
        }

        boolean wasCompleted = Boolean.TRUE.equals(slot.getIsCompleted());

        // Lock check: reject attempts to mark future slots as completed early
        LocalDate slotDate = slot.getSlotDate();
        if (slotDate == null && slot.getTimetable() != null && slot.getTimetable().getWeekStartDate() != null && slot.getDayOfWeek() != null) {
            slotDate = slot.getTimetable().getWeekStartDate().plusDays(slot.getDayOfWeek());
        }

        if (!wasCompleted && slotDate != null && slotDate.isAfter(StudyActivity.today())) {
            throw new IllegalArgumentException("Cannot complete a future study session scheduled for " + slotDate);
        }

        if (!wasCompleted && evidenceRepository != null) {
            // Require approved evidence for marking completion
            java.util.Optional<com.aistudyplanner.model.entity.StudyEvidenceSubmission> approvedEvidence = evidenceRepository
                    .findTopByTimetableSlotIdAndStudentIdOrderBySubmittedAtDesc(slotId, studentId);

            if (approvedEvidence.isEmpty() || approvedEvidence.get().getVerificationStatus() != com.aistudyplanner.model.VerificationStatus.APPROVED) {
                throw new IllegalArgumentException("Cannot complete session without approved study proof evidence. Please submit study proof first.");
            }
            approvedEvidence.get().setIsUsedForCompletion(true);
            evidenceRepository.save(approvedEvidence.get());
        }

        slot.setIsCompleted(!wasCompleted);
        slot = timetableSlotRepository.save(slot);

        // Feedback loop: update student streak and active date upon completing a study session
        if (!wasCompleted) {
            Student student = slot.getTimetable().getStudent();
            if (StudyActivity.record(student, StudyActivity.today())) {
                studentRepository.save(student);
            }
        }

        return toSlotResponse(slot, slot.getTimetable().getWeekStartDate(), studentId);
    }

    @Transactional
    public void deleteSlot(UUID studentId, UUID slotId) {
        TimetableSlot slot = timetableSlotRepository.findById(slotId)
                .orElseThrow(() -> new ResourceNotFoundException("Slot not found"));
        if (!slot.getTimetable().getStudent().getId().equals(studentId)) {
            throw new IllegalArgumentException("Slot does not belong to student");
        }
        timetableSlotRepository.delete(slot);
    }

    @Transactional
    public void deleteTimetable(UUID studentId, UUID timetableId) {
        Timetable timetable = timetableRepository.findById(timetableId)
                .orElseThrow(() -> new ResourceNotFoundException("Timetable not found"));

        if (!timetable.getStudent().getId().equals(studentId)) {
            throw new IllegalArgumentException("Timetable does not belong to student");
        }

        timetableRepository.delete(timetable);
    }

    @Transactional
    public TimetableResponse customCreateTimetable(UUID studentId, TimetableRequest request) {
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student not found"));

        List<Timetable> existing = timetableRepository.findAllByStudentId(studentId);
        for (Timetable t : existing) {
            t.setIsActive(false);
            timetableRepository.save(t);
        }

        Timetable timetable = Timetable.builder()
                .student(student)
                .weekStartDate(StudyActivity.today())  // Set to current week start for custom timetables
                .isAiGenerated(false)
                .isActive(true)
                .build();
        timetable = timetableRepository.save(timetable);

        return getTimetable(studentId);
    }

    private SlotResponse toSlotResponse(TimetableSlot slot, LocalDate weekStartDate) {
        return toSlotResponse(slot, weekStartDate, null);
    }

    private SlotResponse toSlotResponse(TimetableSlot slot, LocalDate weekStartDate, UUID explicitStudentId) {
        // Prefer the concrete persisted date (correct across multi-week/deadline plans); fall back to
        // the legacy weekStartDate + dayOfWeek derivation for rows created before slot_date existed.
        LocalDate slotDate = slot.getSlotDate();
        if (slotDate == null && weekStartDate != null && slot.getDayOfWeek() != null) {
            slotDate = weekStartDate.plusDays(slot.getDayOfWeek());
        }
        
        LocalDate today = StudyActivity.today();
        String status = "pending";
        if (Boolean.TRUE.equals(slot.getIsCompleted())) {
            status = "completed";
        } else if (slotDate != null && slotDate.isBefore(today)) {
            status = "missed";
        }

        Integer durationMinutes = null;
        if (slot.getStartTime() != null && slot.getEndTime() != null) {
            durationMinutes = (int) ChronoUnit.MINUTES.between(slot.getStartTime(), slot.getEndTime());
        }

        String notes = slot.getNotes();
        boolean isCatchUp = false;
        LocalDate missedDate = null;
        if (notes != null) {
            String lowerNotes = notes.toLowerCase();
            if (lowerNotes.contains("rescheduled from") || lowerNotes.contains("missed session caught up") || lowerNotes.contains("catch-up")) {
                isCatchUp = true;
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{4}-\\d{2}-\\d{2})").matcher(notes);
                if (m.find()) {
                    try {
                        missedDate = LocalDate.parse(m.group(1));
                    } catch (Exception ignored) {}
                }
            }
        }

        // Topic metadata from MaterialTopicReader
        UUID studentId = explicitStudentId;
        if (studentId == null) {
            try {
                if (slot.getTimetable() != null && slot.getTimetable().getStudent() != null) {
                    studentId = slot.getTimetable().getStudent().getId();
                } else if (slot.getSubject() != null && slot.getSubject().getStudent() != null) {
                    studentId = slot.getSubject().getStudent().getId();
                }
            } catch (Exception ignored) {}
        }
        UUID subjectId = slot.getSubject() != null ? slot.getSubject().getId() : null;
        String subjectName = slot.getSubject() != null ? slot.getSubject().getSubjectName() : null;
        MaterialTopicReader.TopicDetail topicDetail = materialTopicReader != null
                ? materialTopicReader.resolveTopicDetail(studentId, subjectId, slot.getTopic(), subjectName)
                : null;
        if (topicDetail == null) {
            topicDetail = MaterialTopicReader.TopicDetail.builder()
                    .whatToStudy(Collections.emptyList())
                    .build();
        }

        // Find nearest upcoming exam for this subject if available
        LocalDate examDeadline = null;
        String examName = null;
        Long daysUntilExam = null;
        if (studentId != null && subjectId != null) {
            List<Exam> exams = examRepository.findUpcomingExams(studentId, today);
            if (exams != null) {
                for (Exam exam : exams) {
                    if (exam.getSubject() != null && exam.getSubject().getId().equals(subjectId) && exam.getExamDate() != null) {
                        examDeadline = exam.getExamDate();
                        examName = exam.getExamName();
                        daysUntilExam = slotDate != null
                                ? ChronoUnit.DAYS.between(slotDate, examDeadline)
                                : ChronoUnit.DAYS.between(today, examDeadline);
                        break;
                    }
                }
            }
        }

        // Reason for selection
        String selectionReason;
        if (isCatchUp) {
            selectionReason = "🔴 Overdue Catch-up: Missed session from " + (missedDate != null ? missedDate : "previous date")
                    + " carried forward to stay on schedule before exams.";
        } else if (slot.getTopic() != null && slot.getTopic().startsWith("Final revision:")) {
            selectionReason = "Final dedicated revision on the eve of your " + (examName != null ? examName : "upcoming") + " exam.";
        } else if (slot.getTopic() != null && slot.getTopic().startsWith("Revision:")) {
            selectionReason = "Spaced repetition revision to reinforce core concepts before the exam.";
        } else if (slot.getTopic() != null && slot.getTopic().startsWith("Practice:")) {
            selectionReason = "Active problem-solving and applied exercises to build speed and accuracy.";
        } else if (slot.getTopic() != null && slot.getTopic().startsWith("Weak-area drill:")) {
            selectionReason = "Targeted drill session focused on strengthening lower-scoring topics.";
        } else if (daysUntilExam != null && daysUntilExam <= 7) {
            selectionReason = "High-priority preparation: upcoming " + (examName != null ? examName : "exam") + " in " + daysUntilExam + " day(s).";
        } else if (topicDetail.getMaterialTitle() != null) {
            selectionReason = "Progressive curriculum sequence from uploaded material: " + topicDetail.getMaterialTitle();
        } else {
            selectionReason = "Standard syllabus allocation based on subject difficulty and available study hours.";
        }

        Boolean hasEvidence = false;
        String evidenceStatus = null;
        Integer evidenceScore = null;
        UUID evidenceId = null;

        if (studentId != null && slot.getId() != null && evidenceRepository != null) {
            java.util.Optional<com.aistudyplanner.model.entity.StudyEvidenceSubmission> latestEvidence = evidenceRepository
                    .findTopByTimetableSlotIdAndStudentIdOrderBySubmittedAtDesc(slot.getId(), studentId);
            if (latestEvidence.isPresent()) {
                com.aistudyplanner.model.entity.StudyEvidenceSubmission ev = latestEvidence.get();
                hasEvidence = true;
                evidenceStatus = ev.getVerificationStatus() != null ? ev.getVerificationStatus().name() : null;
                evidenceScore = ev.getScore();
                evidenceId = ev.getId();
            }
        }

        return SlotResponse.builder()
                .id(slot.getId())
                .subject(StudentMapper.toSubjectResponse(slot.getSubject()))
                .dayOfWeek(slot.getDayOfWeek())
                .date(slotDate)
                .startTime(slot.getStartTime())
                .endTime(slot.getEndTime())
                .durationMinutes(durationMinutes)
                .topic(slot.getTopic())
                .chapter(topicDetail.getChapter())
                .materialTitle(topicDetail.getMaterialTitle())
                .materialId(topicDetail.getMaterialId())
                .whatToStudy(topicDetail.getWhatToStudy())
                .selectionReason(selectionReason)
                .examDeadline(examDeadline)
                .examName(examName)
                .daysUntilExam(daysUntilExam)
                .difficulty(topicDetail.getDifficulty())
                .difficultyScore(topicDetail.getDifficultyScore())
                .isCompleted(slot.getIsCompleted())
                .status(status)
                .isCatchUp(isCatchUp)
                .missedDate(missedDate)
                .notes(slot.getNotes())
                .hasEvidence(hasEvidence)
                .evidenceStatus(evidenceStatus)
                .evidenceScore(evidenceScore)
                .evidenceId(evidenceId)
                .sourcePage(topicDetail.getSourcePage())
                .phase(topicDetail.getPhase())
                .build();
    }
}
