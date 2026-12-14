package com.lumie.exam.adapter.in.web;

import com.lumie.common.adapter.paging.SpringPaging;
import com.lumie.common.api.AllowedSortFields;
import com.lumie.common.api.PageResponse;
import com.lumie.common.paging.PageQuery;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.application.dto.request.ImportOmrQualityReviewsRequest;
import com.lumie.exam.application.dto.request.UpdateOmrQualityReviewRequest;
import com.lumie.exam.application.dto.response.ImportOmrQualityReviewsResponse;
import com.lumie.exam.application.dto.response.OmrQualityReviewItemResponse;
import com.lumie.exam.application.service.OmrQualityReviewService;
import com.lumie.exam.application.service.OmrSubmissionService;
import com.lumie.exam.domain.vo.OmrQualityReviewStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/omr/golden-review")
@RequiredArgsConstructor
public class InternalOmrGoldenReviewController {

    // The developer's golden dataset belongs to this tenant; this endpoint must never cross tenants.
    private static final String GOLDEN_REVIEW_TENANT = "joossameng";

    private final OmrQualityReviewService reviewService;
    private final OmrSubmissionService submissionService;

    @GetMapping("/submissions")
    @Operation(operationId = "getOmrGoldenReviewQueue")
    @AllowedSortFields({"createdAt", "id"})
    public ResponseEntity<PageResponse<OmrQualityReviewItemResponse>> list(
            @RequestParam(defaultValue = "TODO") QueueFilter filter,
            @PageableDefault(size = 50, sort = {"createdAt", "id"}, direction = Sort.Direction.ASC)
            Pageable pageable) {
        requireGoldenReviewTenant();
        boolean todo = filter == QueueFilter.TODO;
        boolean includeAll = filter == QueueFilter.ALL;
        OmrQualityReviewStatus status = switch (filter) {
            case GOOD -> OmrQualityReviewStatus.GOOD;
            case BAD -> OmrQualityReviewStatus.BAD;
            case UNSURE -> OmrQualityReviewStatus.UNSURE;
            default -> null;
        };
        PageQuery query = SpringPaging.from(pageable);
        return ResponseEntity.ok(PageResponse.from(reviewService.list(status, todo, includeAll, query)));
    }

    @GetMapping(value = "/submissions/{submissionId}/image", produces = MediaType.IMAGE_PNG_VALUE)
    @Operation(operationId = "getOmrGoldenReviewImage", responses = @ApiResponse(
            responseCode = "200", description = "OMR image",
            content = @Content(mediaType = MediaType.IMAGE_PNG_VALUE,
                    schema = @Schema(type = "string", format = "binary"))))
    public ResponseEntity<byte[]> image(@PathVariable Long submissionId) {
        requireGoldenReviewTenant();
        byte[] image = submissionService.getImageForGoldenReview(submissionId);
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentLength(image.length)
                .body(image);
    }

    @PatchMapping("/submissions/{submissionId}/review")
    @Operation(operationId = "updateOmrGoldenReview")
    public ResponseEntity<OmrQualityReviewItemResponse> update(
            @PathVariable Long submissionId,
            @Valid @RequestBody UpdateOmrQualityReviewRequest request) {
        requireGoldenReviewTenant();
        return ResponseEntity.ok(reviewService.update(submissionId, request.status()));
    }

    @PutMapping("/submissions/import")
    @Operation(operationId = "importOmrGoldenReviews")
    public ResponseEntity<ImportOmrQualityReviewsResponse> importReviews(
            @Valid @RequestBody ImportOmrQualityReviewsRequest request) {
        requireGoldenReviewTenant();
        return ResponseEntity.ok(new ImportOmrQualityReviewsResponse(reviewService.importReviews(request)));
    }

    private void requireGoldenReviewTenant() {
        if (!GOLDEN_REVIEW_TENANT.equals(TenantContextHolder.getRequiredTenant())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Golden review is limited to its source tenant.");
        }
    }

    public enum QueueFilter {
        ALL,
        TODO,
        GOOD,
        BAD,
        UNSURE
    }
}
