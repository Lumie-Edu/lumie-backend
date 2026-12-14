package com.lumie.exam.application.service;

import com.lumie.common.exception.BusinessException;
import com.lumie.common.paging.PageQuery;
import com.lumie.common.paging.PageResult;
import com.lumie.exam.application.dto.request.ImportOmrQualityReviewsRequest;
import com.lumie.exam.application.dto.request.OmrQualityReviewImportItemRequest;
import com.lumie.exam.application.port.out.OmrSubmissionPersistencePort;
import com.lumie.exam.domain.entity.Exam;
import com.lumie.exam.domain.entity.OmrSubmission;
import com.lumie.exam.domain.vo.OmrQualityReviewStatus;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class OmrQualityReviewServiceTest {
    private final OmrSubmissionPersistencePort submissions = mock(OmrSubmissionPersistencePort.class);
    private final OmrQualityReviewService service = new OmrQualityReviewService(submissions);

    @Test void listsTenantScopedQueueAndMapsTheReviewStatus() {
        var page = PageQuery.of(0, 10, List.of());
        var submission = completed(1L);
        when(submissions.findGoldenReviewQueue(null, true, false, page))
                .thenReturn(PageResult.of(List.of(submission), page, 1));
        var result = service.list(null, true, false, page);
        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.submissionId()).isEqualTo(1L);
            assertThat(item.status()).isNull();
        });
    }

    @Test void updatesReviewAndPreservesTimestampOnAnIdenticalRetry() {
        var submission = completed(1L);
        when(submissions.findById(1L)).thenReturn(Optional.of(submission));
        var first = service.update(1L, OmrQualityReviewStatus.GOOD);
        assertThat(first.status()).isEqualTo(OmrQualityReviewStatus.GOOD);
        assertThat(first.reviewedAt()).isNotNull();
        assertThat(service.update(1L, OmrQualityReviewStatus.GOOD).reviewedAt()).isEqualTo(first.reviewedAt());
        assertThat(service.update(1L, OmrQualityReviewStatus.BAD).status()).isEqualTo(OmrQualityReviewStatus.BAD);
        assertThatThrownBy(() -> service.update(99L, OmrQualityReviewStatus.GOOD)).isInstanceOf(BusinessException.class);
    }

    @Test void importsByIdentityRatherThanRepositoryResultOrder() {
        var first = completed(1L);
        var second = completed(2L);
        when(submissions.findByIds(List.of(1L, 2L))).thenReturn(List.of(second, first));
        var request = request(new OmrQualityReviewImportItemRequest(1L, OmrQualityReviewStatus.GOOD),
                new OmrQualityReviewImportItemRequest(2L, OmrQualityReviewStatus.UNSURE));
        assertThat(service.importReviews(request)).isEqualTo(2);
        assertThat(first.getQualityReviewStatus()).isEqualTo(OmrQualityReviewStatus.GOOD);
        assertThat(second.getQualityReviewStatus()).isEqualTo(OmrQualityReviewStatus.UNSURE);
        assertThat(first.getQualityReviewedAt()).isEqualTo(second.getQualityReviewedAt());
        verify(submissions).saveAll(List.of(second, first));
    }

    @Test void rejectsDuplicateOrUnavailableIdsBeforeChangingAnyReview() {
        var item = new OmrQualityReviewImportItemRequest(1L, OmrQualityReviewStatus.GOOD);
        assertThatThrownBy(() -> service.importReviews(request(item, item))).isInstanceOf(BusinessException.class);
        verifyNoInteractions(submissions);
        when(submissions.findByIds(List.of(1L))).thenReturn(List.of());
        assertThatThrownBy(() -> service.importReviews(request(item))).isInstanceOf(BusinessException.class);
        verify(submissions, never()).saveAll(any());
    }

    @Test void onlyCompletedSubmissionsWithPermanentImagesCanBeReviewed() {
        var pending = OmrSubmission.pending(mock(Exam.class), 1L, 0, "source", Instant.EPOCH);
        assertThatThrownBy(() -> pending.setQualityReviewStatus(OmrQualityReviewStatus.GOOD, Instant.now()))
                .isInstanceOf(BusinessException.class);
        pending.complete("12345678", 10, null, null, List.of());
        assertThatThrownBy(() -> pending.setQualityReviewStatus(OmrQualityReviewStatus.GOOD, Instant.now()))
                .isInstanceOf(BusinessException.class);
    }

    private static ImportOmrQualityReviewsRequest request(OmrQualityReviewImportItemRequest... items) {
        return new ImportOmrQualityReviewsRequest(List.of(items));
    }

    private static OmrSubmission completed(Long id) {
        var exam = mock(Exam.class);
        when(exam.getId()).thenReturn(7L);
        when(exam.getName()).thenReturn("Review exam");
        var submission = OmrSubmission.pending(exam, 9L, 0, "source", Instant.EPOCH);
        ReflectionTestUtils.setField(submission, "id", id);
        submission.complete("12345678", 10, null, "permanent.png", List.of());
        return submission;
    }
}
