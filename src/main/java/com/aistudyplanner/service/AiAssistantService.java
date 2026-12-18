package com.aistudyplanner.service;

import com.aistudyplanner.model.dto.request.ChatRequest;
import com.aistudyplanner.model.dto.response.AiChatResponse;
import com.aistudyplanner.model.dto.response.ChatMessageResponse;
import com.aistudyplanner.model.dto.response.VideoRecommendationDto;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.aistudyplanner.model.entity.ChatHistory;
import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.repository.ChatHistoryRepository;
import com.aistudyplanner.repository.StudentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import com.aistudyplanner.exception.ResourceNotFoundException;
import com.aistudyplanner.model.StudyTimeWindow;
import com.aistudyplanner.repository.SlotRevisionRepository;
import com.aistudyplanner.repository.StudyEvidenceSubmissionRepository;

@Service
@RequiredArgsConstructor
public class AiAssistantService {

    private final ChatHistoryRepository chatHistoryRepository;
    private final GroqService groqService;
    private final StudentRepository studentRepository;
    private final com.aistudyplanner.repository.MaterialRepository materialRepository;
    private final com.aistudyplanner.repository.SubjectRepository subjectRepository;
    private final com.aistudyplanner.repository.ExamRepository examRepository;
    private final com.aistudyplanner.repository.MarksRepository marksRepository;
    private final com.aistudyplanner.repository.TimetableRepository timetableRepository;
    private final com.aistudyplanner.repository.TimetableSlotRepository timetableSlotRepository;
    private final com.aistudyplanner.service.MaterialTopicReader materialTopicReader;

    private final com.aistudyplanner.service.nlp.DocumentIntelligenceService documents;

    @Autowired(required = false)
    private PerformanceService performanceService;

    @Autowired(required = false)
    private StudyEvidenceSubmissionRepository evidenceRepository;

    @Autowired(required = false)
    private SlotRevisionRepository slotRevisionRepository;

    @Autowired(required = false)
    private YouTubeRecommendationService youTubeRecommendationService;

    @Autowired(required = false)
    private ObjectMapper objectMapper;

    @Transactional
    public AiChatResponse chat(UUID studentId, ChatRequest request) {
        return chat(studentId, request, null);
    }

    @Transactional
    public AiChatResponse chat(UUID studentId, ChatRequest request, java.util.function.Consumer<String> tokens) {
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student not found with ID: " + studentId));

        // Auto-generate sessionId if not provided
        String sessionId = request.getSessionId();
        if (sessionId == null || sessionId.isBlank()) {
            sessionId = generateNewSessionId();
        }

        // Query first so the current question isn't replayed as its own history.
        List<ChatHistory> history = new java.util.ArrayList<>(
                chatHistoryRepository.findTop10ByStudentIdAndSessionIdOrderByCreatedAtDesc(studentId, sessionId));
        java.util.Collections.reverse(history);
        TutorNotes notes = null;
        if (request.getMaterialId() != null) {
            var material = materialRepository.findByIdAndStudentId(request.getMaterialId(), studentId)
                    .orElseThrow(() -> new ResourceNotFoundException("Attachment unavailable. Select the file again."));
            notes = TutorNotes.read(material, request.getMessage(), documents);
        }

        ChatHistory userMessage = ChatHistory.builder()
                .student(student)
                .sessionId(sessionId)
                .role("user")
                .message(request.getMessage())
                .build();
        chatHistoryRepository.save(userMessage);

        String assistantReply;
        if (notes != null && notes.problem() != null) {
            assistantReply = notes.problem();
        } else if (notes == null && request.getMessage().matches(
                "(?is).*\\b(?:attached|uploaded|these|my|this)\\s+(?:study\\s+)?(?:notes|pdf|document|attachment|file|image|material)\\b.*")) {
            assistantReply = "Please attach the notes or paste the question here so I can use the right source.";
        } else {
            String context = buildStudentAcademicContext(student, request);
            if (Boolean.TRUE.equals(request.getVoiceMode())) {
                context += "\nVOICE & HANDS-FREE MODE\nRespond with a clear, concise 3-5 sentence spoken explanation suitable for audio playback while commuting. Avoid heavy markdown tables or raw symbol clutter.\n";
            }
            if (notes != null) {
                context += "\nATTACHED SOURCE\n" + notes.source();
                if (notes.jpeg() != null) {
                    assistantReply = groqService.chatWithImage(request.getMessage(), history, context, notes.jpeg());
                } else {
                    assistantReply = tokens == null ? groqService.chat(request.getMessage(), history, context)
                            : groqService.chat(request.getMessage(), history, context, tokens);
                }
                assistantReply = "**Attachment · " + notes.scope() + "**\n\n" + assistantReply;
            } else {
                assistantReply = tokens == null ? groqService.chat(request.getMessage(), history, context)
                        : groqService.chat(request.getMessage(), history, context, tokens);
            }
        }

        List<VideoRecommendationDto> recommendedVideos = resolveRecommendedVideos(request);
        String videosJson = serializeVideos(recommendedVideos);

        ChatHistory assistantMessage = ChatHistory.builder()
                .student(student)
                .sessionId(sessionId)
                .role("assistant")
                .message(assistantReply)
                .recommendedVideos(videosJson)
                .build();
        chatHistoryRepository.save(assistantMessage);

        return AiChatResponse.builder()
                .sessionId(sessionId)
                .reply(assistantReply)
                .timestamp(assistantMessage.getCreatedAt())
                .recommendedVideos(recommendedVideos)
                .build();
    }

