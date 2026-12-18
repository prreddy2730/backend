package com.aistudyplanner.controller;

import com.aistudyplanner.model.dto.response.ApiResponse;
import com.aistudyplanner.model.dto.response.MockExamResponse;
import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.security.CurrentStudent;
import com.aistudyplanner.service.MockExamService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/mock-exams")
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
@Tag(name = "Mock Exam Simulator", description = "Timed, syllabus-weighted practice exams with section breakdown & diagnosis")
public class MockExamController {

    private final MockExamService mockExamService;

    @PostMapping("/generate")
    @Operation(summary = "Generate a timed syllabus-weighted mock exam paper")
    public ResponseEntity<ApiResponse<MockExamResponse>> generate(
            @CurrentStudent Student student,
            @RequestBody(required = false) GenerateMockExamRequest request) {
        return ResponseEntity.ok(ApiResponse.success(
                mockExamService.generateMockExam(
                        student.getId(),
                        request != null ? request.getExamId() : null,
                        request != null ? request.getSubjectId() : null,
                        request != null ? request.getDurationMinutes() : null,
                        request != null ? request.getQuestionCount() : null,
                        request != null ? request.getSyllabusTopics() : null
                ),
                "Mock exam paper generated"
        ));
    }

    @GetMapping
    @Operation(summary = "List generated & completed mock exams")
    public ResponseEntity<ApiResponse<List<MockExamResponse>>> list(@CurrentStudent Student student) {
        return ResponseEntity.ok(ApiResponse.success(
                mockExamService.listMockExams(student.getId()),
                "Mock exams fetched"
        ));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get a specific mock exam")
    public ResponseEntity<ApiResponse<MockExamResponse>> getOne(
            @CurrentStudent Student student,
            @PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.success(
                mockExamService.getMockExam(student.getId(), id),
                "Mock exam fetched"
        ));
    }

    @PutMapping("/{id}")
    @Operation(summary = "Update mock exam title or syllabus topics")
    public ResponseEntity<ApiResponse<MockExamResponse>> update(
            @CurrentStudent Student student,
            @PathVariable UUID id,
            @RequestBody UpdateMockExamRequest request) {
        return ResponseEntity.ok(ApiResponse.success(
                mockExamService.updateMockExam(
                        student.getId(),
                        id,
                        request != null ? request.getTitle() : null,
                        request != null ? request.getSyllabusTopics() : null
                ),
                "Mock exam updated"
        ));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Delete a mock exam")
    public ResponseEntity<Void> delete(
            @CurrentStudent Student student,
            @PathVariable UUID id) {
        mockExamService.deleteMockExam(student.getId(), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/submit")
    @Operation(summary = "Submit mock exam answers for server-side grading, section breakdown, and weak-topic diagnosis")
    public ResponseEntity<ApiResponse<MockExamResponse>> submit(
            @CurrentStudent Student student,
            @PathVariable UUID id,
            @RequestBody SubmitMockExamRequest request) {
        return ResponseEntity.ok(ApiResponse.success(
                mockExamService.submitMockExam(
                        student.getId(),
                        id,
                        request != null ? request.getAnswers() : null,
                        request != null ? request.getTimeSpentSeconds() : 0
                ),
                "Mock exam graded successfully"
        ));
    }

    @Data
    public static class GenerateMockExamRequest {
        private UUID examId;
        private UUID subjectId;
        private Integer durationMinutes;
        private Integer questionCount;
        private String syllabusTopics;
    }

    @Data
    public static class SubmitMockExamRequest {
        private Map<String, Integer> answers;
        private Integer timeSpentSeconds;
    }

    @Data
    public static class UpdateMockExamRequest {
        private String title;
        private String syllabusTopics;
    }
}
