package com.aistudyplanner.model.dto.response;

import lombok.*;

import java.time.LocalDate;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ExamResponse {

    private UUID id;
    private UUID subjectId;
    private SubjectResponse subject;
    private String examName;
    private LocalDate examDate;
    private String examType;
    private String syllabusCovered;
    private String difficulty;
    private String notes;
    private long daysRemaining;
    private Boolean isCompleted;

    public UUID getSubjectId() {
        if (subjectId != null) {
            return subjectId;
        }
        return subject != null ? subject.getId() : null;
    }
}