    private List<VideoRecommendationDto> resolveRecommendedVideos(ChatRequest request) {
        if (youTubeRecommendationService == null || request == null) {
            return java.util.Collections.emptyList();
        }
        try {
            if (!youTubeRecommendationService.shouldRecommendVideos(request.getMessage(), request.getIncludeVideos())) {
                return java.util.Collections.emptyList();
            }
            String subjectHint = null;
            if (request.getSubjectId() != null && subjectRepository != null) {
                subjectHint = subjectRepository.findById(request.getSubjectId())
                        .map(com.aistudyplanner.model.entity.Subject::getSubjectName)
                        .orElse(null);
            }
            String query = youTubeRecommendationService.extractSearchQuery(request.getMessage(), subjectHint);
            return youTubeRecommendationService.searchVideos(
                    query,
                    subjectHint,
                    query,
                    "Recommended from your AI Tutor conversation",
                    3
            );
        } catch (Exception e) {
            return java.util.Collections.emptyList();
        }
    }

    private String serializeVideos(List<VideoRecommendationDto> videos) {
        if (videos == null || videos.isEmpty()) return null;
        try {
            ObjectMapper mapper = objectMapper != null ? objectMapper : new ObjectMapper();
            return mapper.writeValueAsString(videos);
        } catch (Exception e) {
            return null;
        }
    }

    private List<VideoRecommendationDto> deserializeVideos(String json) {
        if (json == null || json.isBlank()) return java.util.Collections.emptyList();
        try {
            ObjectMapper mapper = objectMapper != null ? objectMapper : new ObjectMapper();
            return mapper.readValue(json, new TypeReference<List<VideoRecommendationDto>>() {});
        } catch (Exception e) {
            return java.util.Collections.emptyList();
        }
    }

