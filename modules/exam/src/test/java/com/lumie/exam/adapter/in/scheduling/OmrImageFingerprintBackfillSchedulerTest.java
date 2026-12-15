package com.lumie.exam.adapter.in.scheduling;

import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.application.service.OmrImageFingerprintBackfillService;
import com.lumie.exam.application.service.OmrImageFingerprintBackfillService.BatchResult;
import com.lumie.tenant.api.TenantService;
import com.lumie.tenant.api.TenantStatus;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class OmrImageFingerprintBackfillSchedulerTest {

    @Mock private TenantService tenantService;
    @Mock private OmrImageFingerprintBackfillService backfillService;

    @AfterEach
    void clearTenantContext() {
        TenantContextHolder.clear();
    }

    @Test
    void advancesAndResetsCursorThenStopsAfterTheBackfillCompletes() {
        given(tenantService.getTenantBySlug("joossameng")).willReturn(Optional.of(tenant()));
        given(backfillService.backfillBatch(0L, 250))
                .willReturn(new BatchResult(1, 1, 0, 3, 123L))
                .willThrow(new IllegalStateException("temporary"))
                .willReturn(new BatchResult(3, 3, 0, 0, 456L));
        given(backfillService.backfillBatch(123L, 250))
                .willReturn(new BatchResult(0, 0, 0, 3, null));
        var scheduler = new OmrImageFingerprintBackfillScheduler(tenantService, backfillService);

        scheduler.backfillGoldenReviewImages();
        scheduler.backfillGoldenReviewImages();
        scheduler.backfillGoldenReviewImages();
        scheduler.backfillGoldenReviewImages();
        scheduler.backfillGoldenReviewImages();

        verify(backfillService, org.mockito.Mockito.times(3)).backfillBatch(0L, 250);
        verify(backfillService).backfillBatch(123L, 250);
        verify(tenantService, org.mockito.Mockito.times(4)).getTenantBySlug("joossameng");
        verifyNoInteractionsAfterCompletion();
    }

    @Test
    void skipsWhenTheGoldenTenantDoesNotExist() {
        given(tenantService.getTenantBySlug("joossameng")).willReturn(Optional.empty());
        var scheduler = new OmrImageFingerprintBackfillScheduler(tenantService, backfillService);

        scheduler.backfillGoldenReviewImages();

        verifyNoInteractions(backfillService);
    }

    private void verifyNoInteractionsAfterCompletion() {
        org.mockito.Mockito.verifyNoMoreInteractions(backfillService);
    }

    private static TenantService.TenantData tenant() {
        return new TenantService.TenantData(7L, "joossameng", "Golden", TenantStatus.ACTIVE,
                null, "", "");
    }
}
