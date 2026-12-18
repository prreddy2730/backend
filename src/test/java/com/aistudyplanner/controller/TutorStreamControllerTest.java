package com.aistudyplanner.controller;

import com.aistudyplanner.model.dto.request.ChatRequest;
import com.aistudyplanner.model.dto.response.AiChatResponse;
import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.service.AiAssistantService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TutorStreamControllerTest {
    private final AiAssistantService service = mock(AiAssistantService.class);
    private final AiAssistantController controller = new AiAssistantController(service, null, null, null);
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private final ChatRequest request = ChatRequest.builder().message("Explain π").build();
    private final Student student = Student.builder().id(UUID.randomUUID()).build();

    @Test void sendsDeltasBeforeTheSavedAnswerAndKeepsItsDate() throws Exception {
        when(service.chat(eq(student.getId()), eq(request), any())).thenAnswer(call -> {
            Consumer<String> send = call.getArgument(2);
            send.accept("π\n");
            assertTrue(response.isCommitted());
            assertEquals("{\"delta\":\"π\\n\"}\n", response.getContentAsString());
            return AiChatResponse.builder().reply("π\n").sessionId("session")
                    .timestamp(OffsetDateTime.parse("2026-12-15T10:00:00Z")).build();
        });
        controller.streamChat(student, request, response);
        var answer = new ObjectMapper().readTree(response.getContentAsString().split("\n")[1]).path("data");
        assertEquals("π\n", answer.path("reply").asText());
        assertEquals("2026-12-15T10:00:00Z", answer.path("timestamp").asText());
    }

    @Test void neverLabelsAPartialReplyAsComplete() throws Exception {
        when(service.chat(eq(student.getId()), eq(request), any())).thenAnswer(call -> {
            Consumer<String> send = call.getArgument(2);
            send.accept("Only part");
            throw new IllegalStateException("internal details");
        });
        controller.streamChat(student, request, response);
        assertEquals("{\"delta\":\"Only part\"}\n{\"error\":\"Response interrupted\"}\n", response.getContentAsString());
    }
}
