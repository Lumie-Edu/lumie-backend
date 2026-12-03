package com.lumie.assignment.adapter.out.persistence;

import com.lumie.common.paging.PageQuery;
import com.lumie.assignment.domain.vo.AssignmentSearchCriteria;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
class AssignmentPagingPersistenceAdapterTest {

    @Mock private AssignmentJpaRepository assignments;
    @Mock private AssignmentSubmissionJpaRepository submissions;
    @InjectMocks private AssignmentPersistenceAdapter assignmentAdapter;
    @InjectMocks private AssignmentSubmissionPersistenceAdapter submissionAdapter;

    @Test
    void assignmentQueriesConvertSpringPagesToDomainPages() {
        PageQuery query = PageQuery.of(0, 10, List.of());
        var springPage = Page.<com.lumie.assignment.domain.entity.Assignment>empty(PageRequest.of(0, 10));
        given(assignments.findByTargetClassId(7L, PageRequest.of(0, 10))).willReturn(springPage);
        given(assignments.findAll(any(org.springframework.data.jpa.domain.Specification.class),
                org.mockito.ArgumentMatchers.eq(PageRequest.of(0, 10)))).willReturn(springPage);

        assertThat(assignmentAdapter.findByTargetClassId(7L, query).total()).isZero();
        assertThat(assignmentAdapter.findAll(
                new AssignmentSearchCriteria(null, null, Instant.parse("2026-12-03T00:00:00Z")), query).items())
                .isEmpty();
    }

    @Test
    void submissionQueriesPreservePageMetadata() {
        PageQuery query = PageQuery.of(0, 10, List.of());
        var springPage = Page.<com.lumie.assignment.domain.entity.AssignmentSubmission>empty(PageRequest.of(0, 10));
        given(submissions.findByAssignmentId(1L, PageRequest.of(0, 10))).willReturn(springPage);
        given(submissions.findByStudentId(2L, PageRequest.of(0, 10))).willReturn(springPage);
        given(submissions.findByAssignmentIdAndStudentId(1L, 2L, PageRequest.of(0, 10)))
                .willReturn(springPage);

        assertThat(submissionAdapter.findByAssignmentId(1L, query).total()).isZero();
        assertThat(submissionAdapter.findByStudentId(2L, query).total()).isZero();
        assertThat(submissionAdapter.findByAssignmentIdAndStudentId(1L, 2L, query).total()).isZero();
    }
}
