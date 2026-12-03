package com.lumie.content.adapter.out.persistence;

import com.lumie.common.paging.PageQuery;
import com.lumie.content.domain.entity.Announcement;
import com.lumie.content.domain.entity.QnaBoard;
import com.lumie.content.domain.entity.Review;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
class ContentPagingPersistenceAdapterTest {

    @Mock private AnnouncementJpaRepository announcements;
    @Mock private QnaBoardJpaRepository qnas;
    @Mock private ReviewJpaRepository reviews;
    @InjectMocks private AnnouncementPersistenceAdapter announcementAdapter;
    @InjectMocks private QnaBoardPersistenceAdapter qnaAdapter;
    @InjectMocks private ReviewPersistenceAdapter reviewAdapter;

    @Test
    void announcementQueriesConvertEveryPageShape() {
        var query = PageQuery.of(0, 10, List.of());
        var pageable = PageRequest.of(0, 10);
        var springPage = Page.<Announcement>empty(pageable);
        given(announcements.findAllOrderByImportantDescCreatedAtDesc(pageable)).willReturn(springPage);
        given(announcements.findByIsItAssetAnnouncementOrderByImportantDescCreatedAtDesc(true, pageable))
                .willReturn(springPage);
        given(announcements.findAcademyWide(pageable)).willReturn(springPage);
        given(announcements.findVisibleToClasses(List.of(5L), pageable)).willReturn(springPage);
        given(announcements.findAcademyWideByIsAsset(false, pageable)).willReturn(springPage);
        given(announcements.findVisibleToClassesByIsAsset(true, List.of(5L), pageable)).willReturn(springPage);

        assertThat(announcementAdapter.findAllOrderByImportantDescCreatedAtDesc(query).items()).isEmpty();
        assertThat(announcementAdapter.findByIsItAssetAnnouncementOrderByImportantDescCreatedAtDesc(true, query)
                .items()).isEmpty();
        assertThat(announcementAdapter.findAcademyWide(query).items()).isEmpty();
        assertThat(announcementAdapter.findVisibleToClasses(List.of(5L), query).items()).isEmpty();
        assertThat(announcementAdapter.findAcademyWideByIsAsset(false, query).items()).isEmpty();
        assertThat(announcementAdapter.findVisibleToClassesByIsAsset(true, List.of(5L), query).items()).isEmpty();
    }

    @Test
    void qnaAndReviewQueriesConvertPagesAndCountCommentsWithoutLoadingCollections() {
        var query = PageQuery.of(0, 10, List.of());
        var pageable = PageRequest.of(0, 10);
        var qnaPage = Page.<QnaBoard>empty(pageable);
        var reviewPage = Page.<Review>empty(pageable);
        given(qnas.findByIdWithComments(1L)).willReturn(Optional.empty());
        given(qnas.findByQnaUserId(2L, pageable)).willReturn(qnaPage);
        given(qnas.findByIsAnsweredFalse(pageable)).willReturn(qnaPage);
        given(qnas.countCommentsByBoardIds(List.of(3L))).willReturn(List.of(new QnaBoardJpaRepository.CommentCount() {
            @Override
            public Long getBoardId() {
                return 3L;
            }

            @Override
            public long getTotal() {
                return 2L;
            }
        }));
        given(reviews.findAll(pageable)).willReturn(reviewPage);

        assertThat(qnaAdapter.findByIdWithComments(1L)).isEmpty();
        assertThat(qnaAdapter.findByQnaUserId(2L, query).items()).isEmpty();
        assertThat(qnaAdapter.findByIsAnsweredFalse(query).items()).isEmpty();
        assertThat(qnaAdapter.countCommentsByBoardIds(List.of())).isEmpty();
        assertThat(qnaAdapter.countCommentsByBoardIds(List.of(3L))).containsEntry(3L, 2);
        assertThat(reviewAdapter.findAll(query).items()).isEmpty();
    }
}
