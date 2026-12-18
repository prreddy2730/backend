package com.aistudyplanner.controller;

import com.aistudyplanner.model.dto.response.ApiResponse;
import com.aistudyplanner.model.dto.response.CalendarSyncInfoResponse;
import com.aistudyplanner.model.dto.response.CalendarSyncInfoResponse.ReminderItem;
import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.security.CurrentStudent;
import com.aistudyplanner.service.CalendarSyncService;
import com.aistudyplanner.service.IcsCalendarService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/calendar")
@RequiredArgsConstructor
@Tag(name = "Calendar Sync & Reminders", description = "2-way Google Calendar / .ics live sync and study reminders")
public class CalendarSyncController {

    private final CalendarSyncService calendarSyncService;
    private final IcsCalendarService icsCalendarService;

    @GetMapping("/sync-info")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Get live .ics subscription feed URL, Google Calendar quick-add links, and reminders")
    public ResponseEntity<ApiResponse<CalendarSyncInfoResponse>> getSyncInfo(@CurrentStudent Student student) {
        return ResponseEntity.ok(ApiResponse.success(
                calendarSyncService.getSyncInfo(student.getId()),
                "Calendar sync status fetched"
        ));
    }

    @PostMapping("/token/rotate")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Rotate private .ics live feed token")
    public ResponseEntity<ApiResponse<Map<String, String>>> rotateToken(@CurrentStudent Student student) {
        String token = calendarSyncService.rotateSyncToken(student.getId());
        return ResponseEntity.ok(ApiResponse.success(
                Map.of("feedToken", token, "feedPath", "/api/calendar/feed/" + token + ".ics"),
                "Calendar feed token rotated"
        ));
    }

    @GetMapping(value = "/export.ics", produces = "text/calendar;charset=UTF-8")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Download combined study timetable + upcoming exams .ics file")
    public ResponseEntity<String> exportCombinedIcs(
            @CurrentStudent Student student,
            @RequestParam(required = false) String tz) {
        String ics = icsCalendarService.generateIcsForActiveTimetableAndExams(student.getId(), tz);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"study-planner-live.ics\"")
                .body(ics);
    }

    @GetMapping(value = "/feed/{token}", produces = "text/calendar;charset=UTF-8")
    @Operation(summary = "Public token-scoped RFC 5545 calendar subscription feed for Google Calendar & Apple iCal")
    public ResponseEntity<String> getLiveFeed(
            @PathVariable String token,
            @RequestParam(required = false) String tz) {
        String ics = calendarSyncService.generateFeedByToken(token, tz);
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-cache, max-age=300")
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"study-planner-live.ics\"")
                .body(ics);
    }

    @PostMapping("/import-ics")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Import/inspect Google Calendar .ics events for 2-way conflict & busy-block sync")
    public ResponseEntity<ApiResponse<List<Map<String, String>>>> importExternalIcs(
            @CurrentStudent Student student,
            @RequestBody ImportIcsRequest request) {
        return ResponseEntity.ok(ApiResponse.success(
                calendarSyncService.parseExternalIcsEvents(
                        student != null ? student.getId() : null,
                        request != null ? request.getIcsContent() : null),
                "External calendar events parsed"
        ));
    }

    @PostMapping("/reminders")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Create a local/synced study reminder")
    public ResponseEntity<ApiResponse<ReminderItem>> createReminder(
            @CurrentStudent Student student,
            @RequestBody CreateReminderRequest request) {
        return ResponseEntity.ok(ApiResponse.success(
                calendarSyncService.createReminder(
                        student.getId(),
                        request.getTitle(),
                        request.getReminderType(),
                        request.getRemindAt(),
                        request.getLeadMinutes(),
                        request.getNotes()
                ),
                "Reminder saved"
        ));
    }

    @PutMapping("/reminders/{id}")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Update or toggle a study reminder")
    public ResponseEntity<ApiResponse<ReminderItem>> updateReminder(
            @CurrentStudent Student student,
            @PathVariable UUID id,
            @RequestBody UpdateReminderRequest request) {
        return ResponseEntity.ok(ApiResponse.success(
                calendarSyncService.updateReminder(
                        student.getId(),
                        id,
                        request != null ? request.getTitle() : null,
                        request != null ? request.getReminderType() : null,
                        request != null ? request.getRemindAt() : null,
                        request != null ? request.getLeadMinutes() : null,
                        request != null ? request.getIsEnabled() : null,
                        request != null ? request.getNotes() : null
                ),
                "Reminder updated"
        ));
    }

    @DeleteMapping("/reminders/{id}")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Delete a study reminder")
    public ResponseEntity<Void> deleteReminder(
            @CurrentStudent Student student,
            @PathVariable UUID id) {
        calendarSyncService.deleteReminder(student.getId(), id);
        return ResponseEntity.noContent().build();
    }

    @Data
    public static class ImportIcsRequest {
        @NotBlank
        private String icsContent;
    }

    @Data
    public static class CreateReminderRequest {
        @NotBlank
        private String title;
        private String reminderType;
        private OffsetDateTime remindAt;
        private Integer leadMinutes;
        private String notes;
    }

    @Data
    public static class UpdateReminderRequest {
        private String title;
        private String reminderType;
        private OffsetDateTime remindAt;
        private Integer leadMinutes;
        private Boolean isEnabled;
        private String notes;
    }
}
