package com.lumie.content.adapter.out.persistence;

import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.content.adapter.in.internal.ContentChatbotServiceAdapter;
import com.lumie.content.api.ContentChatbotService.*;
import com.lumie.content.domain.exception.ContentErrorCode;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ContentChatbotProjectionTest {
    private final ContentChatbotJpaRepository repository = mock(ContentChatbotJpaRepository.class);
    private final ContentChatbotServiceAdapter service =
            new ContentChatbotServiceAdapter(new ContentChatbotPersistenceAdapter(repository));
    private final Instant from = Instant.parse("2026-11-16T00:00:00Z");
    private final Instant until = from.plusSeconds(7 * 24 * 3600);

    @BeforeEach
    void tenant() {
        TenantContextHolder.setTenant("test");
        TenantContextHolder.setTenantId(7L);
    }

    @AfterEach
    void clearTenant() {
        TenantContextHolder.clear();
    }

    @Test
    void targetedAnnouncementsKeepTheirOwnClassPopulationAndIndependentGroupLimits() {
        var audience = mock(ContentChatbotJpaRepository.AudienceColumns.class);
        when(audience.getScope()).thenReturn("TARGETED");
        when(audience.getTargetCount()).thenReturn(2L);
        when(repository.announcementAudience(11)).thenReturn(Optional.of(audience));
        var effect = mock(ContentChatbotJpaRepository.ClassRemovalImpactColumns.class);
        when(effect.getLosingAllTargets()).thenReturn(1L);
        when(effect.getKeepingOtherTargets()).thenReturn(2L);
        when(repository.classRemovalAnnouncementImpact(5, "TARGETED")).thenReturn(effect);
        when(repository.classAnnouncementTitlesDuring(5, from, until, 51)).thenReturn(List.of("수업 공지"));
        when(repository.announcementTargetClassIds(11, 51)).thenReturn(List.of(5L, 7L));
        when(repository.academyAnnouncementTitles("ALL", 2)).thenReturn(List.of("학원 공지", "두 번째"));
        when(repository.classAnnouncementTitles("TARGETED", 5, 2)).thenReturn(List.of("A반 공지"));

        assertThat(service.announcementAudience(11)).contains(new Audience("TARGETED", 2));
        assertThat(service.classRemovalAnnouncementImpact(5)).isEqualTo(new ClassRemovalAnnouncementImpact(1, 2));
        assertThat(service.classAnnouncementTitlesDuring(5, from, until, 51)).containsExactly("수업 공지");
        assertThat(service.announcementTargetClassIds(11, 51)).containsExactly(5L, 7L);
        assertThat(service.announcementGroups(5, 1))
                .isEqualTo(new AnnouncementGroups(List.of("학원 공지"), List.of("A반 공지"), true, false));

        when(repository.academyAnnouncementTitles("ALL", 2)).thenReturn(List.of());
        when(repository.classAnnouncementTitles("TARGETED", 5, 2)).thenReturn(List.of("A반 공지", "두 번째"));
        assertThat(service.announcementGroups(5, 1))
                .isEqualTo(new AnnouncementGroups(List.of(), List.of("A반 공지"), false, true));
    }

    @Test
    void invalidIdsPeriodsAndLimitsAreRejectedWithoutReadingContent() {
        assertThatThrownBy(() -> service.classAnnouncementTitlesDuring(0, from, until, 51)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.classAnnouncementTitlesDuring(5, null, until, 51)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.classAnnouncementTitlesDuring(5, from, null, 51)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.classAnnouncementTitlesDuring(5, until, from, 51)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.announcementTargetClassIds(0, 51)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.announcementGroups(0, 1)).isInstanceOf(BusinessException.class);
        for (int limit : List.of(0, 52)) {
            assertThatThrownBy(() -> service.classAnnouncementTitlesDuring(5, from, until, limit)).isInstanceOf(BusinessException.class);
            assertThatThrownBy(() -> service.announcementTargetClassIds(11, limit)).isInstanceOf(BusinessException.class);
            assertThatThrownBy(() -> service.announcementGroups(5, limit)).isInstanceOf(BusinessException.class);
        }
        verifyNoInteractions(repository);
    }

    @Test
    void qnaProjectionPreservesAuthorAndCountWithoutTurningMissingDataIntoFacts() {
        var author = mock(ContentChatbotJpaRepository.QuestionAuthorColumns.class);
        when(author.getTitle()).thenReturn("질문");
        when(author.getAuthorAccountId()).thenReturn(91L);
        when(repository.exactQuestionAuthors("질문")).thenReturn(List.of(author));
        var unanswered = mock(ContentChatbotJpaRepository.UnansweredColumns.class);
        when(unanswered.getId()).thenReturn(11L);
        when(unanswered.getTitle()).thenReturn("질문");
        when(unanswered.getTotalCount()).thenReturn(3L);
        when(repository.unanswered(until, 5)).thenReturn(List.of(unanswered));
        when(repository.unansweredCount(until)).thenReturn(3L);
        var status = mock(ContentChatbotJpaRepository.QuestionStatusColumns.class);
        when(status.getAnswered()).thenReturn(true);
        when(status.getStudentComments()).thenReturn(1L);
        when(status.getStaffComments()).thenReturn(2L);
        when(repository.questionStatus(11)).thenReturn(Optional.of(status));
        var reference = mock(ContentChatbotJpaRepository.ReferenceColumns.class);
        when(reference.getId()).thenReturn(11L);
        when(reference.getTitle()).thenReturn("질문");
        when(repository.findQuestions("질문")).thenReturn(List.of(reference));
        when(repository.question(11)).thenReturn(Optional.of(reference));

        assertThat(service.exactQuestionAuthors("질문")).containsExactly(new QuestionAuthor("질문", 91L));
        assertThat(service.findQuestions("질문")).containsExactly(new Reference(11, "질문"));
        assertThat(service.question(11)).contains(new Reference(11, "질문"));
        assertThat(service.unanswered(until, 5)).isEqualTo(new UnansweredQuestions(List.of(new Reference(11, "질문")), 3));
        assertThat(service.unanswered(from, 5).totalCount()).isZero();
        assertThat(service.unansweredCount(until)).isEqualTo(3);
        assertThat(service.questionStatus(11)).contains(new QuestionStatus(true, 1, 2));
        assertThat(service.questionStatus(21)).isEmpty();
    }

    @Test
    void discussionTruncationAccountsForQuestionLengthAnswerLengthAndAnswerLimit() {
        var question = excerpt("본문");
        var answer = excerpt("답변");
        when(repository.questionExcerpt(11, 600)).thenReturn(Optional.of(question));
        when(repository.staffAnswerExcerpts(11, 600, 6)).thenReturn(List.of(answer));
        assertThat(service.questionDiscussion(11)).contains(new Discussion("본문", List.of("답변"), false));
        assertThat(service.questionDiscussion(21)).isEmpty();

        when(answer.getTruncated()).thenReturn(true);
        assertThat(service.questionDiscussion(11).orElseThrow().truncated()).isTrue();
        when(answer.getTruncated()).thenReturn(false);
        when(question.getTruncated()).thenReturn(true);
        assertThat(service.questionDiscussion(11).orElseThrow().truncated()).isTrue();
        when(question.getTruncated()).thenReturn(false);
        when(repository.staffAnswerExcerpts(11, 600, 6)).thenReturn(Collections.nCopies(6, answer));
        var capped = service.questionDiscussion(11).orElseThrow();
        assertThat(capped.answers()).hasSize(5);
        assertThat(capped.truncated()).isTrue();
    }

    @Test
    void reviewProjectionDistinguishesNoPopupOneSettingAndAmbiguity() {
        var row = mock(ContentChatbotJpaRepository.ReviewColumns.class);
        when(row.getTitle()).thenReturn("제목");
        when(row.getBody()).thenReturn("내용");
        when(row.getTruncated()).thenReturn(true);
        when(repository.recentReviews(from, 5, 600)).thenReturn(List.of(row));
        assertThat(service.recentReviews(from, 5)).containsExactly(new Text("제목", "내용", true));
        assertThat(service.reviewPopup()).isEmpty();
        when(repository.reviewPopups()).thenReturn(List.of(false));
        assertThat(service.reviewPopup()).contains(false);
        when(repository.reviewPopups()).thenReturn(List.of(true, false));
        assertThatThrownBy(service::reviewPopup).isInstanceOfSatisfying(BusinessException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(ContentErrorCode.REVIEW_POPUP_SETTING_AMBIGUOUS));
    }

    private ContentChatbotJpaRepository.ExcerptColumns excerpt(String body) {
        var row = mock(ContentChatbotJpaRepository.ExcerptColumns.class);
        when(row.getBody()).thenReturn(body);
        return row;
    }
}
