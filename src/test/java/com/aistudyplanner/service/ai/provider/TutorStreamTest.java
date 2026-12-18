package com.aistudyplanner.service.ai.provider;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import com.aistudyplanner.service.ai.AiProviderCallException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TutorStreamTest {
    final List<String> chunks = new ArrayList<>();
    String read(String body) throws IOException {
        return TutorStream.read(new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)),
                new ObjectMapper(), "test", chunks::add);
    }
    @Test void openAiStyle() throws IOException {
        var reply = read("""
            data: {"choices":[{"delta":{"reasoning":"private"}}]}
            data: {"choices":[{"delta":{"content":"Study "}}]}
            data: {"choices":[{"delta":{"content":"π"}}]}
            data: [DONE]
            """);
        assertEquals(List.of("Study ", "π"), chunks);
        assertEquals("Study π", reply);
    }
    @Test void messagesStyle() throws IOException {
        assertEquals("Answer", read("""
            event: content_block_delta
            data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"Answer"}}
            data: {"type":"message_stop"}
            """));
    }
    @Test void truncatedOrEmptyReplyIsNeverFinal() {
        assertThrows(AiProviderCallException.class, () -> read("data: [DONE]\n"));
        assertThrows(AiProviderCallException.class, () -> read("data: {\"choices\":[{\"delta\":{\"content\":\"half\"}}]}\n"));
    }
}