    private String buildStudentAcademicContext(Student student, ChatRequest request) {
        StringBuilder sb = new StringBuilder();
        if (request == null || request.getMaterialId() == null) {
            sb.append("--- STUDENT ACADEMIC PROFILE & LIVE ECOSYSTEM ---\n");
            sb.append("Student Name: ").append(student.getFullName() != null ? student.getFullName() : "Student").append("\n");
            if (student.getCollegeName() != null) {
                sb.append("College: ").append(student.getCollegeName()).append("\n");
            }
            if (student.getDepartment() != null) {
                sb.append("Department: ").append(student.getDepartment());
                if (student.getSemester() != null) {
                    sb.append(" (Semester ").append(student.getSemester()).append(")");
                }
                sb.append("\n");
            }
        }
        double availHours = student.getAvailableHoursPerDay() != null
                ? student.getAvailableHoursPerDay().doubleValue()
                : 4.0;
        StudyTimeWindow.Schedule prefWindow = StudyTimeWindow.resolve(student.getPreferredStudyTime());
        sb.append("Daily Study Target: ").append(availHours).append(" hours/day\n");
        sb.append("Preferred Study Window: ").append(prefWindow.name())
          .append(" (starts ").append(prefWindow.getStartTime())
          .append(", ").append(prefWindow.getLabel()).append(")\n");
        sb.append("Current Study Streak: ").append(student.getStudyStreak() != null ? student.getStudyStreak() : 0).append(" days\n");

        if (request != null && (request.getCurrentScreen() != null || request.getSlotId() != null
                || request.getSubjectId() != null || request.getExamId() != null)) {
            sb.append("Active Navigation Context:");
            if (request.getCurrentScreen() != null) sb.append(" screen=").append(request.getCurrentScreen());
            if (request.getSubjectId() != null) sb.append(" subjectId=").append(request.getSubjectId());
            if (request.getExamId() != null) sb.append(" examId=").append(request.getExamId());
            if (request.getSlotId() != null) sb.append(" slotId=").append(request.getSlotId());
            sb.append("\n");
        }

        // Do not expose unrelated files, marks or a semester syllabus to an attachment question.
        if (request != null && request.getMaterialId() != null) return sb.toString();

        // Academic Readiness Summary
        try {
            if (performanceService != null) {
                var readiness = performanceService.getAcademicReadiness(student.getId());
                if (readiness != null) {
                    sb.append(String.format(
                            "Academic Readiness Index: %.0f%% (Performance: %.1f%%, Exam Prep: %.1f%%, Consistency: %.1f%%, Coverage: %.1f%%; Primary Focus: %s)\n",
                            readiness.getOverallReadiness(),
                            readiness.getSubjectPerformanceScore(),
                            readiness.getExamPreparationScore(),
                            readiness.getStudyConsistencyScore(),
                            readiness.getMaterialCoverageScore(),
                            readiness.getPrimaryFocusSubject()));
                }
            }
        } catch (Exception e) {
            // graceful fallback
        }

        // Subjects & Marks
        try {
            List<com.aistudyplanner.model.entity.Subject> subjects = subjectRepository.findAllByStudentId(student.getId());
            if (subjects != null && !subjects.isEmpty()) {
                sb.append("Enrolled Subjects & Current Performance:\n");
                List<Object[]> avgMarks = marksRepository.findAveragePercentageBySubject(student.getId());
                java.util.Map<UUID, Double> avgMap = new java.util.HashMap<>();
                if (avgMarks != null) {
                    for (Object[] row : avgMarks) {
                        if (row.length >= 2 && row[0] instanceof UUID && row[1] instanceof Number) {
                            avgMap.put((UUID) row[0], ((Number) row[1]).doubleValue());
                        }
                    }
                }

                for (var sub : subjects) {
                    Double avg = avgMap.get(sub.getId());
                    sb.append("- ").append(sub.getSubjectName())
                      .append(" (Difficulty: ").append(sub.getDifficultyLevel() != null ? sub.getDifficultyLevel() : 3).append("/5)");
                    if (avg != null) {
                        sb.append(": Average ").append(String.format("%.1f", avg)).append("%");
                        if (avg < 60.0) {
                            sb.append(" [WEAK AREA - High Priority]");
                        } else if (avg >= 75.0) {
                            sb.append(" [Strong Area]");
                        }
                    } else {
                        sb.append(": No marks recorded yet");
                    }
                    sb.append("\n");
                }
            }
        } catch (Exception e) {
            // graceful fallback
        }

        // Upcoming Exams
        try {
            List<com.aistudyplanner.model.entity.Exam> upcomingExams = examRepository.findUpcomingExams(student.getId(), java.time.LocalDate.now());
            if (upcomingExams != null && !upcomingExams.isEmpty()) {
                sb.append("Upcoming Exams:\n");
                for (var ex : upcomingExams) {
                    long daysLeft = java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.now(), ex.getExamDate());
                    sb.append("- ").append(ex.getExamName() != null ? ex.getExamName() : "Exam")
                      .append(" (").append(ex.getSubject() != null ? ex.getSubject().getSubjectName() : "Subject").append(")")
                      .append(": on ").append(ex.getExamDate()).append(" (in ").append(daysLeft).append(" days)");
                    if (ex.getSyllabusCovered() != null && !ex.getSyllabusCovered().isBlank()) {
                        sb.append(" - Syllabus: ").append(ex.getSyllabusCovered());
                    }
                    sb.append("\n");
                }
            }
        } catch (Exception e) {
            // graceful fallback
        }

