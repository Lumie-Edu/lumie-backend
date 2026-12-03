package com.lumie.content.adapter.in.web;

import com.lumie.common.idempotency.IdempotencyService;
import com.lumie.common.paging.PageQuery;
import com.lumie.common.paging.PageResult;
import com.lumie.content.application.service.AnnouncementCommandService;
import com.lumie.content.application.service.AnnouncementQueryService;
import com.lumie.content.application.service.QnaCommandService;
import com.lumie.content.application.service.QnaQueryService;
import com.lumie.content.application.service.ReviewCommandService;
import com.lumie.content.application.service.ReviewPopupSettingService;
import com.lumie.content.application.service.ReviewQueryService;
import com.lumie.file.api.FileService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
class ContentPagingControllerTest {

    @Mock private AnnouncementCommandService announcementCommands;
    @Mock private AnnouncementQueryService announcementQueries;
    @Mock private FileService fileService;
    @Mock private IdempotencyService idempotencyService;
    @Mock private QnaCommandService qnaCommands;
    @Mock private QnaQueryService qnaQueries;
    @Mock private ReviewQueryService reviewQueries;
    @Mock private ReviewCommandService reviewCommands;
    @Mock private ReviewPopupSettingService popupSettings;

    @InjectMocks private AnnouncementController announcementController;
    @InjectMocks private QnaController qnaController;
    @InjectMocks private ReviewController reviewController;

    @Test
    void pagedEndpointsWrapTheirQueryResultsInPageResponse() {
        PageQuery page = PageQuery.of(0, 10, List.of());
        given(announcementQueries.listAnnouncements(null, page)).willReturn(emptyPage());
        given(qnaQueries.listQnas(null, null, page)).willReturn(emptyPage());
        given(qnaQueries.listMyQnas(null, null, page)).willReturn(emptyPage());
        given(qnaQueries.listUnansweredQnas(page)).willReturn(emptyPage());
        given(qnaQueries.listQnasByUser(100L, page)).willReturn(emptyPage());
        given(reviewQueries.listReviews(page)).willReturn(emptyPage());
        var pageable = PageRequest.of(0, 10);

        assertThat(announcementController.listAnnouncements(null, pageable).getBody().total()).isZero();
        assertThat(qnaController.listQnas(null, null, pageable).getBody().total()).isZero();
        assertThat(qnaController.listMyQnas(null, null, pageable).getBody().total()).isZero();
        assertThat(qnaController.listUnansweredQnas(pageable).getBody().total()).isZero();
        assertThat(qnaController.listQnasByUser(100L, pageable).getBody().total()).isZero();
        assertThat(reviewController.listReviews(pageable).getBody().total()).isZero();
    }

    private static <T> PageResult<T> emptyPage() {
        return PageResult.of(List.of(), PageQuery.of(0, 10, List.of()), 0);
    }
}
