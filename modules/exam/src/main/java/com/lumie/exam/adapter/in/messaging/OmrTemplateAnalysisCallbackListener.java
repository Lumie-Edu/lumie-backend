package com.lumie.exam.adapter.in.messaging;

import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.application.dto.request.OmrTemplateAnalysisCallback;
import com.lumie.exam.application.service.OmrTemplateCallbackProcessor;
import com.lumie.exam.domain.exception.ExamErrorCode;
import com.lumie.messaging.config.RabbitMqConstants;
import com.lumie.tenant.api.TenantService;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/** Tenant context is restored before the template callback touches persisted data. */
@Component
@RequiredArgsConstructor
public class OmrTemplateAnalysisCallbackListener {
    private final OmrTemplateCallbackProcessor processor;
    private final TenantService tenants;

    @RabbitListener(queues = RabbitMqConstants.OMR_TEMPLATE_CALLBACK_QUEUE,
            containerFactory = "omrTemplateRabbitListenerContainerFactory")
    public void handle(OmrTemplateAnalysisCallback callback) {
        if (callback == null || callback.tenantSlug() == null || callback.tenantSlug().isBlank()) {
            throw new BusinessException(ExamErrorCode.MISSING_TENANT_SLUG);
        }
        Long tenantId = tenants.getTenantBySlug(callback.tenantSlug())
                .map(TenantService.TenantData::id)
                .orElseThrow(() -> new BusinessException(ExamErrorCode.MISSING_TENANT_SLUG));
        TenantContextHolder.withinContext(callback.tenantSlug(), tenantId,
                (Runnable) () -> processor.process(callback));
    }
}
