package com.aistudyplanner.service;

import com.aistudyplanner.model.dto.response.StudyRecommendationsResponse;
import com.aistudyplanner.model.dto.response.StudyRecommendationsResponse.FocusTopicDto;
import com.aistudyplanner.model.dto.response.StudyRecommendationsResponse.MaterialQuizSuggestionDto;
import com.aistudyplanner.model.dto.response.StudyRecommendationsResponse.StudyActionDto;
import com.aistudyplanner.model.dto.response.VideoRecommendationDto;
import com.aistudyplanner.model.entity.Exam;
import com.aistudyplanner.model.entity.Material;
import com.aistudyplanner.model.entity.MaterialQuiz;
import com.aistudyplanner.model.entity.Subject;
import com.aistudyplanner.repository.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Generates unified, personalized Study Recommendations combining:
 *  - Weak/urgent focus topics from exams, marks, and subjects
 *  - Real YouTube lecture recommendations via {@link YouTubeRecommendationService}
 *  - Interactive Material Quiz suggestions for uploaded notes
 *  - Actionable next steps across Timetable, AI Tutor, and Study Rooms
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class StudyRecommendationService {

    private final SubjectRepository subjectRepository;
    private final ExamRepository examRepository;
    private final MarksRepository marksRepository;
    private final MaterialRepository materialRepository;
    private final MaterialQuizRepository materialQuizRepository;
    private final YouTubeRecommendationService youTubeRecommendationService;
    private final ObjectMapper objectMapper;

    @Transactional(readOnly = true)
    public StudyRecommendationsResponse getStudyRecommendations(UUID studentId) {
        List<Subject> subjects = subjectRepository.findAllByStudentId(studentId);
        List<Exam> upcomingExams = examRepository.findUpcomingExams(studentId, LocalDate.now());
        List<Material> materials = materialRepository.findAllByStudentIdOrderByCreatedAtDesc(studentId);
        List<MaterialQuiz> quizzes = materialQuizRepository.findAllByStudentIdOrderByCreatedAtDesc(studentId);

        Map<UUID, Double> avgBySubject = loadAverageMarksBySubject(studentId);
        Map<UUID, MaterialQuiz> latestQuizByMaterial = new HashMap<>();
        for (MaterialQuiz q : quizzes) {
            if (q.getMaterial() != null) {
                latestQuizByMaterial.putIfAbsent(q.getMaterial().getId(), q);
            }
        }

        List<FocusTopicDto> focusTopics = buildFocusTopics(subjects, upcomingExams, avgBySubject, materials);
        List<VideoRecommendationDto> youtubeRecs = buildYouTubeRecommendations(focusTopics);
        List<MaterialQuizSuggestionDto> quizRecs = buildMaterialQuizSuggestions(materials, latestQuizByMaterial);
        List<StudyActionDto> actions = buildSmartActions(focusTopics, quizRecs);

        return StudyRecommendationsResponse.builder()
                .focusTopics(focusTopics)
                .youtubeRecommendations(youtubeRecs)
                .materialQuizRecommendations(quizRecs)
                .smartStudyActions(actions)
                .build();
    }

    @Transactional(readOnly = true)
    public List<VideoRecommendationDto> searchVideosForTopic(UUID studentId, String query, UUID subjectId) {
        String subjectName = null;
        if (subjectId != null) {
            subjectName = subjectRepository.findById(subjectId)
                    .filter(s -> s.getStudent() != null && s.getStudent().getId().equals(studentId))
                    .map(Subject::getSubjectName)
                    .orElse(null);
        }
        String effectiveQuery = youTubeRecommendationService.extractSearchQuery(query, subjectName);
        return youTubeRecommendationService.searchVideos(
                effectiveQuery,
                subjectName,
                query,
                subjectName != null ? "Curated for " + subjectName : "Direct topic search",
                6
        );
    }

    private Map<UUID, Double> loadAverageMarksBySubject(UUID studentId) {
        Map<UUID, Double> map = new HashMap<>();
        try {
            List<Object[]> rows = marksRepository.findAveragePercentageBySubject(studentId);
            if (rows != null) {
                for (Object[] row : rows) {
                    if (row.length >= 2 && row[0] instanceof UUID id && row[1] instanceof Number num) {
                        map.put(id, num.doubleValue());
                    }
                }
            }
        } catch (Exception e) {
            log.debug("Could not load average marks for student {}: {}", studentId, e.getMessage());
        }
        return map;
    }

    private List<FocusTopicDto> buildFocusTopics(
            List<Subject> subjects,
            List<Exam> upcomingExams,
            Map<UUID, Double> avgBySubject,
            List<Material> materials) {
        List<FocusTopicDto> topics = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        // 1. Upcoming exams take highest priority
        if (upcomingExams != null) {
            upcomingExams.stream()
                    .sorted(Comparator.comparing(Exam::getExamDate))
                    .limit(3)
                    .forEach(exam -> {
                        String subName = exam.getSubject() != null ? exam.getSubject().getSubjectName() : exam.getExamName();
                        String topicLabel = extractFirstSyllabusTopic(exam.getSyllabusCovered(), subName);
                        long daysLeft = ChronoUnit.DAYS.between(LocalDate.now(), exam.getExamDate());
                        String urgency = daysLeft <= 7 ? "HIGH" : daysLeft <= 14 ? "MEDIUM" : "NORMAL";
                        String reason = daysLeft == 0 ? "Exam is today"
                                : daysLeft == 1 ? "Exam tomorrow"
                                : "Exam in " + daysLeft + " days";
                        String key = (subName + "|" + topicLabel).toLowerCase(Locale.ROOT);
                        if (seen.add(key)) {
                            topics.add(FocusTopicDto.builder()
                                    .subjectId(exam.getSubject() != null ? exam.getSubject().getId() : null)
                                    .subjectName(subName)
                                    .topic(topicLabel)
                                    .reason(reason)
                                    .urgency(urgency)
                                    .searchQuery(topicLabel + " " + subName + " lecture")
                                    .build());
                        }
                    });
        }

        // 2. Weak subjects (<70% average or high difficulty)
        if (subjects != null) {
            subjects.stream()
                    .sorted((a, b) -> {
                        double avgA = avgBySubject.getOrDefault(a.getId(), 75.0);
                        double avgB = avgBySubject.getOrDefault(b.getId(), 75.0);
                        return Double.compare(avgA, avgB);
                    })
                    .limit(3)
                    .forEach(sub -> {
                        Double avg = avgBySubject.get(sub.getId());
                        String key = (sub.getSubjectName() + "|" + sub.getSubjectName()).toLowerCase(Locale.ROOT);
                        if (seen.add(key) && topics.size() < 5) {
                            String reason = avg != null
                                    ? String.format("Current avg %.0f%%", avg)
                                    : "Difficulty " + (sub.getDifficultyLevel() != null ? sub.getDifficultyLevel() : 3) + "/5";
                            String urgency = (avg != null && avg < 60.0) ? "HIGH" : "MEDIUM";
                            topics.add(FocusTopicDto.builder()
                                    .subjectId(sub.getId())
                                    .subjectName(sub.getSubjectName())
                                    .topic(sub.getSubjectName() + " core concepts")
                                    .reason(reason)
                                    .urgency(urgency)
                                    .searchQuery(sub.getSubjectName() + " full tutorial lecture")
                                    .build());
                        }
                    });
        }

        // 3. Recent uploaded material topic
        if (materials != null && topics.size() < 5) {
            for (Material m : materials) {
                if (topics.size() >= 5) break;
                String topic = firstMaterialTopic(m);
                if (topic != null && seen.add(topic.toLowerCase(Locale.ROOT))) {
                    String subName = m.getSubject() != null ? m.getSubject().getSubjectName() : "Study Notes";
                    topics.add(FocusTopicDto.builder()
                            .subjectId(m.getSubject() != null ? m.getSubject().getId() : null)
                            .subjectName(subName)
                            .topic(topic)
                            .reason("From your uploaded material")
                            .urgency("NORMAL")
                            .searchQuery(topic + " " + subName + " explained")
                            .build());
                }
            }
        }

        // 4. Default inspiring focus topic if fresh account
        if (topics.isEmpty()) {
            topics.add(FocusTopicDto.builder()
                    .subjectName("Study Foundations")
                    .topic("Active Recall & Spaced Repetition")
                    .reason("Recommended study technique")
                    .urgency("NORMAL")
                    .searchQuery("active recall spaced repetition study method")
                    .build());
        }

        return topics;
    }

    private List<VideoRecommendationDto> buildYouTubeRecommendations(List<FocusTopicDto> focusTopics) {
        List<VideoRecommendationDto> all = new ArrayList<>();
        Set<String> seenVideoIds = new HashSet<>();
        int maxTopicsToQuery = Math.min(3, focusTopics.size());
        for (int i = 0; i < maxTopicsToQuery; i++) {
            FocusTopicDto ft = focusTopics.get(i);
            List<VideoRecommendationDto> vids = youTubeRecommendationService.searchVideos(
                    ft.getSearchQuery(),
                    ft.getSubjectName(),
                    ft.getTopic(),
                    ft.getReason(),
                    2
            );
            for (VideoRecommendationDto v : vids) {
                String dedupKey = v.getVideoId() != null ? v.getVideoId() : v.getWatchUrl();
                if (seenVideoIds.add(dedupKey)) {
                    all.add(v);
                }
            }
        }
        return all;
    }

    private List<MaterialQuizSuggestionDto> buildMaterialQuizSuggestions(
            List<Material> materials,
            Map<UUID, MaterialQuiz> latestQuizByMaterial) {
        if (materials == null || materials.isEmpty()) {
            return Collections.emptyList();
        }
        return materials.stream()
                .limit(6)
                .map(m -> {
                    MaterialQuiz quiz = latestQuizByMaterial.get(m.getId());
                    String subName = m.getSubject() != null
                            ? m.getSubject().getSubjectName()
                            : m.getAiCategorizedSubject();
                    String title = m.getTitle() != null && !m.getTitle().isBlank() ? m.getTitle() : m.getFileName();
                    return MaterialQuizSuggestionDto.builder()
                            .materialId(m.getId())
                            .materialTitle(title)
                            .subjectName(subName != null ? subName : "General")
                            .topicHint(firstMaterialTopic(m))
                            .hasQuiz(quiz != null)
                            .lastScore(quiz != null ? quiz.getLastScore() : null)
                            .totalQuestions(quiz != null ? quiz.getTotalQuestions() : 5)
                            .processingStatus(m.getProcessingStatus() != null ? m.getProcessingStatus().name() : "COMPLETED")
                            .build();
                })
                .toList();
    }

    private List<StudyActionDto> buildSmartActions(
            List<FocusTopicDto> focusTopics,
            List<MaterialQuizSuggestionDto> quizRecs) {
        List<StudyActionDto> actions = new ArrayList<>();
        if (!quizRecs.isEmpty()) {
            MaterialQuizSuggestionDto top = quizRecs.stream()
                    .filter(q -> q.getLastScore() == null || q.getLastScore() < 80)
                    .findFirst()
                    .orElse(quizRecs.get(0));
            actions.add(StudyActionDto.builder()
                    .id("action-quiz-" + top.getMaterialId())
                    .title(top.isHasQuiz() ? "Retake Interactive Quiz" : "Create Quiz from Notes")
                    .description("Test recall on \"" + top.getMaterialTitle() + "\" before moving on.")
                    .actionType("QUIZ")
                    .targetRoute("/materials?quizMaterialId=" + top.getMaterialId())
                    .badge(top.getLastScore() != null ? "Last Score: " + top.getLastScore() + "%" : "Quick 5Q Quiz")
                    .query(top.getMaterialId().toString())
                    .build());
        } else {
            actions.add(StudyActionDto.builder()
                    .id("action-upload-material")
                    .title("Upload Notes for Auto-Quiz")
                    .description("Upload a PDF or study sheet and automatically generate an interactive quiz.")
                    .actionType("QUIZ")
                    .targetRoute("/materials")
                    .badge("New Feature")
                    .build());
        }

        if (!focusTopics.isEmpty()) {
            FocusTopicDto topFocus = focusTopics.get(0);
            actions.add(StudyActionDto.builder()
                    .id("action-tutor-focus")
                    .title("Ask AI Tutor + Get YouTube Picks")
                    .description("Deep-dive into " + topFocus.getTopic() + " (" + topFocus.getReason() + ").")
                    .actionType("AI_TUTOR")
                    .targetRoute("/chat?prompt=" + java.net.URLEncoder.encode(
                            "Explain " + topFocus.getTopic() + " and recommend YouTube videos",
                            java.nio.charset.StandardCharsets.UTF_8))
                    .badge(topFocus.getUrgency() + " PRIORITY")
                    .query(topFocus.getTopic())
                    .build());
        }

        actions.add(StudyActionDto.builder()
                .id("action-timetable-sync")
                .title("Regenerate Balanced Study Plan")
                .description("Rebalance upcoming study blocks around exam deadlines and weak marks.")
                .actionType("TIMETABLE")
                .targetRoute("/timetable/generate")
                .badge("Adaptive AI")
                .build());
        return actions;
    }

    private String extractFirstSyllabusTopic(String syllabus, String fallback) {
        if (syllabus == null || syllabus.isBlank()) return fallback;
        String first = syllabus.split("[,;\\n]")[0].trim();
        if (first.length() > 60) first = first.substring(0, 60).trim();
        return first.isEmpty() ? fallback : first;
    }

    private String firstMaterialTopic(Material m) {
        if (m.getExtractedTopics() == null || m.getExtractedTopics().isBlank()) return null;
        try {
            JsonNode arr = objectMapper.readTree(m.getExtractedTopics());
            if (arr.isArray() && !arr.isEmpty()) {
                JsonNode first = arr.get(0);
                if (first.has("name")) return first.get("name").asText();
                if (first.isTextual()) return first.asText();
            }
        } catch (Exception ignored) {
            // ignore malformed json
        }
        return null;
    }
}
