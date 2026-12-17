package com.lumie.exam.adapter.in.web;

import com.lumie.exam.application.dto.response.ExamFullResponse;
import com.lumie.exam.application.port.out.OmrServicePort.RegisteredLayout;
import com.lumie.exam.application.service.ExamQueryService;
import com.lumie.exam.application.service.OmrGradingFormService;
import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal HTTP query endpoints for the OMR domain — used by
 * grading-svc to fetch exam metadata mid-job. Results flow over
 * RabbitMQ (queue {@code grading.omr-callback}) consumed by
 * {@code OmrGradingCallbackListener}.
 */
@Slf4j
@RestController
@RequestMapping("/internal/omr")
@RequiredArgsConstructor
public class InternalOmrController {

    private final ExamQueryService examQueryService;
    private final OmrGradingFormService gradingForms;

    @GetMapping("/exams/{id}/full")
    public ResponseEntity<ExamFullResponse> getExamFull(@PathVariable Long id) {
        var exam = examQueryService.getExamFull(id);
        String mode = gradingForms.registered(id) ? "registered" : "legacy";
        return ResponseEntity.ok().header("X-Omr-Grading-Mode", mode).body(exam);
    }

    @Hidden
    @GetMapping("/exams/{id}/registered-form")
    public ResponseEntity<RegisteredLayout> registeredForm(@PathVariable Long id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(gradingForms.layout(id));
    }

    @Hidden
    @GetMapping("/exams/{id}/registered-form/reference/{digest}")
    public ResponseEntity<byte[]> registeredReference(@PathVariable Long id, @PathVariable String digest) {
        byte[] bytes = gradingForms.reference(id, digest);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_OCTET_STREAM).contentLength(bytes.length).body(bytes);
    }
}
