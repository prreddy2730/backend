package com.aistudyplanner.service;

import com.aistudyplanner.model.ProcessingStatus;
import com.aistudyplanner.model.entity.Material;
import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.model.entity.Subject;
import com.aistudyplanner.repository.MaterialRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MaterialTopicReaderTest {

    @Mock
    private MaterialRepository materialRepository;

    private ObjectMapper objectMapper;
    private MaterialTopicReader topicReader;

    private UUID studentId;
    private UUID subjectId;
    private Student student;
    private Subject subject;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        topicReader = new MaterialTopicReader(materialRepository, objectMapper);

        studentId = UUID.randomUUID();
        subjectId = UUID.randomUUID();
        student = Student.builder().id(studentId).fullName("Test Student").build();
        subject = Subject.builder().id(subjectId).subjectName("Data Structures").student(student).build();
    }

    @Test
    @DisplayName("canonicalTopicInventory extracts and normalizes topics from single material")
    void testCanonicalTopicInventory_SingleMaterial() throws Exception {
        List<Map<String, Object>> topicsList = List.of(
                Map.of("name", "1. Arrays & Linked Lists", "chapter", "Chapter 1 - Basics", "keywords", List.of("array", "pointer")),
                Map.of("name", "2. Stacks & Queues", "chapter", "Chapter 2 - Linear Data", "keywords", List.of("push", "pop", "fifo"))
        );

        Material material = Material.builder()
                .id(UUID.randomUUID())
                .student(student)
                .subject(subject)
                .title("DS Notes")
                .processingStatus(ProcessingStatus.COMPLETED)
                .extractedTopics(objectMapper.writeValueAsString(topicsList))
                .difficultyScore(70)
                .overallDifficulty("HARD")
                .build();

        when(materialRepository.findAllByStudentIdAndSubjectId(studentId, subjectId))
                .thenReturn(List.of(material));

        List<MaterialTopicReader.CanonicalTopic> inventory = topicReader.canonicalTopicInventory(studentId, subjectId);

        assertEquals(2, inventory.size());
        assertEquals("Arrays & Linked Lists", inventory.get(0).getTopicName());
        assertEquals("Chapter 1 - Basics", inventory.get(0).getChapter());
        assertEquals("Chapter 1 - Basics - Arrays & Linked Lists", inventory.get(0).getFullLabel());
        assertEquals(material.getId(), inventory.get(0).getMaterialId());
        assertEquals("DS Notes", inventory.get(0).getMaterialTitle());
        assertEquals(70, inventory.get(0).getDifficultyScore());

        assertEquals("Stacks & Queues", inventory.get(1).getTopicName());
    }

    @Test
    @DisplayName("canonicalTopicInventory deduplicates topics across multiple uploaded materials")
    void testCanonicalTopicInventory_DeduplicationAcrossMaterials() throws Exception {
        List<Map<String, Object>> mat1Topics = List.of(
                Map.of("name", "Graph Modeling", "chapter", "Unit 3", "keywords", List.of("graph", "nodes")),
                Map.of("name", "Graph Coloring", "chapter", "Unit 3", "keywords", List.of("chromatic", "color"))
        );
        List<Map<String, Object>> mat2Topics = List.of(
                Map.of("name", "Graph Modeling", "chapter", "Unit 3", "keywords", List.of("graph", "edges")),
                Map.of("name", "Constraint Satisfaction", "chapter", "Unit 4", "keywords", List.of("backtracking", "csp"))
        );

        Material mat1 = Material.builder()
                .id(UUID.randomUUID())
                .student(student)
                .subject(subject)
                .title("Lecture 1")
                .extractedTopics(objectMapper.writeValueAsString(mat1Topics))
                .build();

        Material mat2 = Material.builder()
                .id(UUID.randomUUID())
                .student(student)
                .subject(subject)
                .title("Lecture 2")
                .extractedTopics(objectMapper.writeValueAsString(mat2Topics))
                .build();

        when(materialRepository.findAllByStudentIdAndSubjectId(studentId, subjectId))
                .thenReturn(List.of(mat1, mat2));

        List<MaterialTopicReader.CanonicalTopic> inventory = topicReader.canonicalTopicInventory(studentId, subjectId);

        // Should have 3 unique topics (Graph Modeling deduplicated)
        assertEquals(3, inventory.size());
        assertEquals("Graph Modeling", inventory.get(0).getTopicName());
        assertEquals("Graph Coloring", inventory.get(1).getTopicName());
        assertEquals("Constraint Satisfaction", inventory.get(2).getTopicName());
    }

    @Test
    @DisplayName("canonicalTopicKey strips revision prefixes and chapter indicators for reliable matching")
    void testCanonicalTopicKey() {
        assertEquals("a search algorithm", MaterialTopicReader.canonicalTopicKey("Chapter 2 - A* Search Algorithm"));
        assertEquals("a search algorithm", MaterialTopicReader.canonicalTopicKey("Revision: Chapter 2 - A* Search Algorithm"));
        assertEquals("a search algorithm", MaterialTopicReader.canonicalTopicKey("Final revision: A* Search Algorithm"));
        assertEquals("a search algorithm", MaterialTopicReader.canonicalTopicKey("Practice: Unit 1 - A* Search Algorithm"));
        assertEquals("a search algorithm", MaterialTopicReader.canonicalTopicKey("Weak-area drill: A* Search Algorithm"));
    }

    @Test
    @DisplayName("resolveTopicDetail returns authentic material provenance when material exists")
    void testResolveTopicDetail_WithMaterial() throws Exception {
        List<Map<String, Object>> topicsList = List.of(
                Map.of("name", "Binary Search Trees", "chapter", "Trees", "keywords", List.of("bst", "tree", "traversal"))
        );

        UUID matId = UUID.randomUUID();
        Material material = Material.builder()
                .id(matId)
                .student(student)
                .subject(subject)
                .title("Advanced Trees PDF")
                .extractedTopics(objectMapper.writeValueAsString(topicsList))
                .overallDifficulty("MEDIUM")
                .difficultyScore(65)
                .build();

        when(materialRepository.findAllByStudentIdAndSubjectId(studentId, subjectId))
                .thenReturn(List.of(material));

        MaterialTopicReader.TopicDetail detail = topicReader.resolveTopicDetail(
                studentId, subjectId, "Revision: Trees - Binary Search Trees", "Data Structures");

        assertNotNull(detail);
        assertEquals(matId, detail.getMaterialId());
        assertEquals("Advanced Trees PDF", detail.getMaterialTitle());
        assertEquals("Trees", detail.getChapter());
        assertEquals("MEDIUM", detail.getDifficulty());
        assertEquals(65, detail.getDifficultyScore());
        assertFalse(detail.getWhatToStudy().isEmpty());
    }

    @Test
    @DisplayName("averageMaterialDifficulty calculates correct mean difficulty score")
    void testAverageMaterialDifficulty() {
        Material mat1 = Material.builder().id(UUID.randomUUID()).difficultyScore(60).build();
        Material mat2 = Material.builder().id(UUID.randomUUID()).difficultyScore(80).build();

        when(materialRepository.findAllByStudentIdAndSubjectId(studentId, subjectId))
                .thenReturn(List.of(mat1, mat2));

        OptionalDouble avg = topicReader.averageMaterialDifficulty(studentId, subjectId);
        assertTrue(avg.isPresent());
        assertEquals(70.0, avg.getAsDouble());
    }

    @Test
    @DisplayName("Mathematics.pdf extracted topics strictly preserve order, source page, and phase traceability")
    void testMathematicsPdf_PreservesOrderPagesAndPhases() throws Exception {
        List<Map<String, Object>> mathTopics = List.of(
                Map.of("name", "1. Sequences", "chapter", "Calculus I", "pageNumber", 12, "keywords", List.of("sequence", "arithmetic")),
                Map.of("name", "2. Series", "chapter", "Calculus I", "pageNumber", 18, "keywords", List.of("series", "geometric")),
                Map.of("name", "3. Limits", "chapter", "Calculus I", "pageNumber", 25, "keywords", List.of("limits", "epsilon")),
                Map.of("name", "4. Continuity", "chapter", "Calculus I", "pageNumber", 34, "keywords", List.of("continuity", "intervals")),
                Map.of("name", "5. Differentiation", "chapter", "Calculus I", "pageNumber", 42, "keywords", List.of("derivative", "chain rule"))
        );

        Material mathMaterial = Material.builder()
                .id(UUID.randomUUID())
                .student(student)
                .subject(subject)
                .title("MATHEMATICS.pdf")
                .extractedTopics(objectMapper.writeValueAsString(mathTopics))
                .difficultyScore(75)
                .overallDifficulty("HARD")
                .build();

        when(materialRepository.findAllByStudentIdAndSubjectId(studentId, subjectId))
                .thenReturn(List.of(mathMaterial));

        List<MaterialTopicReader.CanonicalTopic> inventory = topicReader.canonicalTopicInventory(studentId, subjectId);

        assertEquals(5, inventory.size());
        assertEquals("Sequences", inventory.get(0).getTopicName());
        assertEquals("Page 12", inventory.get(0).getSourcePage());
        assertEquals("MATHEMATICS.pdf", inventory.get(0).getMaterialTitle());

        assertEquals("Series", inventory.get(1).getTopicName());
        assertEquals("Page 18", inventory.get(1).getSourcePage());

        assertEquals("Limits", inventory.get(2).getTopicName());
        assertEquals("Page 25", inventory.get(2).getSourcePage());

        assertEquals("Continuity", inventory.get(3).getTopicName());
        assertEquals("Page 34", inventory.get(3).getSourcePage());

        assertEquals("Differentiation", inventory.get(4).getTopicName());
        assertEquals("Page 42", inventory.get(4).getSourcePage());

        // Resolve detail for LEARN slot
        MaterialTopicReader.TopicDetail learnDetail = topicReader.resolveTopicDetail(
                studentId, subjectId, "Calculus I - Sequences", "Mathematics");
        assertEquals("LEARN", learnDetail.getPhase());
        assertEquals("Page 12", learnDetail.getSourcePage());
        assertEquals("MATHEMATICS.pdf", learnDetail.getMaterialTitle());

        // Resolve detail for REVISE slot
        MaterialTopicReader.TopicDetail reviseDetail = topicReader.resolveTopicDetail(
                studentId, subjectId, "Revision: Calculus I - Sequences", "Mathematics");
        assertEquals("REVISE", reviseDetail.getPhase());

        // Resolve detail for FINAL_PREP slot
        MaterialTopicReader.TopicDetail finalDetail = topicReader.resolveTopicDetail(
                studentId, subjectId, "Final revision: Calculus I - Sequences", "Mathematics");
        assertEquals("FINAL_PREP", finalDetail.getPhase());
    }
}
