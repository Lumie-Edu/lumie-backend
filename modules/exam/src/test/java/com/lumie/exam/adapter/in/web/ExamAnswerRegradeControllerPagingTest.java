package com.lumie.exam.adapter.in.web;

import com.lumie.common.auth.Role;
import com.lumie.common.idempotency.IdempotencyService;
import com.lumie.common.paging.PageQuery;
import com.lumie.common.paging.PageResult;
import com.lumie.common.tenant.UserContextHolder;
import com.lumie.exam.application.service.ExamRegradeService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
class ExamAnswerRegradeControllerPagingTest {

    @Mock private ExamRegradeService regradeService;
    @Mock private IdempotencyService idempotencyService;
    @InjectMocks private ExamAnswerRegradeController controller;

    @AfterEach
    void clearUserContext() {
        UserContextHolder.clear();
    }

    @Test
    void revisionHistoryReturnsAPagedEnvelope() {
        UserContextHolder.setUserRole(Role.INSTRUCTOR);
        given(regradeService.history(eq(1L), any(PageQuery.class))).willAnswer(invocation ->
                PageResult.of(List.of(), invocation.getArgument(1), 0));

        var response = controller.listAnswerKeyRevisions(1L, PageRequest.of(0, 10));

        assertThat(response.getBody().total()).isZero();
        assertThat(response.getBody().items()).isEmpty();
    }
}
