package com.aistudyplanner.controller;

import com.aistudyplanner.model.dto.response.ApiResponse;
import com.aistudyplanner.model.dto.response.FocusAnalyticsResponse;
import com.aistudyplanner.model.dto.response.FocusAnalyticsResponse.FocusSessionItem;
import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.security.CurrentStudent;
import com.aistudyplanner.service.FocusSessionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/focus")
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
@Tag(name = "Pomodoro Focus & Analytics", description = "Smart Pomodoro deep-focus session logging & break analytics")
public class FocusSessionController {

    private final FocusSessionService focusSessionService;

    @PostMapping("/sessions")
    @Operation(summary = "Log a completed Pomodoro or deep-focus block and sync study streak")
    public ResponseEntity<ApiResponse<FocusSessionItem>> logSession(
            @CurrentStudent Student student,
            @RequestBody LogFocusRequest request) {
        FocusSessionItem item = focusSessionService.logFocusSession(
                student.getId(),
                request.getSubjectId(),
                request.getTimetableSlotId(),
                request.getTopic(),
                request.getMode(),
                request.getFocusMinutes(),
                request.getBreakMinutes(),
                request.getCompletedBlocks(),
                request.getDistractionCount(),
                request.getSoundscape(),
                request.getCompleted()
        );
        return ResponseEntity.ok(ApiResponse.success(item, "Focus session recorded"));
    }

    @GetMapping("/analytics")
    @Operation(summary = "Get deep-focus, break, distraction, and soundscape analytics")
    public ResponseEntity<ApiResponse<FocusAnalyticsResponse>> getAnalytics(@CurrentStudent Student student) {
        return ResponseEntity.ok(ApiResponse.success(
                focusSessionService.getAnalytics(student.getId()),
                "Focus analytics fetched"
        ));
    }

    @PutMapping("/sessions/{sessionId}")
    @Operation(summary = "Update a logged focus session")
    public ResponseEntity<ApiResponse<FocusSessionItem>> updateSession(
            @CurrentStudent Student student,
            @PathVariable UUID sessionId,
            @RequestBody LogFocusRequest request) {
        FocusSessionItem updated = focusSessionService.updateFocusSession(
                student.getId(),
                sessionId,
                request != null ? request.getTopic() : null,
                request != null ? request.getMode() : null,
                request != null ? request.getFocusMinutes() : null,
                request != null ? request.getBreakMinutes() : null,
                request != null ? request.getDistractionCount() : null
        );
        return ResponseEntity.ok(ApiResponse.success(updated, "Focus session updated"));
    }

    @DeleteMapping("/sessions/{sessionId}")
    @Operation(summary = "Delete a logged focus session")
    public ResponseEntity<Void> deleteSession(
            @CurrentStudent Student student,
            @PathVariable UUID sessionId) {
        focusSessionService.deleteFocusSession(student.getId(), sessionId);
        return ResponseEntity.noContent().build();
    }

    @Data
    public static class LogFocusRequest {
        private UUID subjectId;
        private UUID timetableSlotId;
        private String topic;
        private String mode;
        private Integer focusMinutes;
        private Integer breakMinutes;
        private Integer completedBlocks;
        private Integer distractionCount;
        private String soundscape;
        private Boolean completed;
    }
}
