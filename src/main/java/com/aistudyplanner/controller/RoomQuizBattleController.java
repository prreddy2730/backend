package com.aistudyplanner.controller;

import com.aistudyplanner.model.dto.response.ApiResponse;
import com.aistudyplanner.model.dto.response.RoomQuizBattleResponse;
import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.security.CurrentStudent;
import com.aistudyplanner.service.RoomQuizBattleService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/study-rooms/{code}/battle")
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
@Tag(name = "Study Room Battles", description = "Live synchronized quiz battles inside collaborative study rooms")
public class RoomQuizBattleController {

    private final RoomQuizBattleService battleService;

    @PostMapping
    @Operation(summary = "Launch a synchronized 5-question Quiz Battle for all members in the study room")
    public ResponseEntity<ApiResponse<RoomQuizBattleResponse>> launchBattle(
            @CurrentStudent Student student,
            @PathVariable String code,
            @RequestBody(required = false) LaunchBattleRequest request) {
        UUID materialId = request != null ? request.getMaterialId() : null;
        String topic = request != null ? request.getTopic() : null;
        return ResponseEntity.ok(ApiResponse.success(
                battleService.launchBattle(student.getId(), code, materialId, topic),
                "Quiz Battle launched"
        ));
    }

    @GetMapping
    @Operation(summary = "Get active/latest Quiz Battle and live score leaderboard")
    public ResponseEntity<ApiResponse<RoomQuizBattleResponse>> getBattle(
            @CurrentStudent Student student,
            @PathVariable String code) {
        return ResponseEntity.ok(ApiResponse.success(
                battleService.getLatestBattle(student.getId(), code),
                "Quiz Battle status fetched"
        ));
    }

    @PostMapping("/{battleId}/submit")
    @Operation(summary = "Submit answers for the synchronized Quiz Battle and update leaderboard")
    public ResponseEntity<ApiResponse<RoomQuizBattleResponse>> submitBattle(
            @CurrentStudent Student student,
            @PathVariable String code,
            @PathVariable UUID battleId,
            @RequestBody SubmitBattleRequest request) {
        return ResponseEntity.ok(ApiResponse.success(
                battleService.submitAnswers(
                        student.getId(),
                        code,
                        battleId,
                        request != null ? request.getSelectedAnswers() : null,
                        request != null ? request.getTimeTakenSeconds() : 0
                ),
                "Battle score submitted"
        ));
    }

    @DeleteMapping("/{battleId}")
    @Operation(summary = "Delete a Quiz Battle from the study room")
    public ResponseEntity<Void> deleteBattle(
            @CurrentStudent Student student,
            @PathVariable String code,
            @PathVariable UUID battleId) {
        battleService.deleteBattle(student.getId(), code, battleId);
        return ResponseEntity.noContent().build();
    }

    @Data
    public static class LaunchBattleRequest {
        private UUID materialId;
        private String topic;
    }

    @Data
    public static class SubmitBattleRequest {
        private Map<String, Integer> selectedAnswers;
        private Integer timeTakenSeconds;
    }
}
