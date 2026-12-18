package com.aistudyplanner.controller;

import com.aistudyplanner.model.dto.response.ApiResponse;
import com.aistudyplanner.model.dto.response.StudyRecommendationsResponse;
import com.aistudyplanner.model.dto.response.VideoRecommendationDto;
import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.security.CurrentStudent;
import com.aistudyplanner.service.StudyRecommendationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/recommendations")
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
@Tag(name = "Study Recommendations", description = "Personalized YouTube lectures, material quizzes, and study actions")
public class StudyRecommendationController {

    private final StudyRecommendationService studyRecommendationService;

    @GetMapping("/study")
    @Operation(summary = "Get personalized study recommendations hub")
    public ResponseEntity<ApiResponse<StudyRecommendationsResponse>> getStudyRecommendations(
            @CurrentStudent Student student) {
        return ResponseEntity.ok(ApiResponse.success(
                studyRecommendationService.getStudyRecommendations(student.getId()),
                "Study recommendations generated successfully"
        ));
    }

    @GetMapping("/videos")
    @Operation(summary = "Search curated YouTube study videos by topic")
    public ResponseEntity<ApiResponse<List<VideoRecommendationDto>>> searchVideos(
            @CurrentStudent Student student,
            @RequestParam String query,
            @RequestParam(required = false) UUID subjectId) {
        return ResponseEntity.ok(ApiResponse.success(
                studyRecommendationService.searchVideosForTopic(student.getId(), query, subjectId),
                "Video recommendations fetched successfully"
        ));
    }
}
