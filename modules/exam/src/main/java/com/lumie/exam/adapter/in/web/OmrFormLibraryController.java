package com.lumie.exam.adapter.in.web;

import com.lumie.common.adapter.paging.SpringPaging;
import com.lumie.common.api.AllowedSortFields;
import com.lumie.common.api.PageResponse;
import com.lumie.common.auth.AuthorizationGuard;
import com.lumie.common.auth.Role;
import com.lumie.common.exception.BusinessException;
import com.lumie.common.idempotency.IdempotencyService;
import com.lumie.exam.application.dto.request.CreateExamRequest;
import com.lumie.exam.application.dto.response.ExamResponse;
import com.lumie.exam.application.service.OmrFormLibraryService;
import com.lumie.exam.application.service.OmrFormValidationService;
import com.lumie.exam.application.service.OmrTemplateQueryService;
import com.lumie.exam.application.service.OmrTemplateService;
import com.lumie.exam.domain.exception.ExamErrorCode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URI;

@RestController
@RequestMapping("/v1/omr-templates")
@RequiredArgsConstructor
public class OmrFormLibraryController {
    private final OmrFormLibraryService library;
    private final OmrFormValidationService validation;
    private final OmrTemplateService uploads;
    private final OmrTemplateQueryService images;
    private final IdempotencyService idempotency;

    @GetMapping
    @AllowedSortFields({"id", "name"})
    public ResponseEntity<PageResponse<OmrFormLibraryService.Summary>> listOmrForms(
            @RequestParam(defaultValue = "false") boolean confirmedOnly,
            @PageableDefault(sort = "id", direction = Sort.Direction.DESC) Pageable page) {
        requireInstructor();
        return ResponseEntity.ok(PageResponse.from(library.list(SpringPaging.from(page), confirmedOnly)));
    }

    @PostMapping
    public ResponseEntity<OmrFormLibraryService.Summary> createOmrForm(@Valid @RequestBody CreateForm request) {
        requireInstructor();
        return ResponseEntity.status(HttpStatus.CREATED).body(library.create(request.name()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<OmrTemplateQueryService.TemplateView> getOmrForm(@PathVariable Long id) {
        requireInstructor();
        return ResponseEntity.ok(library.detail(id));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteOmrForm(@PathVariable Long id, @RequestParam Long version) {
        requireInstructor();
        library.delete(id, version);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(value = "/{id}/analyses", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<JobAccepted> uploadOmrForm(
            @PathVariable Long id, @RequestParam("image") MultipartFile image,
            @RequestHeader("Idempotency-Key") String key) throws IOException {
        requireInstructor();
        if (image.isEmpty() || image.getSize() > 5 * 1024 * 1024) {
            throw new BusinessException(ExamErrorCode.INVALID_OMR_IMAGE);
        }
        var result = uploads.uploadLibraryForm(id, image.getBytes(), key);
        String location = "/v1/omr-templates/" + id;
        return ResponseEntity.accepted().location(URI.create(location))
                .body(new JobAccepted(result.jobId(), location));
    }

    @PostMapping("/{id}/confirm")
    public ResponseEntity<Void> confirmOmrForm(@PathVariable Long id,
            @Valid @RequestBody ConfirmRequest request, @RequestHeader("Idempotency-Key") String key) {
        requireInstructor();
        validateKey(key);
        validation.check(id, request.version(), request.document(), request.phoneColumns());
        return idempotency.executeOnceAtomically(key, "POST /v1/omr-templates/{id}/confirm",
                new Confirmation(id, request), () -> {
                    library.confirm(id, request.version(), request.document(), request.phoneColumns());
                    return ResponseEntity.noContent().build();
                });
    }

    @GetMapping(value = "/{id}/image/{variant:draft|confirmed}", produces = {"image/png", "image/jpeg"})
    public ResponseEntity<byte[]> getOmrFormImage(@PathVariable Long id, @PathVariable String variant) {
        requireInstructor();
        return OmrTemplateController.imageResponse(images.readImage(library.imageKey(id, "confirmed".equals(variant))));
    }

    @PostMapping("/{id}/exams")
    public ResponseEntity<ExamResponse> createExamWithOmrForm(@PathVariable Long id,
            @Valid @RequestBody CreateExamWithForm request, @RequestHeader("Idempotency-Key") String key) {
        requireInstructor();
        validateKey(key);
        return idempotency.executeOnceAtomically(key, "POST /v1/omr-templates/{id}/exams",
                new ExamCreation(id, request),
                () -> ResponseEntity.status(HttpStatus.CREATED)
                        .body(library.createExam(id, request.version(), request.exam())));
    }

    private static void requireInstructor() {
        AuthorizationGuard.requireAtLeast(Role.INSTRUCTOR);
    }

    private static void validateKey(String key) {
        if (key.isBlank() || key.length() > 100) throw new BusinessException(ExamErrorCode.INVALID_EXAM_DATA);
    }

    public record JobAccepted(Long jobId, String statusUrl) {}
    public record ConfirmRequest(@NotNull Long version,
            @NotNull @Valid com.lumie.exam.domain.vo.OmrTemplateDocument document,
            @NotNull @Size(min = 8, max = 8) java.util.List<Integer> phoneColumns) {}
    public record CreateForm(@NotBlank @Size(max = 100) String name) {}
    public record CreateExamWithForm(@NotNull Long version, @NotNull @Valid CreateExamRequest exam) {}
    private record Confirmation(Long id, ConfirmRequest request) {}
    private record ExamCreation(Long id, CreateExamWithForm request) {}
}
