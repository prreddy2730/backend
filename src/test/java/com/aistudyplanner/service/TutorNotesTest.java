package com.aistudyplanner.service;

import com.aistudyplanner.model.entity.Material;
import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.service.nlp.DocumentIntelligenceService;
import org.apache.pdfbox.pdmodel.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.test.util.ReflectionTestUtils;

import javax.imageio.ImageIO;
import java.io.*;
import java.nio.file.Path;
import java.util.Base64;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TutorNotesTest {
    private final Material file = Material.builder().title("My Notes").fileName("notes.pdf").build();
    private final DocumentIntelligenceService files = mock(DocumentIntelligenceService.class);

    @Test
    void scansHaveExactCoverageAndBoundedImages() throws Exception {
        try (var doc = new PDDocument(); var out = new ByteArrayOutputStream()) {
            for (int i = 0; i < 7; i++) {
                var page = new PDPage();
                doc.addPage(page);
                try (var ink = new PDPageContentStream(doc, page)) {
                    ink.addRect(100, 100, 40, 60);
                    ink.fill();
                }
            }
            doc.save(out);
            when(files.readMaterial(file)).thenReturn(out.toByteArray());
        }
        var sample = TutorNotes.read(file, "Summary", files);
        assertEquals("Sampled pages 1, 3, 5, 7 of 7", sample.scope());
        assertNotNull(sample.jpeg());
        assertEquals("Pages 2, 3, 4 of 7", TutorNotes.read(file, "Explain pages 2–4", files).scope());
        assertNotNull(TutorNotes.read(file, "Page 8", files).problem());
        assertNotNull(TutorNotes.read(file, "pages 1-5", files).problem());
        var detail = TutorNotes.read(file, "Page 2", files);
        assertEquals("Page 2 of 7 only", detail.scope());
        var image = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(detail.jpeg())));
        assertTrue(image.getHeight() <= 1700);
        assertTrue((image.getRGB(image.getWidth()/5, image.getHeight()*84/100) & 255) < 100);
    }

    @Test
    void latePassagesAndExplicitPagesAreSearchable() {
        file.setExtractedText("--- [Page 1] ---\n" + "unrelated text ".repeat(3000)
                + "\n--- [Page 2] ---\nBinomial variance np(1-p)");
        assertTrue(TutorNotes.read(file, "Explain variance", files).source().contains("np(1-p)"));
        assertFalse(TutorNotes.read(file, "page 2", files).source().contains("unrelated"));
        assertNotNull(TutorNotes.read(file, "page 3", files).problem());
    }

    @Test
    @EnabledIfSystemProperty(named = "planner.notes.test.file", matches = ".+")
    void readLocalScanThroughOwnedStorageWithoutNetwork() throws Exception {
        Path path = Path.of(System.getProperty("planner.notes.test.file"));
        var owner = UUID.fromString(path.getParent().getFileName().toString());
        var storage = new StorageService();
        ReflectionTestUtils.setField(storage, "localDir", path.getParent().getParent().getParent().toString());
        var local = new DocumentIntelligenceService(null, storage, null, null, null, null, null, null, null, null);
        file.setFileUrl("/api/files/materials/" + owner + "/" + path.getFileName());
        file.setStudent(Student.builder().id(UUID.randomUUID()).build());
        assertNull(local.readMaterial(file));
        file.setStudent(Student.builder().id(owner).build());
        var summary = TutorNotes.read(file, "Summarize my notes", local);
        assertNull(summary.problem());
        assertNotNull(summary.jpeg());
        var page = TutorNotes.read(file, "Explain page 37", local);
        assertNull(page.problem());
        assertTrue(page.scope().startsWith("Page 37 of "));
        assertNotEquals(page.jpeg(), summary.jpeg());
        assertNotNull(ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(page.jpeg()))));
    }
}
