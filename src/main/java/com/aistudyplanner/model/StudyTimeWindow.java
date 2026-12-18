package com.aistudyplanner.model;

import java.time.Duration;
import java.time.LocalTime;

/** Legacy named windows are retained for profiles saved before custom start times. */
public enum StudyTimeWindow {
    MORNING(LocalTime.of(6, 0), LocalTime.of(12, 0)),
    AFTERNOON(LocalTime.of(12, 0), LocalTime.of(17, 0)),
    EVENING(LocalTime.of(17, 0), LocalTime.of(21, 0)),
    LATE_NIGHT(LocalTime.of(21, 0), LocalTime.of(23, 59));

    /** A concrete same-day window, including the exact minute selected in Settings. */
    public record Schedule(String name, LocalTime start, LocalTime end, String label) {
        public LocalTime getStartTime() { return start; }
        public LocalTime getEndTime() { return end; }
        public String getLabel() { return label; }
        public int getWindowMinutes() { return (int) Duration.between(start, end).toMinutes(); }
    }

    public static boolean isClock(String value) {
        return value != null && value.matches("(?:[01][0-9]|2[0-3]):[0-5][0-9]");
    }

    public static Schedule resolve(String value) {
        if (isClock(value)) {
            return new Schedule(value, LocalTime.parse(value), LocalTime.of(23, 59), "Custom start");
        }
        StudyTimeWindow preset = fromSetting(value);
        return new Schedule(preset.name(), preset.startTime, preset.endTime, preset.getLabel());
    }

    private final LocalTime startTime;
    private final LocalTime endTime;

    StudyTimeWindow(LocalTime startTime, LocalTime endTime) {
        this.startTime = startTime;
        this.endTime = endTime;
    }

    public LocalTime getStartTime() {
        return startTime;
    }

    public LocalTime getEndTime() {
        return endTime;
    }

    /** Length of the study window in minutes. */
    public int getWindowMinutes() {
        return (int) Duration.between(startTime, endTime).toMinutes();
    }

    /** Human-readable name for use in explanations shown to the student, e.g. {@code "Late night"}. */
    public String getLabel() {
        String lower = name().toLowerCase().replace('_', ' ');
        return Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
    }

    /**
     * Resolve a stored preference into a window. Accepts either the enum name ("EVENING") that the
     * Settings UI now persists, or the older human label ("Evening (5 PM - 9 PM)") for resilience.
     * Falls back to {@link #EVENING} when the value is null, blank, or unrecognised.
     */
    public static StudyTimeWindow fromSetting(String raw) {
        if (raw == null || raw.isBlank()) {
            return EVENING;
        }
        String normalized = raw.trim().toUpperCase();
        for (StudyTimeWindow window : values()) {
            if (window.name().equals(normalized)) {
                return window;
            }
        }
        // Human-label fallback (matches the leading keyword of the Settings dropdown options).
        if (normalized.startsWith("MORNING")) return MORNING;
        if (normalized.startsWith("AFTERNOON")) return AFTERNOON;
        if (normalized.startsWith("EVENING")) return EVENING;
        if (normalized.startsWith("LATE") || normalized.startsWith("NIGHT")) return LATE_NIGHT;
        return EVENING;
    }
}
