package com.lumie.exam.adapter.in.web;

import com.lumie.common.paging.PageQuery;
import com.lumie.common.paging.PageResult;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.exam.application.dto.request.ImportOmrQualityReviewsRequest;
import com.lumie.exam.application.dto.request.OmrQualityReviewImportItemRequest;
import com.lumie.exam.application.dto.request.UpdateOmrQualityReviewRequest;
import com.lumie.exam.application.service.OmrQualityReviewService;
import com.lumie.exam.application.service.OmrSubmissionService;
import com.lumie.exam.domain.vo.OmrQualityReviewStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.List;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class InternalOmrGoldenReviewControllerTest {
    private final OmrQualityReviewService reviews = mock(OmrQualityReviewService.class);
    private final OmrSubmissionService submissions = mock(OmrSubmissionService.class);
    private final InternalOmrGoldenReviewController controller = new InternalOmrGoldenReviewController(reviews, submissions);

    @AfterEach void clearTenant() { TenantContextHolder.clear(); }

    @ParameterizedTest
    @EnumSource(InternalOmrGoldenReviewController.QueueFilter.class)
    void mapsEachQueueFilterWithoutWideningTheTenantBoundary(InternalOmrGoldenReviewController.QueueFilter filter) {
        TenantContextHolder.setTenant("joossameng");
        when(reviews.list(any(), anyBoolean(), anyBoolean(), any())).thenReturn(
                PageResult.of(List.of(), PageQuery.of(0, 10, List.of()), 0));
        assertThat(controller.list(filter, PageRequest.of(0, 10)).getStatusCode()).isEqualTo(HttpStatus.OK);
        OmrQualityReviewStatus status = switch(filter) {
            case GOOD -> OmrQualityReviewStatus.GOOD;
            case BAD -> OmrQualityReviewStatus.BAD;
            case UNSURE -> OmrQualityReviewStatus.UNSURE;
            default -> null;
        };
        verify(reviews).list(eq(status), eq(filter == InternalOmrGoldenReviewController.QueueFilter.TODO),
                eq(filter == InternalOmrGoldenReviewController.QueueFilter.ALL), any());
    }

    @Test void streamsImageWithoutCachingAndDelegatesReviewAndImport() {
        TenantContextHolder.setTenant("joossameng");
        byte[] bytes = {1,2,3};
        when(submissions.getImageForGoldenReview(9L)).thenReturn(bytes);
        var image = controller.image(9L);
        assertThat(image.getBody()).isEqualTo(bytes);
        assertThat(image.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(image.getHeaders().getContentLength()).isEqualTo(3);
        controller.update(9L, new UpdateOmrQualityReviewRequest(OmrQualityReviewStatus.BAD));
        verify(reviews).update(9L, OmrQualityReviewStatus.BAD);
        var request = new ImportOmrQualityReviewsRequest(List.of(
                new OmrQualityReviewImportItemRequest(9L, OmrQualityReviewStatus.GOOD)));
        when(reviews.importReviews(request)).thenReturn(1);
        assertThat(controller.importReviews(request).getBody().imported()).isEqualTo(1);
    }

    @Test void rejectsEveryOperationForAnotherTenantBeforeAccessingData() {
        TenantContextHolder.setTenant("another-tenant");
        var request = new ImportOmrQualityReviewsRequest(List.of(
                new OmrQualityReviewImportItemRequest(9L, OmrQualityReviewStatus.GOOD)));
        for (Runnable action : List.<Runnable>of(
                () -> controller.list(InternalOmrGoldenReviewController.QueueFilter.ALL, PageRequest.of(0,10)),
                () -> controller.image(9L),
                () -> controller.update(9L, new UpdateOmrQualityReviewRequest(OmrQualityReviewStatus.GOOD)),
                () -> controller.importReviews(request))) {
            assertThatThrownBy(action::run).isInstanceOfSatisfying(ResponseStatusException.class,
                    error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        }
        verifyNoInteractions(reviews, submissions);
    }
}
