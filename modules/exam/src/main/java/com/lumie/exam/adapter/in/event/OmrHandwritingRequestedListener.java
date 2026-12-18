package com.lumie.exam.adapter.in.event;

import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.application.service.OmrHandwritingCandidateService;
import com.lumie.exam.application.service.OmrHandwritingRequestedEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

import java.util.concurrent.Semaphore;

@Component
@RequiredArgsConstructor
public class OmrHandwritingRequestedListener {
    private final OmrHandwritingCandidateService candidates;
    private final Semaphore modelSlots = new Semaphore(4);

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void onHandwritingRequested(OmrHandwritingRequestedEvent event) throws InterruptedException {
        modelSlots.acquire();
        try {
            TenantContextHolder.withinContext(event.tenantSlug(), event.tenantId(), () -> candidates.process(event));
        } finally {
            modelSlots.release();
        }
    }
}
