package com.lumie.exam.adapter.in.messaging;

import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.application.dto.request.OmrTemplateAnalysisCallback;
import com.lumie.exam.application.service.OmrTemplateCallbackProcessor;
import com.lumie.exam.domain.exception.ExamErrorCode;
import com.lumie.tenant.api.TenantService;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OmrTemplateAnalysisCallbackListenerTest {
    private final OmrTemplateCallbackProcessor processor = mock(OmrTemplateCallbackProcessor.class);
    private final TenantService tenants = mock(TenantService.class);
    private final OmrTemplateAnalysisCallbackListener listener = new OmrTemplateAnalysisCallbackListener(processor, tenants);

    @Test
    void restoresTheTenantScopeAfterProcessingTheCallback() {
        var callback = callback("academy");
        when(tenants.getTenantBySlug("academy")).thenReturn(Optional.of(
                new TenantService.TenantData(12L, "academy", "Academy", null, null, null, null)));
        when(processor.process(callback)).thenAnswer(invocation -> {
            assertThat(TenantContextHolder.getTenant()).isEqualTo("academy");
            assertThat(TenantContextHolder.getTenantId()).isEqualTo(12L);
            return true;
        });

        TenantContextHolder.withinContext("other", 34L, (Runnable) () -> {
            listener.handle(callback);
            assertThat(TenantContextHolder.getTenant()).isEqualTo("other");
            assertThat(TenantContextHolder.getTenantId()).isEqualTo(34L);
        });
    }

    @Test
    void rejectsMissingBlankAndUnrecognizedTenantsBeforePersistence() {
        for (var callback : java.util.Arrays.asList(null, callback(null), callback(" "), callback("unknown"))) {
            assertThatThrownBy(() -> listener.handle(callback))
                    .isInstanceOfSatisfying(BusinessException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(ExamErrorCode.MISSING_TENANT_SLUG));
        }
        verifyNoInteractions(processor);
    }

    private OmrTemplateAnalysisCallback callback(String tenant) {
        return new OmrTemplateAnalysisCallback(4L, 8L, tenant, "a".repeat(64),
                1, false, null, "TEMPLATE_ANALYSIS_FAILED");
    }
}
