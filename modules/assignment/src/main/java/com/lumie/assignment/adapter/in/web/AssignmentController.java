package com.lumie.assignment.adapter.in.web;

import com.lumie.common.adapter.paging.SpringPaging;

import io.swagger.v3.oas.annotations.responses.ApiResponse;
import com.lumie.assignment.application.dto.request.CreateAssignmentRequest;
import com.lumie.assignment.application.dto.request.SubmitAssignmentRequest;
import com.lumie.assignment.application.dto.request.UpdateAssignmentRequest;
import com.lumie.assignment.application.dto.response.AssignmentResponse;
import com.lumie.assignment.application.dto.response.AssignmentSubmissionResultResponse;
import com.lumie.assignment.application.dto.response.AssignmentStudentGradeResponse;
import com.lumie.assignment.application.dto.response.StudentAssignmentDetailResponse;
import com.lumie.assignment.application.service.AssignmentCommandService;
import com.lumie.assignment.application.service.AssignmentQueryService;
import com.lumie.assignment.domain.vo.AssignmentStatus;
import com.lumie.common.api.AllowedSortFields;
import com.lumie.common.api.PageResponse;
import com.lumie.common.auth.AuthorizationGuard;
import com.lumie.common.auth.Role;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import com.lumie.common.paging.PageResult;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.List;
import com.lumie.assignment.application.service.AssignmentOmrPreviewService;
import com.lumie.assignment.application.dto.response.AssignmentOmrPreviewItem;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/v1/assignments")
@RequiredArgsConstructor
public class AssignmentController {

    private final AssignmentCommandService commandService;
    private final AssignmentQueryService queryService;
    private final AssignmentOmrPreviewService omrPreviewService;

    @PostMapping
    @ApiResponse(responseCode = "201", description = "Created")
    public ResponseEntity<AssignmentResponse> createAssignment(
            @Valid @RequestBody CreateAssignmentRequest request) {
        AuthorizationGuard.requireAtLeast(Role.INSTRUCTOR);
        AssignmentResponse response = commandService.createAssignment(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    @AllowedSortFields({"createdAt", "dueDate", "status"})
    public ResponseEntity<PageResponse<AssignmentResponse>> listAssignments(
            @RequestParam(required = false) Long classId,
            @RequestParam(required = false) AssignmentStatus status,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        AuthorizationGuard.requireAtLeast(Role.INSTRUCTOR);
        PageResult<AssignmentResponse> response = queryService.listAssignments(classId, status, SpringPaging.from(pageable));
        return ResponseEntity.ok(PageResponse.from(response));
    }

    @GetMapping("/me")
    public ResponseEntity<List<AssignmentResponse>> listMyAssignments() {
        return ResponseEntity.ok(queryService.getCurrentStudentAssignments());
    }

    @GetMapping("/{id}")
    public ResponseEntity<AssignmentResponse> getAssignment(@PathVariable Long id) {
        AuthorizationGuard.requireAtLeast(Role.INSTRUCTOR);
        AssignmentResponse response = queryService.getAssignment(id);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/{id}/me")
    public ResponseEntity<StudentAssignmentDetailResponse> getMyAssignment(@PathVariable Long id) {
        return ResponseEntity.ok(queryService.getCurrentStudentAssignment(id));
    }

    @GetMapping("/{id}/student-grades")
    @AllowedSortFields({"rank", "totalScore", "submittedAt"})
    public ResponseEntity<PageResponse<AssignmentStudentGradeResponse>> getStudentGrades(
            @PathVariable Long id,
            @RequestParam(required = false) Long classId,
            @RequestParam(required = false) Boolean hasActiveEnrollment,
            @RequestParam(required = false) Boolean isActive,
            @RequestParam(required = false) Boolean submitted,
            @PageableDefault(size = 20, sort = "rank") Pageable pageable) {
        AuthorizationGuard.requireAtLeast(Role.INSTRUCTOR);
        return ResponseEntity.ok(PageResponse.from(queryService.getStudentGrades(
                id, classId, hasActiveEnrollment, isActive, submitted, SpringPaging.from(pageable))));
    }

    @PostMapping(value = "/{id}/me/omr-preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<List<AssignmentOmrPreviewItem>> previewMyAssignmentOmr(
            @PathVariable Long id, @RequestPart("image") MultipartFile image) throws IOException {
        if (image.isEmpty()) return ResponseEntity.badRequest().build();
        if (image.getSize() > 5 * 1024 * 1024) return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).build();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(omrPreviewService.preview(id, image.getBytes()).stream().map(AssignmentOmrPreviewItem::from).toList());
    }

    @PutMapping("/{id}/me/submission")
    public ResponseEntity<AssignmentSubmissionResultResponse> submitMyAssignment(
            @PathVariable Long id,
            @Valid @RequestBody SubmitAssignmentRequest request) {
        return ResponseEntity.ok(commandService.submitCurrentStudent(id, request));
    }

    @PatchMapping("/{id}")
    public ResponseEntity<AssignmentResponse> updateAssignment(
            @PathVariable Long id,
            @Valid @RequestBody UpdateAssignmentRequest request) {
        AuthorizationGuard.requireAtLeast(Role.INSTRUCTOR);
        AssignmentResponse response = commandService.updateAssignment(id, request);
        return ResponseEntity.ok(response);
    }

    @DeleteMapping("/{id}")
    @ApiResponse(responseCode = "204", description = "No Content")
    public ResponseEntity<Void> deleteAssignment(@PathVariable Long id) {
        AuthorizationGuard.requireAtLeast(Role.INSTRUCTOR);
        commandService.deleteAssignment(id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/class/{classId}")
    @AllowedSortFields({"createdAt", "dueDate", "status"})
    public ResponseEntity<PageResponse<AssignmentResponse>> getAssignmentsByClass(
            @PathVariable Long classId,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        AuthorizationGuard.requireAtLeast(Role.INSTRUCTOR);
        PageResult<AssignmentResponse> response = queryService.getAssignmentsByClass(classId, SpringPaging.from(pageable));
        return ResponseEntity.ok(PageResponse.from(response));
    }
}
