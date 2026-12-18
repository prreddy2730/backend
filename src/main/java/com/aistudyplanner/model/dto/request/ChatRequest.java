package com.aistudyplanner.model.dto.request;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotBlank;
import lombok.*;

import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ChatRequest {

    @NotBlank(message = "Message must not be blank")
    private String message;

    private String sessionId;

    private UUID materialId;

    private String currentScreen;

    private UUID subjectId;

    private UUID examId;

    private UUID slotId;

    private Boolean includeVideos;

    private Boolean voiceMode;
}