        // Uploaded Study Materials & Syllabus Knowledge Base (newest first)
        try {
            List<com.aistudyplanner.model.entity.Material> materials =
                    materialRepository.findAllByStudentIdOrderByCreatedAtDesc(student.getId());
            if (materials == null || materials.isEmpty()) {
                materials = materialRepository.findAllByStudentId(student.getId());
            }
            if (materials != null && !materials.isEmpty()) {
                sb.append("Uploaded Study Materials & Knowledge Base (").append(materials.size()).append(" total):\n");
                for (var mat : materials.stream().limit(8).toList()) {
                    sb.append("- ").append(mat.getTitle() != null ? mat.getTitle() : mat.getFileName());
                    if (mat.getSubject() != null) {
                        sb.append(" (Subject: ").append(mat.getSubject().getSubjectName()).append(")");
                    }
                    if (mat.getProcessingStatus() != null) {
                        sb.append(" [Status: ").append(mat.getProcessingStatus()).append("]");
                    }
                    if (mat.getOverallDifficulty() != null) {
                        sb.append(" [Difficulty: ").append(mat.getOverallDifficulty());
                        if (mat.getDifficultyScore() != null) sb.append(" ").append(mat.getDifficultyScore()).append("/100");
                        sb.append("]");
                    }
                    if (mat.getExtractedChapters() != null && !mat.getExtractedChapters().isBlank() && !mat.getExtractedChapters().equals("[]")) {
                        String ch = mat.getExtractedChapters();
                        sb.append(" | Chapters: ").append(ch.length() > 160 ? ch.substring(0, 157) + "..." : ch);
                    }
                    if (mat.getExtractedTopics() != null && !mat.getExtractedTopics().isBlank() && !mat.getExtractedTopics().equals("[]")) {
                        String topics = mat.getExtractedTopics();
                        sb.append(" | Topics: ").append(topics.length() > 220 ? topics.substring(0, 217) + "..." : topics);
                    }
                    if (mat.getAiSummary() != null && !mat.getAiSummary().isBlank()) {
                        String sum = mat.getAiSummary().replace("\n", " ");
                        sb.append(" | Summary: ").append(sum.length() > 160 ? sum.substring(0, 157) + "..." : sum);
                    }
                    sb.append("\n");
                }
            }
        } catch (Exception e) {
            // graceful fallback
        }

