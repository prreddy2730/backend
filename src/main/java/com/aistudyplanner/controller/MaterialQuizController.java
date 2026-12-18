package com.aistudyplanner.controller;

import com.aistudyplanner.model.dto.request.GenerateMaterialQuizRequest;
import com.aistudyplanner.model.dto.request.SubmitMaterialQuizRequest;
import com.aistudyplanner.model.dto.response.ApiResponse;
import com.aistudyplanner.model.dto.response.MaterialQuizResponse;
import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.security.CurrentStudent;
import com.aistudyplanner.service.MaterialQuizService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/materials/{materialId}/quiz")
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
@Tag(name = "Material Quiz", description = "Interactive Quizzes Generated from Uploaded Study Materials")
public class MaterialQuizController {

    private final MaterialQuizService materialQuizService;

    @GetMapping
    @Operation(summary = "Get the latest interactive quiz for a material or optionally auto-generate one")
    public ResponseEntity<ApiResponse<MaterialQuizResponse>> getMaterialQuiz(
            @CurrentStudent Student student,
            @PathVariable UUID materialId,
            @RequestParam(defaultValue = "false") boolean autoGenerate) {
        MaterialQuizResponse quiz = materialQuizService.getLatestOrGenerateQuiz(student.getId(), materialId, autoGenerate);
        return ResponseEntity.ok(ApiResponse.success(
                quiz,
                quiz != null ? "Material quiz fetched successfully" : "No quiz generated yet for this material"
        ));
    }

    @PostMapping
    @Operation(summary = "Generate an interactive quiz directly from an uploaded study material")
    public ResponseEntity<ApiResponse<MaterialQuizResponse>> generateMaterialQuiz(
            @CurrentStudent Student student,
            @PathVariable UUID materialId,
            @RequestBody(required = false) GenerateMaterialQuizRequest request) {
        MaterialQuizResponse quiz = materialQuizService.generateQuiz(student.getId(), materialId, request);
        return ResponseEntity.ok(ApiResponse.success(quiz, "Interactive quiz created from material"));
    }

    @PostMapping("/{quizId}/submit")
    @Operation(summary = "Submit and grade a material quiz attempt server-side")
    public ResponseEntity<ApiResponse<MaterialQuizResponse>> submitMaterialQuiz(
            @CurrentStudent Student student,
            @PathVariable UUID materialId,
            @PathVariable UUID quizId,
            @Valid @RequestBody SubmitMaterialQuizRequest request) {
        MaterialQuizResponse graded = materialQuizService.submitQuiz(student.getId(), materialId, quizId, request);
        return ResponseEntity.ok(ApiResponse.success(graded, "Quiz graded successfully"));
    }

    @DeleteMapping("/{quizId}")
    @Operation(summary = "Delete a generated quiz for a material")
    public ResponseEntity<Void> deleteMaterialQuiz(
            @CurrentStudent Student student,
            @PathVariable UUID materialId,
            @PathVariable UUID quizId) {
        materialQuizService.deleteQuiz(student.getId(), materialId, quizId);
        return ResponseEntity.noContent().build();
    }
}
