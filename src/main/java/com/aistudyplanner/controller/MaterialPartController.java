package com.aistudyplanner.controller;

import com.aistudyplanner.model.dto.response.ApiResponse;
import com.aistudyplanner.model.dto.response.MaterialResponse;
import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.security.CurrentStudent;
import com.aistudyplanner.service.MaterialService;
import com.aistudyplanner.util.Constants;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

/** Keep browser requests below the hosting proxy's body limit. Only complete files enter storage. */
@RestController
@RequestMapping("/api/materials")
@RequiredArgsConstructor
public class MaterialPartController {
    private final MaterialService materials;
    private static final int PART_BYTES = 3 * 1024 * 1024;
    private record Pending(UUID id, Path path, long total, Instant expires) {}
    private final Map<UUID, Pending> pending = new HashMap<>();

    @PostMapping(value = "/upload-part", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<MaterialResponse>> upload(
            @CurrentStudent Student student, @RequestParam("file") MultipartFile part,
            @RequestParam UUID uploadId, @RequestParam int index, @RequestParam long total,
            @RequestParam String title, @RequestParam(required = false) UUID subjectId,
            @RequestParam(required = false) String textPreview) throws IOException {
        byte[] bytes = accept(student.getId(), uploadId, index, total, part);
        if (bytes == null) return ResponseEntity.accepted().build();
        var saved = materials.uploadBytes(student.getId(), part.getOriginalFilename(), part.getContentType(),
                bytes, title, subjectId, textPreview);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(saved, "File uploaded"));
    }

    // One in-progress file per account on this backend instance. Client paths are never used.
    synchronized byte[] accept(UUID owner, UUID id, int index, long total, MultipartFile part) throws IOException {
        long offset = (long) index * PART_BYTES;
        if (index < 0 || total <= PART_BYTES || total > Constants.MAX_FILE_SIZE_BYTES || offset >= total
                || part.getSize() != Math.min(PART_BYTES, total - offset)
                || part.getOriginalFilename() == null || part.getOriginalFilename().isBlank()) {
            throw new IllegalArgumentException("Invalid upload part. Select the file again.");
        }
        if (index == 0) {
            discard(owner);
            pending.put(owner, new Pending(id, Files.createTempFile("planner-", ".part"), total,
                    Instant.now().plusSeconds(900)));
        }
        Pending entry = pending.get(owner);
        if (entry == null || !entry.id().equals(id) || entry.total() != total || Files.size(entry.path()) != offset)
            throw new IllegalArgumentException("Upload interrupted. Select the file again.");
        try {
            Files.write(entry.path(), part.getBytes(), StandardOpenOption.APPEND);
            if (offset + part.getSize() < total) return null;
            byte[] result = Files.readAllBytes(entry.path());
            discard(owner);
            return result;
        } catch (IOException failure) {
            discard(owner);
            throw failure;
        }
    }

    private void discard(UUID owner) throws IOException {
        Pending entry = pending.get(owner);
        if (entry != null) {
            Files.deleteIfExists(entry.path());
            pending.remove(owner);
        }
    }

    @Scheduled(fixedDelay = 300000)
    public synchronized void expire() throws IOException {
        for (UUID owner : List.copyOf(pending.keySet()))
            if (pending.get(owner).expires().isBefore(Instant.now())) discard(owner);
    }

    @PreDestroy
    public synchronized void close() throws IOException {
        for (UUID owner : List.copyOf(pending.keySet())) discard(owner);
    }
}
