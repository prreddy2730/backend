package com.aistudyplanner.model.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CalendarSyncInfoResponse {
    private String feedToken;
    private String feedPath;
    private int activeSlotsCount;
    private int upcomingExamsCount;
    private List<GoogleQuickEvent> upcomingGoogleEvents;
    private List<ReminderItem> reminders;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class GoogleQuickEvent {
        private String id;
        private String title;
        private String type; // SLOT, EXAM
        private String startLabel;
        private String googleCalendarUrl;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ReminderItem {
        private UUID id;
        private String title;
        private String reminderType;
        private OffsetDateTime remindAt;
        private Integer leadMinutes;
        private Boolean isEnabled;
        private String notes;
    }
}
