package com.aistudyplanner.service;

import com.aistudyplanner.exception.ResourceNotFoundException;
import com.aistudyplanner.model.dto.response.MockExamResponse;
import com.aistudyplanner.model.dto.response.MockExamResponse.MockExamQuestion;
import com.aistudyplanner.model.dto.response.MockExamResponse.SectionBreakdown;
import com.aistudyplanner.model.dto.response.MockExamResponse.SectionInfo;
import com.aistudyplanner.model.dto.response.MockExamResponse.WeakTopicDiagnosis;
import com.aistudyplanner.model.entity.*;
import com.aistudyplanner.repository.*;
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

@Service
@RequiredArgsConstructor
@Slf4j
public class MockExamService {

    private final MockExamRepository mockExamRepository;
    private final StudentRepository studentRepository;
    private final SubjectRepository subjectRepository;
    private final ExamRepository examRepository;
    private final MaterialRepository materialRepository;
    private final AiProviderGateway aiProviderGateway;
    private final ObjectMapper objectMapper;

    @Transactional
    public MockExamResponse generateMockExam(
            UUID studentId,
            UUID examId,
            UUID subjectId,
            Integer durationMinutes,
            Integer questionCount,
            String customSyllabus) {
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student not found"));

        Exam linkedExam = null;
        if (examId != null) {
            linkedExam = examRepository.findById(examId)
                    .filter(e -> e.getStudent() != null && e.getStudent().getId().equals(studentId))
                    .orElse(null);
            if (linkedExam != null && subjectId == null && linkedExam.getSubject() != null) {
                subjectId = linkedExam.getSubject().getId();
            }
        }

        Subject subject = subjectId != null
                ? subjectRepository.findById(subjectId)
                .filter(s -> s.getStudent() != null && s.getStudent().getId().equals(studentId))
                .orElse(null)
                : null;

        String subjectName = subject != null ? subject.getSubjectName()
                : (linkedExam != null ? linkedExam.getExamName() : "Comprehensive Practice");
        String title = linkedExam != null
                ? linkedExam.getExamName() + " · Practice Paper"
                : subjectName + " · Mock Exam";

        String syllabus = customSyllabus != null && !customSyllabus.isBlank()
                ? customSyllabus.trim()
                : (linkedExam != null && linkedExam.getSyllabusCovered() != null
                ? linkedExam.getSyllabusCovered()
                : subjectName);

        int count = questionCount != null ? Math.max(6, Math.min(20, questionCount)) : 10;
        int duration = durationMinutes != null ? Math.max(10, Math.min(180, durationMinutes)) : (count * 2);

        String materialContext = collectMaterialContext(studentId, subjectId);
        List<MockExamQuestion> questions = generateExamQuestions(subjectName, syllabus, count, materialContext);
        List<SectionInfo> sections = computeSections(questions);
        int totalMarks = questions.stream().mapToInt(q -> q.getMarks() != null ? q.getMarks() : 2).sum();

        String sectionsJson;
        String questionsJson;
        try {
            sectionsJson = objectMapper.writeValueAsString(sections);
            questionsJson = objectMapper.writeValueAsString(questions);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize mock exam", e);
        }

        MockExam entity = MockExam.builder()
                .student(student)
                .subjectId(subjectId)
                .examId(linkedExam != null ? linkedExam.getId() : null)
                .title(title.length() > 250 ? title.substring(0, 250) : title)
                .syllabusTopics(syllabus)
                .durationMinutes(duration)
                .totalMarks(totalMarks)
                .sectionsJson(sectionsJson)
                .questionsJson(questionsJson)
                .status("READY")
                .startedAt(OffsetDateTime.now())
                .build();

        return toResponse(mockExamRepository.save(entity));
    }

