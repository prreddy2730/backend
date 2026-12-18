package com.aistudyplanner.controller;

import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.security.CurrentStudent;
import com.aistudyplanner.service.StorageService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

/**
 * Serves files stored on the local filesystem (i.e. when Supabase Storage is not configured).
 *
 * <p>The browser reaches this through the Next.js API proxy, which attaches the httpOnly auth
 * cookie as a Bearer token, so requests are authenticated like any other {@code /api/**} call.
 * Access is restricted to the student whose ID owns the object path prefix.
 * When Supabase is configured, files are served by Supabase directly and this controller is unused.
 */
@RestController
@RequestMapping("/api/files")
@RequiredArgsConstructor
@Slf4j
@PreAuthorize("isAuthenticated()")
public class FileController {

    private static final Set<String> ALLOWED_BUCKETS = Set.of("materials", "avatars", "evidence");

    private final StorageService storageService;

    @GetMapping("/{bucket}/**")
    public ResponseEntity<Resource> serve(
            @CurrentStudent Student student,
            @PathVariable String bucket,
            HttpServletRequest request) {
        if (student == null || student.getId() == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (!ALLOWED_BUCKETS.contains(bucket)) {
            return ResponseEntity.notFound().build();
        }

        String uri = URLDecoder.decode(request.getRequestURI(), StandardCharsets.UTF_8);
        String prefix = "/api/files/" + bucket + "/";
        int idx = uri.indexOf(prefix);
        if (idx < 0) {
            return ResponseEntity.notFound().build();
        }
        String objectPath = uri.substring(idx + prefix.length()).replace("\\", "/");
        while (objectPath.startsWith("/")) {
            objectPath = objectPath.substring(1);
        }
        if (objectPath.isBlank() || objectPath.contains("..")) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        int slashIdx = objectPath.indexOf('/');
        String ownerSegment = slashIdx > 0 ? objectPath.substring(0, slashIdx) : "";
        if (!student.getId().toString().equals(ownerSegment)) {
            log.warn("Student {} attempted unauthorized access to {}/{}", student.getId(), bucket, objectPath);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        Path file = storageService.resolveLocal(bucket, objectPath);
        if (file == null) {
            return ResponseEntity.notFound().build();
        }

        String contentType = null;
        try {
            contentType = Files.probeContentType(file);
        } catch (Exception ignored) {
            // fall through to extension-based guess
        }
        if (contentType == null) {
            contentType = guessContentType(objectPath);
        }

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(contentType))
                .body(new FileSystemResource(file));
    }

    private String guessContentType(String name) {
        String lower = name.toLowerCase();
        if (lower.endsWith(".pdf")) return "application/pdf";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".txt")) return "text/plain";
        return "application/octet-stream";
    }
}
