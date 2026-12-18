package com.aistudyplanner.controller;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class MaterialPartControllerTest {
    @Test
    void sequentialBytesAreIsolatedAndRemovedAfterCompletion() throws Exception {
        var controller = new MaterialPartController(null);
        UUID owner = UUID.randomUUID(), id = UUID.randomUUID();
        byte[] prefix = new byte[3 * 1024 * 1024];
        prefix[0] = 37;
        int total = prefix.length + 2;
        var start = new MockMultipartFile("file", "scan.pdf", "application/pdf", prefix);
        var end = new MockMultipartFile("file", "scan.pdf", "application/pdf", new byte[]{1, 2});
        try {
            assertNull(controller.accept(owner, id, 0, total, start));
            assertThrows(IllegalArgumentException.class, () -> controller.accept(UUID.randomUUID(), id, 1, total, end));
            assertThrows(IllegalArgumentException.class, () -> controller.accept(owner, UUID.randomUUID(), 1, total, end));
            assertThrows(IllegalArgumentException.class, () -> controller.accept(owner, id, 1, total + 1, end));
            byte[] result = controller.accept(owner, id, 1, total, end);
            assertEquals(total, result.length);
            assertEquals(37, result[0]);
            assertEquals(2, result[total - 1]);
            assertThrows(IllegalArgumentException.class, () -> controller.accept(owner, id, 1, total, end));
        } finally {
            controller.close();
        }
    }
}