        // Complete Timetable Context (Today, Missed Catch-Up, Next Upcoming Days)
        try {
            if (timetableRepository != null && timetableSlotRepository != null) {
                var today = java.time.LocalDate.now();
                var now = java.time.LocalTime.now();

                var missed = timetableSlotRepository.findMissedSlots(student.getId(), today);
                if (missed != null && !missed.isEmpty()) {
                    sb.append("Overdue Missed Sessions Needing Catch-Up (").append(missed.size()).append("):\n");
                    for (var ms : missed.stream().limit(6).toList()) {
                        String subName = ms.getSubject() != null ? ms.getSubject().getSubjectName() : "General";
                        sb.append("- ").append(ms.getSlotDate()).append(" | ").append(subName)
                          .append(": ").append(ms.getTopic() != null ? ms.getTopic() : "Session")
                          .append("\n");
                    }
                }

                var activeTimetableOpt = timetableRepository.findByStudentIdAndIsActiveTrue(student.getId());
                if (activeTimetableOpt.isPresent()) {
                    var slots = timetableSlotRepository.findAllByTimetableIdOrderBySlotDate(activeTimetableOpt.get().getId());

                    var todaySlots = slots.stream()
                            .filter(s -> today.equals(s.getSlotDate()))
                            .toList();
                    if (!todaySlots.isEmpty()) {
                        sb.append("Today's Scheduled Study Sessions (").append(today).append("):\n");
                        for (var ts : todaySlots) {
                            String subName = ts.getSubject() != null ? ts.getSubject().getSubjectName() : "General";
                            String state = Boolean.TRUE.equals(ts.getIsCompleted()) ? "COMPLETED" : "PENDING";
                            if (ts.getNotes() != null && ts.getNotes().toLowerCase().contains("rescheduled")) {
                                state += " (CATCH-UP)";
                            }
                            sb.append("- ").append(ts.getStartTime()).append("–").append(ts.getEndTime())
                              .append(" | ").append(subName).append(" | ").append(ts.getTopic())
                              .append(" [").append(state).append("]\n");
                        }
                    }

                    var upcomingSlots = slots.stream()
                            .filter(s -> s.getSlotDate() != null && s.getSlotDate().isAfter(today) && !Boolean.TRUE.equals(s.getIsCompleted()))
                            .limit(5)
                            .toList();
                    if (!upcomingSlots.isEmpty()) {
                        sb.append("Next Upcoming Sessions:\n");
                        for (var us : upcomingSlots) {
                            String subName = us.getSubject() != null ? us.getSubject().getSubjectName() : "General";
                            sb.append("- ").append(us.getSlotDate()).append(" ").append(us.getStartTime()).append("–").append(us.getEndTime())
                              .append(" | ").append(subName).append(": ").append(us.getTopic()).append("\n");
                        }
                    }

                    var activeSlot = slots.stream()
                            .filter(s -> today.equals(s.getSlotDate()))
                            .filter(s -> s.getStartTime() != null && s.getEndTime() != null
                                    && !now.isBefore(s.getStartTime()) && !now.isAfter(s.getEndTime()))
                            .findFirst()
                            .orElse(null);

                    if (activeSlot == null) {
                        activeSlot = slots.stream()
                                .filter(s -> today.equals(s.getSlotDate()) && !Boolean.TRUE.equals(s.getIsCompleted()))
                                .findFirst()
                                .orElse(null);
                    }

                    if (activeSlot != null) {
                        String subName = activeSlot.getSubject() != null ? activeSlot.getSubject().getSubjectName() : "General";
                        sb.append("LIVE ACTIVE STUDY SESSION FOCUS:\n");
                        sb.append("- Subject: ").append(subName).append("\n");
                        sb.append("- Topic: ").append(activeSlot.getTopic() != null ? activeSlot.getTopic() : "General Study").append("\n");
                        if (activeSlot.getStartTime() != null && activeSlot.getEndTime() != null) {
                            sb.append("- Time Window: ").append(activeSlot.getStartTime()).append(" – ").append(activeSlot.getEndTime()).append("\n");
                        }
                        
                        if (materialTopicReader != null) {
                            var detail = materialTopicReader.resolveTopicDetail(student.getId(), 
                                    activeSlot.getSubject() != null ? activeSlot.getSubject().getId() : null, 
                                    activeSlot.getTopic(),
                                    subName);
                            if (detail.getPhase() != null) {
                                sb.append("- Study Phase: ").append(detail.getPhase()).append("\n");
                            }
                            if (detail.getMaterialTitle() != null) {
                                sb.append("- Source Document: ").append(detail.getMaterialTitle()).append("\n");
                            }
                            if (detail.getSourcePage() != null) {
                                sb.append("- Page Reference: ").append(detail.getSourcePage()).append("\n");
                            }
                            if (detail.getWhatToStudy() != null && !detail.getWhatToStudy().isEmpty()) {
                                sb.append("- Focus Checklist: ").append(String.join(", ", detail.getWhatToStudy())).append("\n");
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            // graceful fallback
        }

        // Evidence Submissions & AI Verification Results
        try {
            if (evidenceRepository != null) {
                var recentEvidence = evidenceRepository.findTop5ByStudentIdOrderBySubmittedAtDesc(student.getId());
                if (recentEvidence != null && !recentEvidence.isEmpty()) {
                    sb.append("Recent Study Evidence & AI Verification Results:\n");
                    for (var ev : recentEvidence.stream().limit(4).toList()) {
                        sb.append("- File: ").append(ev.getFileName())
                          .append(" | Status: ").append(ev.getVerificationStatus());
                        if (ev.getScore() != null) sb.append(" | Score: ").append(ev.getScore()).append("/100");
                        if (ev.getMissingTopics() != null && !ev.getMissingTopics().isBlank()) {
                            sb.append(" | Missing Topics: ").append(ev.getMissingTopics());
                        }
                        if (ev.getFeedback() != null && !ev.getFeedback().isBlank()) {
                            String fb = ev.getFeedback().replace("\n", " ");
                            sb.append(" | AI Feedback: ").append(fb.length() > 140 ? fb.substring(0, 137) + "..." : fb);
                        }
                        sb.append("\n");
                    }
                }
            }
        } catch (Exception e) {
            // graceful fallback
        }

        // Recent Revision Quiz Results
        try {
            if (slotRevisionRepository != null) {
                var recentRevisions = slotRevisionRepository.findTop5ByStudentIdOrderByUpdatedAtDesc(student.getId());
                if (recentRevisions != null && !recentRevisions.isEmpty()) {
                    sb.append("Recent AI Revision Quiz Outcomes:\n");
                    for (var rev : recentRevisions.stream().limit(4).toList()) {
                        sb.append("- Topic: ").append(rev.getTopic())
                          .append(" | Completed: ").append(Boolean.TRUE.equals(rev.getIsCompleted()) ? "Yes" : "No");
                        if (rev.getScore() != null) sb.append(" | Quiz Score: ").append(rev.getScore()).append("%");
                        if (rev.getWeakAreas() != null && !rev.getWeakAreas().isBlank()) {
                            sb.append(" | Weak Areas: ").append(rev.getWeakAreas());
                        }
                        sb.append("\n");
                    }
                }
            }
        } catch (Exception e) {
            // graceful fallback
        }

        sb.append("--- END STUDENT ACADEMIC PROFILE ---\n");
        return sb.toString();
    }

    /**
     * Get chat history as DTOs (not raw entities).
     * CRITICAL FIX: Raw ChatHistory entity had lazy-loaded Student → LazyInitializationException → 500.
     * Now maps to ChatMessageResponse DTOs within the transaction.
     */
    @Transactional(readOnly = true)
    public List<ChatMessageResponse> getChatHistory(UUID studentId, String sessionId) {
        // Fetch in DESC order, then reverse to chronological (ASC)
        List<ChatHistory> history = chatHistoryRepository.findTop50ByStudentIdAndSessionIdOrderByCreatedAtDesc(studentId, sessionId);
        java.util.Collections.reverse(history); // chronological order
        return history.stream()
                .map(ch -> ChatMessageResponse.builder()
                        .id(ch.getId())
                        .role(ch.getRole())
                        .message(ch.getMessage())
                        .sessionId(ch.getSessionId())
                        .createdAt(ch.getCreatedAt())
                        .recommendedVideos(deserializeVideos(ch.getRecommendedVideos()))
                        .build())
                .collect(java.util.stream.Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<com.aistudyplanner.model.dto.response.ChatSessionResponse> getChatSessions(UUID studentId) {
        // Get distinct sessions with first and last message per session
        List<String> sessionIds = chatHistoryRepository.findDistinctSessionIdsByStudentId(studentId);
        
        return sessionIds.stream().map(sessionId -> {
            List<ChatHistory> messages = chatHistoryRepository.findTop50ByStudentIdAndSessionIdOrderByCreatedAtDesc(studentId, sessionId);
            if (messages.isEmpty()) {
                return null;
            }
            
            // Messages are in DESC order, so first element is most recent
            ChatHistory lastMessage = messages.get(0);
            ChatHistory firstMessage = messages.get(messages.size() - 1);
            
            String title = firstMessage.getMessage();
            if (title.length() > 50) {
                title = title.substring(0, 50) + "...";
            }
            
            String lastMsg = lastMessage.getMessage();
            if (lastMsg.length() > 100) {
                lastMsg = lastMsg.substring(0, 100) + "...";
            }
            
            return com.aistudyplanner.model.dto.response.ChatSessionResponse.builder()
                    .sessionId(sessionId)
                    .title(title)
                    .createdAt(firstMessage.getCreatedAt())
                    .lastMessage(lastMsg)
                    .lastMessageAt(lastMessage.getCreatedAt())
                    .build();
        }).filter(java.util.Objects::nonNull)
          .collect(java.util.stream.Collectors.toList());
    }

    @Transactional
    public void clearChatHistory(UUID studentId, String sessionId) {
        List<ChatHistory> history = chatHistoryRepository.findByStudentIdAndSessionIdOrderByCreatedAtAsc(studentId, sessionId);
        chatHistoryRepository.deleteAll(history);
    }

    /**
     * Cleanup old chat sessions (older than 30 days) to prevent database bloat
     */
    @Transactional
    @Scheduled(cron = "0 0 2 * * *")  // Run daily at 2 AM
    public void cleanupOldChatSessions() {
        java.time.OffsetDateTime thirtyDaysAgo = java.time.OffsetDateTime.now().minusDays(30);
        List<ChatHistory> oldMessages = chatHistoryRepository.findAllByCreatedAtBefore(thirtyDaysAgo);
        if (!oldMessages.isEmpty()) {
            chatHistoryRepository.deleteAll(oldMessages);
            org.slf4j.LoggerFactory.getLogger(this.getClass())
                    .info("Cleaned up {} old chat messages", oldMessages.size());
        }
    }

    public String generateNewSessionId() {
        return UUID.randomUUID().toString();
    }
}
