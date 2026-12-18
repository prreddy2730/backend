package com.aistudyplanner.service;

import com.aistudyplanner.model.MaterialType;
import com.aistudyplanner.model.ProcessingStatus;
import com.aistudyplanner.model.dto.request.GenerateMaterialQuizRequest;
import com.aistudyplanner.model.dto.request.SubmitMaterialQuizRequest;
import com.aistudyplanner.model.dto.response.MaterialQuizResponse;
import com.aistudyplanner.model.dto.response.QuizQuestion;
import com.aistudyplanner.model.dto.response.StudyRecommendationsResponse;
import com.aistudyplanner.model.entity.*;
import com.aistudyplanner.repository.*;
import com.aistudyplanner.service.ai.AiCompletion;
import com.aistudyplanner.service.ai.AiProviderGateway;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StudyEnhancementServicesTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Mock private MaterialQuizRepository materialQuizRepository;
    @Mock private MaterialRepository materialRepository;
    @Mock private StudentRepository studentRepository;
    @Mock private AiProviderGateway aiProviderGateway;
    @Mock private SubjectRepository subjectRepository;
    @Mock private ExamRepository examRepository;
    @Mock private MarksRepository marksRepository;

    @Test
    void materialQuizServiceGeneratesFromAiAndGradesServerSide() throws Exception {
        UUID studentId = UUID.randomUUID();
        UUID materialId = UUID.randomUUID();
        UUID quizId = UUID.randomUUID();
        Student student = Student.builder().id(studentId).fullName("Test Student").build();
        Subject subject = Subject.builder().id(UUID.randomUUID()).subjectName("Algorithms").build();
        Material material = Material.builder()
                .id(materialId)
                .student(student)
                .subject(subject)
                .title("Trees & Graphs Notes")
                .materialType(MaterialType.PDF)
                .processingStatus(ProcessingStatus.COMPLETED)
                .extractedText("Binary Search Tree allows O(log n) lookup when balanced. AVL trees rotate to stay balanced.")
                .build();

        String aiJson = """
                {
                  "questions": [
                    {
                      "id": 1,
                      "question": "What is the average lookup complexity in a balanced Binary Search Tree?",
                      "options": ["O(1)", "O(log n)", "O(n)", "O(n^2)"],
                      "correctOptionIndex": 1,
                      "explanation": "Balanced BST height is O(log n)."
                    },
                    {
                      "id": 2,
                      "question": "How do AVL trees maintain height balance?",
                      "options": ["Hashing", "Tree rotations", "Sorting", "BFS"],
                      "correctOptionIndex": 1,
                      "explanation": "Single and double rotations restore balance factor."
                    }
                  ]
                }
                """;

        when(studentRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(materialRepository.findByIdAndStudentId(materialId, studentId)).thenReturn(Optional.of(material));
        when(materialQuizRepository.findTopByMaterialIdAndStudentIdOrderByCreatedAtDesc(materialId, studentId))
                .thenReturn(Optional.empty());
        when(aiProviderGateway.complete(any())).thenReturn(new AiCompletion(aiJson, "groq", "llama-3.3-70b-versatile", 120L));
        when(materialQuizRepository.save(any(MaterialQuiz.class))).thenAnswer(inv -> {
            MaterialQuiz q = inv.getArgument(0);
            q.setId(quizId);
            return q;
        });

        MaterialQuizService service = new MaterialQuizService(
                materialQuizRepository, materialRepository, studentRepository, aiProviderGateway, objectMapper);

        MaterialQuizResponse generated = service.generateQuiz(
                studentId, materialId, GenerateMaterialQuizRequest.builder().questionCount(2).difficulty("MEDIUM").build());

        assertThat(generated.getQuestions()).hasSize(2);
        assertThat(generated.getTitle()).contains("Trees & Graphs Notes");

        MaterialQuiz savedEntity = MaterialQuiz.builder()
                .id(quizId)
                .material(material)
                .student(student)
                .title(generated.getTitle())
                .difficulty("MEDIUM")
                .quizQuestions(objectMapper.writeValueAsString(generated.getQuestions()))
                .totalQuestions(2)
                .attemptsCount(0)
                .build();
        when(materialQuizRepository.findByIdAndMaterialIdAndStudentId(quizId, materialId, studentId))
                .thenReturn(Optional.of(savedEntity));

        MaterialQuizResponse graded = service.submitQuiz(
                studentId, materialId, quizId, SubmitMaterialQuizRequest.builder()
                        .selectedAnswers(Map.of("1", 1, "2", 0))
                        .build());

        assertThat(graded.getLastScore()).isEqualTo(50);
        assertThat(graded.getCorrectCount()).isEqualTo(1);
        assertThat(graded.getAttemptsCount()).isEqualTo(1);
    }

    @Test
    void youtubeServiceDetectsIntentExtractsQueryAndParsesYtInitialData() {
        YouTubeRecommendationService yt = new YouTubeRecommendationService(objectMapper);

        assertThat(yt.shouldRecommendVideos("Can you recommend YouTube videos for AVL trees?", null)).isTrue();
        assertThat(yt.shouldRecommendVideos("What is my next exam?", null)).isFalse();
        assertThat(yt.shouldRecommendVideos("Explain heaps", Boolean.TRUE)).isTrue();
        assertThat(yt.shouldRecommendVideos("Watch tutorial", Boolean.FALSE)).isFalse();

        String query = yt.extractSearchQuery("Can you recommend YouTube videos for dynamic programming?", "Algorithms");
        assertThat(query).containsIgnoringCase("dynamic programming").containsIgnoringCase("Algorithms");

        String fakeHtml = """
                <html><script>var ytInitialData = {"contents":{"twoColumnSearchResultsRenderer":{"primaryContents":{"sectionListRenderer":{"contents":[{"itemSectionRenderer":{"contents":[{"videoRenderer":{"videoId":"abc123DEF45","title":{"runs":[{"text":"AVL Tree Rotations Explained"}]},"ownerText":{"runs":[{"text":"CS Lectures"}]},"lengthText":{"simpleText":"14:22"}}}]}}]}}}}};</script></html>
                """;
        String extracted = yt.extractYtInitialDataJson(fakeHtml);
        assertThat(extracted).contains("abc123DEF45");
    }

    @Test
    void studyRecommendationServiceCombinesFocusTopicsVideosAndMaterialQuizzes() {
        UUID studentId = UUID.randomUUID();
        UUID subId = UUID.randomUUID();
        UUID matId = UUID.randomUUID();

        Subject os = Subject.builder().id(subId).subjectName("Operating Systems").difficultyLevel(4).build();
        Exam exam = Exam.builder()
                .id(UUID.randomUUID())
                .subject(os)
                .examName("Midterm")
                .examDate(LocalDate.now().plusDays(4))
                .syllabusCovered("Process Scheduling, Deadlocks")
                .build();
        Material mat = Material.builder()
                .id(matId)
                .subject(os)
                .title("OS Deadlocks PDF")
                .processingStatus(ProcessingStatus.COMPLETED)
                .build();

        when(subjectRepository.findAllByStudentId(studentId)).thenReturn(List.of(os));
        when(examRepository.findUpcomingExams(any(), any())).thenReturn(List.of(exam));
        when(materialRepository.findAllByStudentIdOrderByCreatedAtDesc(studentId)).thenReturn(List.of(mat));
        when(materialQuizRepository.findAllByStudentIdOrderByCreatedAtDesc(studentId)).thenReturn(List.of());
        when(marksRepository.findAveragePercentageBySubject(studentId)).thenReturn(List.<Object[]>of(new Object[]{subId, 52.0}));

        YouTubeRecommendationService yt = mock(YouTubeRecommendationService.class);
        when(yt.searchVideos(any(), any(), any(), any(), anyInt())).thenReturn(List.of());

        StudyRecommendationService recService = new StudyRecommendationService(
                subjectRepository, examRepository, marksRepository, materialRepository, materialQuizRepository, yt, objectMapper);

        StudyRecommendationsResponse res = recService.getStudyRecommendations(studentId);
        assertThat(res.getFocusTopics()).isNotEmpty();
        assertThat(res.getFocusTopics().get(0).getTopic()).isEqualTo("Process Scheduling");
        assertThat(res.getMaterialQuizRecommendations()).hasSize(1);
        assertThat(res.getMaterialQuizRecommendations().get(0).isHasQuiz()).isFalse();
        assertThat(res.getSmartStudyActions()).isNotEmpty();
    }
}
