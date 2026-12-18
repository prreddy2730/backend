package com.aistudyplanner.model.dto.request;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.*;
import lombok.*;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class SubjectRequest {

    @NotBlank(message = "Subject name must not be blank")
    private String subjectName;

    private String subjectCode;

    @Min(value = 1, message = "Credits must be at least 1")
    private Integer credits;

    @Min(1) @Max(5)
    private Integer difficultyLevel;

    private Integer semester;

    @Size(max = 20, message = "Color must be at most 20 characters")
    private String color;

    @Min(value = 0, message = "Target hours must be at least 0")
    @Max(value = 100, message = "Target hours cannot exceed 100")
    private Integer targetHours;

    @Size(max = 10000, message = "Syllabus must be under 10,000 characters")
    private String syllabus;

    private Boolean clearTargetHours;
}