    @Transactional(readOnly = true)
    public List<MockExamResponse> listMockExams(UUID studentId) {
        return mockExamRepository.findAllByStudentIdOrderByCreatedAtDesc(studentId)
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public MockExamResponse getMockExam(UUID studentId, UUID mockExamId) {
        MockExam exam = mockExamRepository.findByIdAndStudentId(mockExamId, studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Mock exam not found"));
        return toResponse(exam);
    }

    @Transactional
    public MockExamResponse updateMockExam(UUID studentId, UUID mockExamId, String title, String syllabusTopics) {
        MockExam exam = mockExamRepository.findByIdAndStudentId(mockExamId, studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Mock exam not found"));
        if (title != null && !title.isBlank()) {
            exam.setTitle(title.trim());
        }
        if (syllabusTopics != null) {
            exam.setSyllabusTopics(syllabusTopics.trim());
        }
        return toResponse(mockExamRepository.save(exam));
    }

    @Transactional
    public void deleteMockExam(UUID studentId, UUID mockExamId) {
        MockExam exam = mockExamRepository.findByIdAndStudentId(mockExamId, studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Mock exam not found"));
        mockExamRepository.delete(exam);
    }

    @Transactional
    public MockExamResponse submitMockExam(
            UUID studentId,
            UUID mockExamId,
            Map<String, Integer> answers,
            Integer timeSpentSeconds) {
        MockExam exam = mockExamRepository.findByIdAndStudentId(mockExamId, studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Mock exam not found"));

        List<MockExamQuestion> questions = parseQuestions(exam.getQuestionsJson());
        Map<String, Integer> ans = answers != null ? answers : Collections.emptyMap();

        int earnedMarks = 0;
        int maxMarks = 0;
        Map<String, int[]> sectionStats = new LinkedHashMap<>();
        Map<String, int[]> topicStats = new LinkedHashMap<>();

        for (int i = 0; i < questions.size(); i++) {
            MockExamQuestion q = questions.get(i);
            int qMarks = q.getMarks() != null ? q.getMarks() : 2;
            maxMarks += qMarks;
            String sec = q.getSection() != null ? q.getSection() : "Section A";
            String top = q.getTopic() != null ? q.getTopic() : "General";

            sectionStats.putIfAbsent(sec, new int[]{0, 0, 0, 0}); // correct, total, earned, max
            topicStats.putIfAbsent(top, new int[]{0, 0}); // correct, total

            Integer chosen = ans.get(String.valueOf(q.getId()));
            if (chosen == null) chosen = ans.get(String.valueOf(i));
            boolean isCorrect = chosen != null && Objects.equals(chosen, q.getCorrectOptionIndex());

            int[] st = sectionStats.get(sec);
            st[1]++;
            st[3] += qMarks;
            int[] tt = topicStats.get(top);
            tt[1]++;

            if (isCorrect) {
                earnedMarks += qMarks;
                st[0]++;
                st[2] += qMarks;
                tt[0]++;
            }
        }

        int scorePercent = maxMarks == 0 ? 0 : (int) Math.round((earnedMarks * 100.0) / maxMarks);

        List<WeakTopicDiagnosis> weakTopics = new ArrayList<>();
        for (var entry : topicStats.entrySet()) {
            int correct = entry.getValue()[0];
            int total = entry.getValue()[1];
            int acc = total == 0 ? 0 : (int) Math.round((correct * 100.0) / total);
            if (acc < 70) {
                weakTopics.add(WeakTopicDiagnosis.builder()
                        .topic(entry.getKey())
                        .accuracyPercent(acc)
                        .wrongCount(total - correct)
                        .recommendation("Review " + entry.getKey() + " concepts & ask AI Tutor for worked examples.")
                        .build());
            }
        }

        String summary = weakTopics.isEmpty()
                ? "Strong syllabus readiness (" + scorePercent + "%). All tested topics are above mastery threshold."
                : "Scored " + scorePercent + "%. Priority revision needed in: "
                + String.join(", ", weakTopics.stream().map(WeakTopicDiagnosis::getTopic).toList()) + ".";

        exam.setStatus("COMPLETED");
        exam.setScorePercent(scorePercent);
        exam.setEarnedMarks(earnedMarks);
        exam.setTimeSpentSeconds(timeSpentSeconds != null ? timeSpentSeconds : 0);
        exam.setDiagnosisSummary(summary);
        exam.setCompletedAt(OffsetDateTime.now());
        try {
            exam.setWeakTopicsJson(objectMapper.writeValueAsString(weakTopics));
            exam.setAnswersJson(objectMapper.writeValueAsString(ans));
        } catch (Exception ignored) {
            // non-fatal
        }

        MockExam saved = mockExamRepository.save(exam);
        MockExamResponse resp = toResponse(saved);
        resp.setSectionBreakdown(buildSectionBreakdown(sectionStats));
        resp.setWeakTopics(weakTopics);
        return resp;
    }

    private List<MockExamQuestion> generateExamQuestions(
            String subjectName,
            String syllabus,
            int count,
            String materialContext) {
        try {
            String prompt = String.format("""
                    Generate a timed syllabus-weighted Mock Exam Paper in strict JSON.
                    Subject: %s
                    Syllabus Topics: %s
                    Total Questions: %d
                    Material Context: %s

                    Divide into 3 balanced sections:
                    - "Section A · Core Concepts" (2 marks each, EASY/MEDIUM)
                    - "Section B · Problem Solving" (3 marks each, MEDIUM)
                    - "Section C · Deep Analysis" (4 marks each, HARD)

                    Return ONLY valid JSON:
                    {
                      "questions": [
                        {
                          "id": 1,
                          "section": "Section A · Core Concepts",
                          "topic": "Specific topic from syllabus",
                          "marks": 2,
                          "difficulty": "MEDIUM",
                          "question": "Conceptual or applied exam question?",
                          "options": ["Option A", "Option B", "Option C", "Option D"],
                          "correctOptionIndex": 0,
                          "explanation": "Short clear solution."
                        }
                      ]
                    }
                    Exactly %d questions.
                    """, subjectName, syllabus, count, materialContext, count);
            AiCompletion completion = aiProviderGateway.complete(new AiRequest(prompt, 0.25, 2800, "mock_exam_generation"));
            List<MockExamQuestion> parsed = parseAiQuestions(completion != null ? completion.text() : null);
            if (!parsed.isEmpty()) {
                return parsed;
            }
        } catch (Exception e) {
            log.warn("AI mock exam generation fallback for {}: {}", subjectName, e.getMessage());
        }

        return buildDeterministicPaper(subjectName, syllabus, count);
    }

    private List<MockExamQuestion> parseAiQuestions(String raw) {
        if (raw == null || raw.isBlank()) return Collections.emptyList();
        String cleaned = raw.trim();
        if (cleaned.startsWith("```json")) cleaned = cleaned.substring(7).trim();
        else if (cleaned.startsWith("```")) cleaned = cleaned.substring(3).trim();
        if (cleaned.endsWith("```")) cleaned = cleaned.substring(0, cleaned.length() - 3).trim();
        try {
            int s = cleaned.indexOf('{');
            int e = cleaned.lastIndexOf('}');
            if (s >= 0 && e > s) cleaned = cleaned.substring(s, e + 1);
            JsonNode root = objectMapper.readTree(cleaned);
            JsonNode arr = root.get("questions");
            if (arr != null && arr.isArray()) {
                List<MockExamQuestion> list = objectMapper.convertValue(arr, new TypeReference<>() {});
                List<MockExamQuestion> valid = new ArrayList<>();
                int id = 1;
                for (MockExamQuestion q : list) {
                    if (q.getQuestion() == null || q.getOptions() == null || q.getOptions().size() < 2) continue;
                    q.setId(id++);
                    if (q.getMarks() == null) q.setMarks(2);
                    if (q.getSection() == null) q.setSection("Section A · Core Concepts");
                    if (q.getTopic() == null) q.setTopic("Core Syllabus");
                    valid.add(q);
                }
                return valid;
            }
        } catch (Exception ignored) {
            // fallback
        }
        return Collections.emptyList();
    }

    private List<MockExamQuestion> buildDeterministicPaper(String subjectName, String syllabus, int count) {
        String[] rawTopics = syllabus != null && !syllabus.isBlank()
                ? syllabus.split("[,;\\n]+")
                : new String[]{subjectName};
        List<String> topics = Arrays.stream(rawTopics).map(String::trim).filter(s -> !s.isEmpty()).toList();
        if (topics.isEmpty()) topics = List.of(subjectName);

        String[] sections = {
                "Section A · Core Concepts",
                "Section B · Problem Solving",
                "Section C · Deep Analysis"
        };
        int[] marksMap = {2, 3, 4};
        String[] diffMap = {"EASY", "MEDIUM", "HARD"};

        List<MockExamQuestion> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int bucket = (i * 3) / Math.max(1, count);
            if (bucket > 2) bucket = 2;
            String topic = topics.get(i % topics.size());
            int correctIdx = i % 4;
            List<String> opts = new ArrayList<>(Arrays.asList(
                    "Skip boundary constraints in " + topic,
                    "Treat " + topic + " as unrelated to " + subjectName,
                    "Rely on unverified assumptions without derivation",
                    "Verify preconditions, complexity, and edge cases in " + topic
            ));
            String ans = opts.remove(3);
            opts.add(correctIdx, ans);
            list.add(MockExamQuestion.builder()
                    .id(i + 1)
                    .section(sections[bucket])
                    .topic(topic)
                    .marks(marksMap[bucket])
                    .difficulty(diffMap[bucket])
                    .question("[" + subjectName + "] Which principle guarantees accurate exam problem solving on " + topic + "?")
                    .options(opts)
                    .correctOptionIndex(correctIdx)
                    .explanation("Verifying preconditions and edge cases ensures robust solutions for " + topic + ".")
                    .build());
        }
        return list;
    }

    private List<SectionInfo> computeSections(List<MockExamQuestion> questions) {
        Map<String, SectionInfo> map = new LinkedHashMap<>();
        for (MockExamQuestion q : questions) {
            String sec = q.getSection() != null ? q.getSection() : "Section A";
            SectionInfo info = map.computeIfAbsent(sec, k -> SectionInfo.builder()
                    .name(k)
                    .focusArea(q.getTopic())
                    .questionCount(0)
                    .totalMarks(0)
                    .build());
            info.setQuestionCount(info.getQuestionCount() + 1);
            info.setTotalMarks(info.getTotalMarks() + (q.getMarks() != null ? q.getMarks() : 2));
        }
        return new ArrayList<>(map.values());
    }

    private List<SectionBreakdown> buildSectionBreakdown(Map<String, int[]> sectionStats) {
        List<SectionBreakdown> list = new ArrayList<>();
        for (var entry : sectionStats.entrySet()) {
            int[] st = entry.getValue();
            int acc = st[3] == 0 ? 0 : (int) Math.round((st[2] * 100.0) / st[3]);
            list.add(SectionBreakdown.builder()
                    .section(entry.getKey())
                    .correctCount(st[0])
                    .totalCount(st[1])
                    .earnedMarks(st[2])
                    .maxMarks(st[3])
                    .accuracyPercent(acc)
                    .build());
        }
        return list;
    }

    private String collectMaterialContext(UUID studentId, UUID subjectId) {
        List<Material> mats = subjectId != null
                ? materialRepository.findAllByStudentIdAndSubjectId(studentId, subjectId)
                : materialRepository.findAllByStudentIdOrderByCreatedAtDesc(studentId);
        StringBuilder sb = new StringBuilder();
        mats.stream().limit(3).forEach(m -> {
            if (m.getAiSummary() != null) sb.append(m.getAiSummary()).append(" ");
            if (m.getExtractedTopics() != null) sb.append(m.getExtractedTopics()).append(" ");
        });
        String out = sb.toString().trim();
        return out.length() > 1500 ? out.substring(0, 1500) : out;
    }

    private List<MockExamQuestion> parseQuestions(String json) {
        if (json == null || json.isBlank()) return Collections.emptyList();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    private List<SectionInfo> parseSections(String json) {
        if (json == null || json.isBlank()) return Collections.emptyList();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    private List<WeakTopicDiagnosis> parseWeakTopics(String json) {
        if (json == null || json.isBlank()) return Collections.emptyList();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    private Map<String, Integer> parseAnswers(String json) {
        if (json == null || json.isBlank()) return Collections.emptyMap();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return Collections.emptyMap();
        }
    }

    private MockExamResponse toResponse(MockExam exam) {
        List<MockExamQuestion> questions = parseQuestions(exam.getQuestionsJson());
        Map<String, Integer> answers = parseAnswers(exam.getAnswersJson());
        List<SectionBreakdown> breakdown = Collections.emptyList();
        if ("COMPLETED".equalsIgnoreCase(exam.getStatus())) {
            Map<String, int[]> secStats = new LinkedHashMap<>();
            for (int i = 0; i < questions.size(); i++) {
                MockExamQuestion q = questions.get(i);
                String sec = q.getSection() != null ? q.getSection() : "Section A";
                int m = q.getMarks() != null ? q.getMarks() : 2;
                secStats.putIfAbsent(sec, new int[]{0, 0, 0, 0});
                int[] st = secStats.get(sec);
                st[1]++;
                st[3] += m;
                Integer chosen = answers.get(String.valueOf(q.getId()));
                if (chosen == null) chosen = answers.get(String.valueOf(i));
                if (chosen != null && Objects.equals(chosen, q.getCorrectOptionIndex())) {
                    st[0]++;
                    st[2] += m;
                }
            }
            breakdown = buildSectionBreakdown(secStats);
        }

        return MockExamResponse.builder()
                .id(exam.getId())
                .subjectId(exam.getSubjectId())
                .examId(exam.getExamId())
                .title(exam.getTitle())
                .syllabusTopics(exam.getSyllabusTopics())
                .durationMinutes(exam.getDurationMinutes())
                .totalMarks(exam.getTotalMarks())
                .status(exam.getStatus())
                .sections(parseSections(exam.getSectionsJson()))
                .questions(questions)
                .scorePercent(exam.getScorePercent())
                .earnedMarks(exam.getEarnedMarks())
                .sectionBreakdown(breakdown)
                .weakTopics(parseWeakTopics(exam.getWeakTopicsJson()))
                .diagnosisSummary(exam.getDiagnosisSummary())
                .timeSpentSeconds(exam.getTimeSpentSeconds())
                .submittedAnswers(answers)
                .completedAt(exam.getCompletedAt())
                .createdAt(exam.getCreatedAt())
                .build();
    }
}
