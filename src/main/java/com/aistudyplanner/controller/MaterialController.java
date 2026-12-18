package com.aistudyplanner.controller;

import com.aistudyplanner.model.dto.request.MaterialUploadRequest;
import com.aistudyplanner.model.dto.response.ApiResponse;
import com.aistudyplanner.model.dto.response.MaterialResponse;
import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.security.CurrentStudent;
import com.aistudyplanner.service.MaterialService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/materials")
@RequiredArgsConstructor
@Slf4j
@PreAuthorize("isAuthenticated()")
@Tag(name = "Material", description = "Study Material Management APIs")
public class MaterialController {

    private final MaterialService materialService;

    @GetMapping({"", "/"})
    @Operation(summary = "Get all materials with optional subject filtering")
    public ResponseEntity<ApiResponse<List<MaterialResponse>>> getMaterials(
            @CurrentStudent Student student,
            @RequestParam(value = "subjectId", required = false) UUID subjectId) {
        log.info("Fetching materials for student: {}, subjectId: {}", student.getId(), subjectId);
        List<MaterialResponse> responses = (subjectId != null)
                ? materialService.getMaterialsBySubject(student.getId(), subjectId)
                : materialService.getMaterials(student.getId());
        return ResponseEntity.ok(ApiResponse.success(responses, "Materials fetched successfully"));
    }

    @GetMapping("/subject/{subjectId}")
    @Operation(summary = "Get materials by subject")
    public ResponseEntity<ApiResponse<List<MaterialResponse>>> getMaterialsBySubject(
            @CurrentStudent Student student,
            @PathVariable UUID subjectId) {
        log.info("Fetching materials for subject: {} and student: {}", subjectId, student.getId());
        List<MaterialResponse> responses = materialService.getMaterialsBySubject(student.getId(), subjectId);
        return ResponseEntity.ok(ApiResponse.success(responses, "Subject materials fetched successfully"));
    }

    @GetMapping("/upload-url")
    @Operation(summary = "Get Supabase Storage upload URL")
    public ResponseEntity<ApiResponse<Map<String, String>>> getStorageUploadUrl(
            @CurrentStudent Student student,
            @RequestParam String fileName,
            @RequestParam(required = false) String fileType) {
        log.info("Generating upload URL for file: {}", fileName);
        Map<String, String> uploadInfo = materialService.getStorageUploadUrl(student.getId(), fileName, fileType);
        return ResponseEntity.ok(ApiResponse.success(uploadInfo, "Upload URL generated successfully"));
    }

    @PostMapping({"", "/"})
    @Operation(summary = "Save material metadata")
    public ResponseEntity<ApiResponse<MaterialResponse>> saveMaterialMetadata(
            @CurrentStudent Student student,
            @Valid @RequestBody MaterialUploadRequest request,
            @RequestParam String fileUrl,
            @RequestParam String fileType,
            @RequestParam long fileSizeBytes) {
        log.info("Saving material metadata for student: {}", student.getId());
        MaterialResponse response = materialService.saveMaterialMetadata(student.getId(), request, fileUrl, fileType, fileSizeBytes);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(response, "Material metadata saved successfully"));
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload a study material file and persist its metadata in one request")
    public ResponseEntity<ApiResponse<MaterialResponse>> uploadMaterial(
            @CurrentStudent Student student,
            @RequestParam("file") MultipartFile file,
            @RequestParam("title") String title,
            @RequestParam(value = "subjectId", required = false) String subjectId,
            @RequestParam(value = "textPreview", required = false) String textPreview) {
        log.info("Uploading material '{}' for student: {} ({} bytes)", title, student.getId(),
                file != null ? file.getSize() : 0);
        UUID subjectUuid = null;
        if (subjectId != null && !subjectId.isBlank() && !"null".equalsIgnoreCase(subjectId) && !"undefined".equalsIgnoreCase(subjectId)) {
            try {
                subjectUuid = UUID.fromString(subjectId.trim());
            } catch (IllegalArgumentException e) {
                log.warn("Invalid subjectId format passed to uploadMaterial: {}", subjectId);
            }
        }
        MaterialResponse response = materialService.uploadMaterial(student.getId(), file, title, subjectUuid, textPreview);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(response, "Material uploaded successfully"));
    }

    @PostMapping("/{materialId}/process")
    @Operation(summary = "Trigger re-processing of material with NLP pipeline")
    public ResponseEntity<ApiResponse<MaterialResponse>> reprocessMaterial(
            @CurrentStudent Student student,
            @PathVariable UUID materialId) {
        log.info("Triggering NLP re-processing for material: {} and student: {}", materialId, student.getId());
        MaterialResponse response = materialService.reprocessMaterial(student.getId(), materialId);
        return ResponseEntity.ok(ApiResponse.success(response, "Material re-processing initiated successfully"));
    }

    @PutMapping("/{materialId}")
    @Operation(summary = "Update study material title, subject link, or type")
    public ResponseEntity<ApiResponse<MaterialResponse>> updateMaterial(
            @CurrentStudent Student student,
            @PathVariable UUID materialId,
            @RequestBody Map<String, String> body) {
        UUID subjectUuid = null;
        if (body != null && body.get("subjectId") != null && !body.get("subjectId").isBlank()) {
            try {
                subjectUuid = UUID.fromString(body.get("subjectId").trim());
            } catch (IllegalArgumentException ignored) {
                // ignore malformed subjectId
            }
        }
        MaterialResponse updated = materialService.updateMaterial(
                student.getId(),
                materialId,
                body != null ? body.get("title") : null,
                subjectUuid,
                body != null ? body.get("materialType") : null
        );
        return ResponseEntity.ok(ApiResponse.success(updated, "Material updated successfully"));
    }

    @DeleteMapping("/{materialId}")
    @Operation(summary = "Delete material metadata")
    public ResponseEntity<Void> deleteMaterial(
            @CurrentStudent Student student,
            @PathVariable UUID materialId) {
        log.info("Deleting material: {} for student: {}", materialId, student.getId());
        materialService.deleteMaterial(student.getId(), materialId);
        return ResponseEntity.noContent().build();
    }
}
