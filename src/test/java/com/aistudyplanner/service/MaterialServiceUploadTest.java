package com.aistudyplanner.service;

import com.aistudyplanner.model.MaterialType;
import com.aistudyplanner.model.ProcessingStatus;
import com.aistudyplanner.model.dto.response.MaterialResponse;
import com.aistudyplanner.model.entity.Material;
import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.repository.MaterialRepository;
import com.aistudyplanner.repository.StudentRepository;
import com.aistudyplanner.repository.SubjectRepository;
import com.aistudyplanner.service.nlp.DocumentIntelligenceService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Material Upload Format & PPTX Extraction Tests")
class MaterialServiceUploadTest {

    @Mock private MaterialRepository materialRepository;
    @Mock private SubjectRepository subjectRepository;
    @Mock private StudentRepository studentRepository;
    @Mock private GroqService groqService;
    @Mock private StorageService storageService;
    @Mock private DocumentIntelligenceService documentIntelligenceService;

    @InjectMocks
    private MaterialService materialService;

    @Test
    @DisplayName("Accepts PPTX/PPT slides, Markdown, CSV, Windows ZIP, and generic octet-stream with known extension")
    void acceptsExpandedStudyFormatsAndGenericOctetStream() {
        UUID studentId = UUID.randomUUID();
        Student student = Student.builder().id(studentId).fullName("Upload Student").build();
        when(studentRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(storageService.upload(eq("materials"), anyString(), any(byte[].class), anyString()))
                .thenAnswer(inv -> "https://storage.example.com/" + inv.getArgument(1));
        when(materialRepository.save(any(Material.class))).thenAnswer(inv -> {
            Material m = inv.getArgument(0);
            m.setId(UUID.randomUUID());
            m.setProcessingStatus(ProcessingStatus.PENDING);
            return m;
        });

        String[][] cases = {
                {"lecture-slides.pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation", "NOTES", "pptx"},
                {"syllabus.ppt", "application/vnd.ms-powerpoint", "NOTES", "application/vnd.ms-powerpoint"},
                {"sheet.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "NOTES", "xlsx"},
                {"summary.md", "application/octet-stream", "NOTES", "text/markdown"},
                {"dataset.csv", "text/csv; charset=utf-8", "NOTES", "text/csv"},
                {"archive.zip", "application/x-zip-compressed", "NOTES", "application/x-zip-compressed"},
                {"chapter1.pdf", "application/octet-stream", "PDF", "application/pdf"}
        };

        for (String[] tc : cases) {
            MockMultipartFile file = new MockMultipartFile("file", tc[0], tc[1], "sample content".getBytes(StandardCharsets.UTF_8));
            MaterialResponse response = materialService.uploadMaterial(studentId, file, tc[0], null, null);
            assertNotNull(response.getId(), "Expected upload to succeed for " + tc[0]);
            assertEquals(MaterialType.valueOf(tc[2]), response.getMaterialType(), "Unexpected MaterialType for " + tc[0]);
            assertEquals(tc[3], response.getFileType(), "Unexpected persisted fileType for " + tc[0]);
            assertTrue(response.getFileType().length() <= 50, "file_type must fit VARCHAR(50) for " + tc[0]);
        }
    }

    @Test
    @DisplayName("Rejects disallowed executable uploads with informative format list")
    void rejectsExecutableFiles() {
        UUID studentId = UUID.randomUUID();
        MockMultipartFile exe = new MockMultipartFile("file", "payload.exe", "application/x-msdownload", "MZ".getBytes(StandardCharsets.UTF_8));
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> materialService.uploadMaterial(studentId, exe, "payload", null, null));
        assertTrue(ex.getMessage().contains("PPTX"));
    }

    @Test
    @DisplayName("Extracts slide text cleanly from PPTX zip archive without external OOXML parser")
    void extractsPptxSlideText() throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(baos)) {
            zip.putNextEntry(new ZipEntry("ppt/slides/slide1.xml"));
            zip.write("<p:sld><a:p><a:r><a:t>Chain Rule Derivatives</a:t></a:r></a:p><a:p><a:r><a:t>Practice Set 2</a:t></a:r></a:p></p:sld>"
                    .getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        DocumentIntelligenceService svc = new DocumentIntelligenceService(
                null, null, null, null, null, null, null, null, null, null);
        String extracted = svc.extractTextFromPptxBytes(baos.toByteArray());
        assertTrue(extracted.contains("Chain Rule Derivatives"));
        assertTrue(extracted.contains("Practice Set 2"));
    }
}
