package com.lumie.exam.adapter.in.web;

import com.lumie.common.auth.AuthorizationGuard;
import com.lumie.common.auth.Role;
import com.lumie.exam.application.service.OmrTemplateQueryService;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;


@RestController
@RequestMapping("/v1/exams/{examId}/omr-template")
@RequiredArgsConstructor
public class OmrTemplateController {
    private final OmrTemplateQueryService queries;

    @Operation(operationId = "getOmrTemplate")
    @GetMapping
    public ResponseEntity<OmrTemplateQueryService.TemplateView> current(@PathVariable Long examId) {
        AuthorizationGuard.requireAtLeast(Role.INSTRUCTOR);
        return ResponseEntity.ok(queries.get(examId));
    }

    @GetMapping(value = "/image/{variant:draft|confirmed}", produces = {"image/png", "image/jpeg"})
    public ResponseEntity<byte[]> getExamOmrTemplateImage(@PathVariable Long examId, @PathVariable String variant) {
        AuthorizationGuard.requireAtLeast(Role.INSTRUCTOR);
        return imageResponse(queries.image(examId, "confirmed".equals(variant)));
    }

    static ResponseEntity<byte[]> imageResponse(OmrTemplateQueryService.Image image) {
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                .contentType(MediaType.parseMediaType(image.contentType())).body(image.bytes());
    }

}
