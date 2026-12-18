package com.aistudyplanner.service;

import com.aistudyplanner.exception.ResourceNotFoundException;
import com.aistudyplanner.model.dto.request.GenerateMaterialQuizRequest;
import com.aistudyplanner.model.dto.request.SubmitMaterialQuizRequest;
import com.aistudyplanner.model.dto.response.MaterialQuizResponse;
import com.aistudyplanner.model.dto.response.QuizQuestion;
import com.aistudyplanner.model.entity.Material;
import com.aistudyplanner.model.entity.MaterialQuiz;
import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.repository.MaterialQuizRepository;
import com.aistudyplanner.repository.MaterialRepository;
import com.aistudyplanner.repository.StudentRepository;
import com.aistudyplanner.service.ai.AiCompletion;
import com.aistudyplanner.service.ai.AiProviderGateway;
import com.aistudyplanner.service.ai.AiRequest;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.*;

/**
 * Generates interactive multiple-choice quizzes directly from uploaded study materials
 * and grades student attempts server-side with per-question explanations.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class MaterialQuizService {

    private final MaterialQuizRepository materialQuizRepository;
    private final MaterialRepository materialRepository;
    private final StudentRepository studentRepository;
    private final AiProviderGateway aiProviderGateway;
    private final ObjectMapper objectMapper;

    @Transactional
    public MaterialQuizResponse getLatestOrGenerateQuiz(UUID studentId, UUID materialId, boolean autoGenerate) {
        Material material = loadAuthorizedMaterial(studentId, materialId);
        Optional<MaterialQuiz> existing = materialQuizRepository
                .findTopByMaterialIdAndStudentIdOrderByCreatedAtDesc(materialId, studentId);
        if (existing.isPresent()) {
            return mapToResponse(existing.get(), material);
        }
        if (!autoGenerate) {
            return null;
        }
        return generateQuiz(studentId, materialId, new GenerateMaterialQuizRequest());
    }

    @Transactional
    public MaterialQuizResponse generateQuiz(
            UUID studentId,
            UUID materialId,
            GenerateMaterialQuizRequest request) {
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student not found"));
        Material material = loadAuthorizedMaterial(studentId, materialId);

        int requestedCount = request != null && request.getQuestionCount() != null
                ? Math.max(3, Math.min(12, request.getQuestionCount()))
                : 5;
        String difficulty = normalizeDifficulty(request != null ? request.getDifficulty() : null);
        String focusTopic = request != null && request.getFocusTopic() != null && !request.getFocusTopic().isBlank()
                ? request.getFocusTopic().trim()
                : null;
        boolean forceRegenerate = request != null && Boolean.TRUE.equals(request.getForceRegenerate());

        if (!forceRegenerate) {
            Optional<MaterialQuiz> existing = materialQuizRepository
                    .findTopByMaterialIdAndStudentIdOrderByCreatedAtDesc(materialId, studentId);
            if (existing.isPresent()
                    && Objects.equals(existing.get().getDifficulty(), difficulty)
                    && Objects.equals(existing.get().getTotalQuestions(), requestedCount)
                    && Objects.equals(existing.get().getFocusTopic(), focusTopic)) {
                return mapToResponse(existing.get(), material);
            }
        }

        List<QuizQuestion> questions = generateQuestionsForMaterial(material, requestedCount, difficulty, focusTopic);
        String materialTitle = displayTitle(material);
        String quizTitle = focusTopic != null
                ? materialTitle + " · " + focusTopic + " Quiz"
                : materialTitle + " · Interactive Quiz";

        String questionsJson;
        try {
            questionsJson = objectMapper.writeValueAsString(questions);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to serialize generated quiz", e);
        }

        MaterialQuiz entity = MaterialQuiz.builder()
                .material(material)
                .student(student)
                .title(quizTitle.length() > 255 ? quizTitle.substring(0, 255) : quizTitle)
                .difficulty(difficulty)
                .focusTopic(focusTopic)
                .quizQuestions(questionsJson)
                .totalQuestions(questions.size())
                .attemptsCount(0)
                .build();

        MaterialQuiz saved = materialQuizRepository.save(entity);
        return mapToResponse(saved, material);
    }

    /**
     * Auto-creates a default 5-question quiz in the background when material NLP finishes.
     */
    @Transactional
    public void ensureInitialQuizForMaterial(UUID materialId) {
        Material material = materialRepository.findById(materialId).orElse(null);
        if (material == null || material.getStudent() == null) {
            return;
        }
        UUID studentId = material.getStudent().getId();
        if (materialQuizRepository.findTopByMaterialIdAndStudentIdOrderByCreatedAtDesc(materialId, studentId).isPresent()) {
            return;
        }
        if ((material.getExtractedText() == null || material.getExtractedText().length() < 60)
                && (material.getAiSummary() == null || material.getAiSummary().isBlank())) {
            return;
        }
        generateQuiz(studentId, materialId, GenerateMaterialQuizRequest.builder()
                .questionCount(5)
                .difficulty(normalizeDifficulty(material.getOverallDifficulty()))
                .forceRegenerate(false)
                .build());
    }

    @Transactional
    public MaterialQuizResponse submitQuiz(
            UUID studentId,
            UUID materialId,
            UUID quizId,
            SubmitMaterialQuizRequest request) {
        Material material = loadAuthorizedMaterial(studentId, materialId);
        MaterialQuiz quiz = materialQuizRepository.findByIdAndMaterialIdAndStudentId(quizId, materialId, studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Material quiz not found"));

        List<QuizQuestion> questions = parseQuizQuestions(quiz.getQuizQuestions());
        if (questions.isEmpty()) {
            throw new IllegalStateException("Quiz has no questions to grade");
        }

        Map<String, Integer> answers = request != null && request.getSelectedAnswers() != null
                ? request.getSelectedAnswers()
                : Collections.emptyMap();

        int correctCount = 0;
        for (int i = 0; i < questions.size(); i++) {
            QuizQuestion q = questions.get(i);
            Integer chosen = answers.get(String.valueOf(q.getId()));
            if (chosen == null) {
                chosen = answers.get(String.valueOf(i));
            }
            if (chosen != null && Objects.equals(chosen, q.getCorrectOptionIndex())) {
                correctCount++;
            }
        }

        int scorePercent = (int) Math.round((correctCount * 100.0) / questions.size());
        quiz.setLastScore(scorePercent);
        quiz.setAttemptsCount((quiz.getAttemptsCount() != null ? quiz.getAttemptsCount() : 0) + 1);
        quiz.setCompletedAt(OffsetDateTime.now());
        try {
            quiz.setLastSelectedAnswers(objectMapper.writeValueAsString(answers));
        } catch (Exception e) {
            log.warn("Could not serialize selected answers for quiz {}: {}", quizId, e.getMessage());
        }

        MaterialQuiz saved = materialQuizRepository.save(quiz);
        MaterialQuizResponse response = mapToResponse(saved, material);
        response.setCorrectCount(correctCount);
        return response;
    }

    @Transactional
    public void deleteQuiz(UUID studentId, UUID materialId, UUID quizId) {
        loadAuthorizedMaterial(studentId, materialId);
        MaterialQuiz quiz = materialQuizRepository.findByIdAndMaterialIdAndStudentId(quizId, materialId, studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Material quiz not found"));
        materialQuizRepository.delete(quiz);
    }

    private Material loadAuthorizedMaterial(UUID studentId, UUID materialId) {
        return materialRepository.findByIdAndStudentId(materialId, studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Study material not found"));
    }

    private List<QuizQuestion> generateQuestionsForMaterial(
            Material material,
            int count,
            String difficulty,
            String focusTopic) {
        String sourceContext = buildPromptContext(material);
        String subjectName = material.getSubject() != null
                ? material.getSubject().getSubjectName()
                : (material.getAiCategorizedSubject() != null ? material.getAiCategorizedSubject() : "General Studies");

        try {
            String prompt = String.format("""
                    Create an interactive multiple-choice quiz strictly grounded in the student's uploaded material below.
                    Material Title: %s
                    Subject: %s
                    Target Difficulty: %s
                    Focus Topic: %s
                    Number of Questions: %d

                    Uploaded Material Content & Extracted Insights:
                    %s

                    Return ONLY valid JSON (no prose outside JSON) in this exact schema:
                    {
                      "questions": [
                        {
                          "id": 1,
                          "question": "Clear, conceptual exam-style question grounded in the material?",
                          "options": ["Option A", "Option B", "Option C", "Option D"],
                          "correctOptionIndex": 0,
                          "explanation": "Concise explanation of why the correct option is right."
                        }
                      ]
                    }
                    Generate exactly %d distinct questions with 4 options each and valid correctOptionIndex (0..3).
                    """,
                    displayTitle(material),
                    subjectName,
                    difficulty,
                    focusTopic != null ? focusTopic : "All key concepts in the document",
                    count,
                    sourceContext,
                    count);

            AiRequest aiRequest = new AiRequest(prompt, 0.25, 2200, "material_quiz_generation");
            AiCompletion completion = aiProviderGateway.complete(aiRequest);
            List<QuizQuestion> parsed = parseQuestionsFromAiOutput(completion != null ? completion.text() : null);
            if (!parsed.isEmpty()) {
                return parsed;
            }
        } catch (Exception e) {
            log.warn("AI quiz generation unavailable for material {}: {}. Using deterministic fallback.",
                    material.getId(), e.getMessage());
        }

        return buildDeterministicFallbackQuiz(material, subjectName, count, difficulty);
    }

    private String buildPromptContext(Material material) {
        StringBuilder sb = new StringBuilder();
        if (material.getAiSummary() != null && !material.getAiSummary().isBlank()) {
            sb.append("Summary: ").append(material.getAiSummary()).append("\n\n");
        }
        if (material.getExtractedTopics() != null && !material.getExtractedTopics().isBlank()) {
            sb.append("Extracted Topics JSON: ").append(truncate(material.getExtractedTopics(), 1200)).append("\n");
        }
        if (material.getExtractedKeywords() != null && !material.getExtractedKeywords().isBlank()) {
            sb.append("Keywords: ").append(truncate(material.getExtractedKeywords(), 600)).append("\n");
        }
        if (material.getExtractedText() != null && !material.getExtractedText().isBlank()) {
            sb.append("\nExcerpt from Material:\n").append(truncate(material.getExtractedText(), 6000)).append("\n");
        }
        if (sb.length() == 0) {
            sb.append("Title: ").append(displayTitle(material));
        }
        return sb.toString();
    }

    List<QuizQuestion> parseQuestionsFromAiOutput(String raw) {
        if (raw == null || raw.isBlank()) {
            return Collections.emptyList();
        }
        String cleaned = raw.trim();
        if (cleaned.startsWith("```json")) {
            cleaned = cleaned.substring(7).trim();
        } else if (cleaned.startsWith("```")) {
            cleaned = cleaned.substring(3).trim();
        }
        if (cleaned.endsWith("```")) {
            cleaned = cleaned.substring(0, cleaned.length() - 3).trim();
        }

        try {
            int arrayStart = cleaned.indexOf('[');
            int objStart = cleaned.indexOf('{');
            if (objStart >= 0 && (arrayStart < 0 || objStart < arrayStart)) {
                int objEnd = cleaned.lastIndexOf('}');
                if (objEnd > objStart) {
                    cleaned = cleaned.substring(objStart, objEnd + 1);
                }
                JsonNode root = objectMapper.readTree(cleaned);
                JsonNode listNode = root.has("questions") ? root.get("questions") : root.get("quizQuestions");
                if (listNode != null && listNode.isArray()) {
                    return normalizeQuestions(objectMapper.convertValue(listNode, new TypeReference<>() {}));
                }
            } else if (arrayStart >= 0) {
                int arrayEnd = cleaned.lastIndexOf(']');
                if (arrayEnd > arrayStart) {
                    cleaned = cleaned.substring(arrayStart, arrayEnd + 1);
                }
                List<QuizQuestion> parsed = objectMapper.readValue(cleaned, new TypeReference<>() {});
                return normalizeQuestions(parsed);
            }
        } catch (Exception e) {
            log.warn("Failed to parse AI material quiz JSON: {}", e.getMessage());
        }
        return Collections.emptyList();
    }

    private List<QuizQuestion> normalizeQuestions(List<QuizQuestion> raw) {
        if (raw == null || raw.isEmpty()) {
            return Collections.emptyList();
        }
        List<QuizQuestion> valid = new ArrayList<>();
        int idx = 1;
        for (QuizQuestion q : raw) {
            if (q == null || q.getQuestion() == null || q.getQuestion().isBlank()
                    || q.getOptions() == null || q.getOptions().size() < 2) {
                continue;
            }
            List<String> options = q.getOptions().stream()
                    .filter(o -> o != null && !o.isBlank())
                    .limit(4)
                    .toList();
            if (options.size() < 2) continue;
            int correctIdx = q.getCorrectOptionIndex() != null
                    ? Math.max(0, Math.min(options.size() - 1, q.getCorrectOptionIndex()))
                    : 0;
            valid.add(QuizQuestion.builder()
                    .id(idx++)
                    .question(q.getQuestion().trim())
                    .options(options)
                    .correctOptionIndex(correctIdx)
                    .explanation(q.getExplanation() != null && !q.getExplanation().isBlank()
                            ? q.getExplanation().trim()
                            : "Review this concept directly in the uploaded study notes.")
                    .build());
        }
        return valid;
    }

    private List<QuizQuestion> buildDeterministicFallbackQuiz(
            Material material,
            String subjectName,
            int count,
            String difficulty) {
        List<String> topicNames = extractTopicNames(material);
        String title = displayTitle(material);
        List<QuizQuestion> list = new ArrayList<>();

        for (int i = 0; i < count; i++) {
            String topic = topicNames.isEmpty() ? title : topicNames.get(i % topicNames.size());
            int correctIdx = i % 4;
            List<String> opts = new ArrayList<>(Arrays.asList(
                    "Memorizing page numbers from " + title + " without applying " + topic,
                    "Ignoring definitions, constraints, and edge cases in " + topic,
                    "Skipping worked derivations and self-testing on " + topic,
                    "Understanding core mechanisms, examples, and exam applications of " + topic
            ));
            // Rotate so correct answer lands at correctIdx
            String correctAnswer = opts.remove(3);
            opts.add(correctIdx, correctAnswer);

            list.add(QuizQuestion.builder()
                    .id(i + 1)
                    .question(String.format("[%s] In %s (%s), which approach best demonstrates mastery of %s?",
                            difficulty, title, subjectName, topic))
                    .options(opts)
                    .correctOptionIndex(correctIdx)
                    .explanation("Active recall and understanding underlying mechanisms/edge cases in "
                            + topic + " leads to durable exam performance.")
                    .build());
        }
        return list;
    }

    private List<String> extractTopicNames(Material material) {
        List<String> names = new ArrayList<>();
        try {
            if (material.getExtractedTopics() != null && !material.getExtractedTopics().isBlank()) {
                JsonNode arr = objectMapper.readTree(material.getExtractedTopics());
                if (arr.isArray()) {
                    for (JsonNode n : arr) {
                        if (n.has("name")) names.add(n.get("name").asText());
                        else if (n.isTextual()) names.add(n.asText());
                    }
                }
            }
            if (names.isEmpty() && material.getExtractedKeywords() != null && !material.getExtractedKeywords().isBlank()) {
                JsonNode arr = objectMapper.readTree(material.getExtractedKeywords());
                if (arr.isArray()) {
                    for (JsonNode n : arr) {
                        if (n.isTextual()) names.add(n.asText());
                    }
                }
            }
        } catch (Exception ignored) {
            // fallback to title
        }
        return names;
    }

    private List<QuizQuestion> parseQuizQuestions(String json) {
        if (json == null || json.isBlank()) return Collections.emptyList();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    private Map<String, Integer> parseSelectedAnswers(String json) {
        if (json == null || json.isBlank()) return Collections.emptyMap();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return Collections.emptyMap();
        }
    }

    private MaterialQuizResponse mapToResponse(MaterialQuiz quiz, Material material) {
        List<QuizQuestion> questions = parseQuizQuestions(quiz.getQuizQuestions());
        String subjectName = material.getSubject() != null
                ? material.getSubject().getSubjectName()
                : material.getAiCategorizedSubject();
        return MaterialQuizResponse.builder()
                .id(quiz.getId())
                .materialId(material.getId())
                .materialTitle(displayTitle(material))
                .subjectName(subjectName)
                .title(quiz.getTitle())
                .difficulty(quiz.getDifficulty())
                .focusTopic(quiz.getFocusTopic())
                .questions(questions)
                .totalQuestions(questions.size())
                .lastScore(quiz.getLastScore())
                .attemptsCount(quiz.getAttemptsCount())
                .lastSelectedAnswers(parseSelectedAnswers(quiz.getLastSelectedAnswers()))
                .completedAt(quiz.getCompletedAt())
                .createdAt(quiz.getCreatedAt())
                .build();
    }

    private static String normalizeDifficulty(String diff) {
        if (diff == null || diff.isBlank()) return "MEDIUM";
        String up = diff.trim().toUpperCase(Locale.ROOT);
        return switch (up) {
            case "EASY", "MEDIUM", "HARD" -> up;
            default -> "MEDIUM";
        };
    }

    private static String displayTitle(Material material) {
        if (material.getTitle() != null && !material.getTitle().isBlank()) {
            return material.getTitle();
        }
        return material.getFileName() != null ? material.getFileName() : "Study Material";
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
