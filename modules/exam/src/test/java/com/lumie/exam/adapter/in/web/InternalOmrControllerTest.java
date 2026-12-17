package com.lumie.exam.adapter.in.web;

import com.lumie.exam.application.dto.response.ExamFullResponse;
import com.lumie.exam.application.port.out.OmrServicePort.RegisteredLayout;
import com.lumie.exam.application.service.ExamQueryService;
import com.lumie.exam.application.service.OmrGradingFormService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class InternalOmrControllerTest {
    private final ExamQueryService exams = mock(ExamQueryService.class);
    private final OmrGradingFormService forms = mock(OmrGradingFormService.class);
    private final InternalOmrController controller = new InternalOmrController(exams, forms);

    @Test
    void reportsRegistrationThroughHeaderWithoutChangingTheExistingExamPayload() {
        var exam = new ExamFullResponse(7L, "Sample", null, 1, Map.of("1", "2"),
                Map.of("1", 4), Map.of(), 4, null, null, null);
        when(exams.getExamFull(7L)).thenReturn(exam);
        when(forms.registered(7L)).thenReturn(false, true);

        var legacy = controller.getExamFull(7L);
        var registered = controller.getExamFull(7L);

        assertThat(legacy.getHeaders().getFirst("X-Omr-Grading-Mode")).isEqualTo("legacy");
        assertThat(registered.getHeaders().getFirst("X-Omr-Grading-Mode")).isEqualTo("registered");
        assertThat(legacy.getBody()).isSameAs(exam);
        assertThat(registered.getBody()).isSameAs(exam);
    }

    @Test
    void servesTheExamScopedLayoutAndDigestBoundReferenceWithoutHttpCaching() {
        String digest = "1".repeat(64);
        var layout = new RegisteredLayout(100, 80, List.of(),
                List.of(1, 2, 3, 4, 5, 6, 7, 8), digest, null);
        byte[] reference = {1, 2};
        when(forms.layout(7L)).thenReturn(layout);
        when(forms.reference(7L, digest)).thenReturn(reference);

        assertThat(controller.registeredForm(7L).getBody()).isSameAs(layout);
        var response = controller.registeredReference(7L, digest);
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(response.getHeaders().getContentLength()).isEqualTo(2);
        assertThat(response.getBody()).isEqualTo(reference);
    }
}
