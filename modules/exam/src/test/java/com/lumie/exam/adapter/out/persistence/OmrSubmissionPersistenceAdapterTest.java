package com.lumie.exam.adapter.out.persistence;

import com.lumie.common.adapter.paging.SpringPaging;
import com.lumie.common.paging.PageQuery;
import com.lumie.exam.domain.vo.OmrReconciliationStatus;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Lock;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OmrSubmissionPersistenceAdapterTest {

    @Mock private OmrSubmissionJpaRepository jpaRepository;
    @InjectMocks private OmrSubmissionPersistenceAdapter adapter;

    @Test
    void everyPortOperationDelegates() throws Exception {
        PersistenceAdapterContractAssertions.everyPortOperationDelegates(
                com.lumie.exam.application.port.out.OmrSubmissionPersistencePort.class,
                OmrSubmissionJpaRepository.class, adapter, jpaRepository,
                java.util.Set.of("findByIds", "findSucceededWithoutImageSha256After",
                        "countSucceededWithoutImageSha256", "setImageSha256IfMissing"));
    }

    @Test
    void delegatesFingerprintBackfillOperations() {
        var submission = org.mockito.Mockito.mock(com.lumie.exam.domain.entity.OmrSubmission.class);
        when(jpaRepository.findSucceededWithoutImageSha256After(org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.any()))
                .thenReturn(List.of(submission));
        when(jpaRepository.countByGradingStatusAndOmrImageKeyIsNotNullAndImageSha256IsNull(
                org.mockito.ArgumentMatchers.any())).thenReturn(3L);
        when(jpaRepository.findById(9L)).thenReturn(Optional.of(submission));
        when(submission.setImageSha256("a".repeat(64))).thenReturn(true);

        assertThat(adapter.findSucceededWithoutImageSha256After(1L, 10)).containsExactly(submission);
        assertThat(adapter.countSucceededWithoutImageSha256()).isEqualTo(3L);
        assertThat(adapter.setImageSha256IfMissing(9L, "a".repeat(64))).isTrue();
    }

    @Test
    void findsSubmissionIdsThroughSpringDataFindAllById() {
        var ids = List.of(4L, 7L);
        var submission = org.mockito.Mockito.mock(com.lumie.exam.domain.entity.OmrSubmission.class);
        when(jpaRepository.findAllById(ids)).thenReturn(List.of(submission));

        assertThat(adapter.findByIds(ids)).containsExactly(submission);
        verify(jpaRepository).findAllById(ids);
    }

    @Test
    void delegatesCallbackLookupAndPreservesEmptyResult() {
        when(jpaRepository.findByJobIdAndImageIndex(4L, 2)).thenReturn(Optional.empty());
        when(jpaRepository.findByJobIdAndImageIndexForUpdate(4L, 2)).thenReturn(Optional.empty());

        assertThat(adapter.findByJobIdAndImageIndex(4L, 2)).isEmpty();
        assertThat(adapter.findByJobIdAndImageIndexForUpdate(4L, 2)).isEmpty();

        verify(jpaRepository).findByJobIdAndImageIndex(4L, 2);
        verify(jpaRepository).findByJobIdAndImageIndexForUpdate(4L, 2);
    }

    @Test
    void preservesPessimisticLockAndFetchGraphs() throws Exception {
        var lockMethod = OmrSubmissionJpaRepository.class
                .getMethod("findByJobIdAndImageIndexForUpdate", Long.class, Integer.class);
        assertThat(lockMethod.getAnnotation(Lock.class).value()).isEqualTo(LockModeType.PESSIMISTIC_WRITE);

        var graphMethod = OmrSubmissionJpaRepository.class
                .getMethod("findByJobIdAndImageIndex", Long.class, Integer.class);
        assertThat(graphMethod.getAnnotation(EntityGraph.class).attributePaths())
                .containsExactly("exam", "questions");
    }

    @Test
    void keepsReconciliationAndImageKeyQueryResults() {
        var pageQuery = PageQuery.of(0, 10, List.of(
                new PageQuery.Order("createdAt", PageQuery.Direction.DESC),
                new PageQuery.Order("id", PageQuery.Direction.DESC)));
        var pageable = SpringPaging.toPageable(pageQuery);
        when(jpaRepository.findByExamIdAndReconciliationStatusIn(
                7L, List.of(OmrReconciliationStatus.UNMATCHED), pageable))
                .thenReturn(org.springframework.data.domain.Page.empty(pageable));
        when(jpaRepository.findSourceImageKeysWithoutPermanentCopyByJobId(4L)).thenReturn(List.of("key"));

        assertThat(adapter.findByExamIdAndReconciliationStatusIn(
                7L, List.of(OmrReconciliationStatus.UNMATCHED), pageQuery).items()).isEmpty();
        assertThat(adapter.findSourceImageKeysWithoutPermanentCopyByJobId(4L)).containsExactly("key");
    }
}
