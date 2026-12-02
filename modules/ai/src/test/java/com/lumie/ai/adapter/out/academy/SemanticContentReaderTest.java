package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.Kind;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.Resolution;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.service.SemanticReferenceResolver;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.content.api.ContentChatbotService;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SemanticContentReaderTest {
    private final ContentChatbotService content = mock(ContentChatbotService.class);
    private final SemanticContentReader reader = new SemanticContentReader(content, new SemanticReferenceResolver());
    private final AccessScope owner = new AccessScope(7, 11, "OWNER", List.of(), List.of(), true);
    private final SemanticQuery.Target name = new SemanticQuery.Target("대상", false);
    private final ContentChatbotService.Reference item = new ContentChatbotService.Reference(21, "대상");
    private final SemanticConversationState empty = SemanticConversationState.empty(0);

    @Test
    void neverBroadensTargetedAnnouncementsToTheEntireAcademy() {
        var audience = new SemanticQuery.AnnouncementAudience(name);
        when(content.findAnnouncements("대상")).thenReturn(List.of(item));
        when(content.announcement(21)).thenReturn(Optional.of(item));
        when(content.announcementAudience(21))
                .thenReturn(Optional.of(new ContentChatbotService.Audience("ALL", 0)),
                        Optional.of(new ContentChatbotService.Audience("TARGETED", 0)),
                        Optional.of(new ContentChatbotService.Audience("TARGETED", 2)), Optional.empty());

        assertThat(text(audience)).contains("전체 학생에게 공개됩니다");
        assertThat(text(audience)).contains("남은 대상 반이 0개", "공개되지 않습니다");
        assertThat(text(audience)).contains("대상 반 2개", "공개되지 않습니다");
        assertThatThrownBy(() -> text(audience)).isInstanceOf(AiException.class);

        var readers = new SemanticQuery.AnnouncementReaderCount(name);
        when(content.announcementReaderCount(21)).thenReturn(OptionalLong.of(3), OptionalLong.empty());
        assertThat(text(readers)).contains("고유 열람 기록", "3명");
        assertThatThrownBy(() -> text(readers)).isInstanceOf(AiException.class);
        assertThat(reader.authorizeCanonical(audience, "announcement_audience",
                List.of(new CanonicalReference(Kind.QNA, 21)), owner)).isFalse();
        assertThat(reader.authorizeCanonical(audience, "wrong", List.of(), owner)).isFalse();
    }

    @Test
    void missingAmbiguousAndOutOfScopeTargetsDoNotBecomeExecutablePlans() {
        var query = new SemanticQuery.AnnouncementAudience(name);
        var instructor = new AccessScope(7, 12, "INSTRUCTOR", List.of(1L), List.of(2L), true);
        assertThat(reader.prepare(query, 0, instructor, empty).resolution()).isEqualTo(Resolution.LIMITED);
        assertThat(reader.prepare(new SemanticQuery.AnnouncementAudience(null), 0, owner, empty).resolution())
                .isEqualTo(Resolution.MISSING);
        assertThatThrownBy(() -> reader.prepare(new SemanticQuery.AnnouncementDraft(null, null), 0, owner, empty))
                .isInstanceOf(AiException.class);
        assertThatThrownBy(() -> reader.prepare(new SemanticQuery.QnaCategory(null), 0, owner, empty))
                .isInstanceOf(AiException.class);
        assertThatThrownBy(() -> reader.prepare(new SemanticQuery.ActiveCount(true), 0, owner, empty))
                .isInstanceOf(AiException.class);
        verifyNoInteractions(content);

        when(content.findAnnouncements("대상")).thenReturn(List.of(), List.of(item, new ContentChatbotService.Reference(22, "대상")),
                Collections.nCopies(22, item));
        assertThat(reader.prepare(query, 0, owner, empty).resolution()).isEqualTo(Resolution.NOT_FOUND);
        assertThat(reader.prepare(query, 0, owner, empty).resolution()).isEqualTo(Resolution.SELECTION);
        assertThat(reader.prepare(query, 0, owner, empty).resolution()).isEqualTo(Resolution.LIMITED);
    }

    @Test
    void questionResultsDistinguishCountsUnansweredThreadsAndStaffReplies() {
        var unanswered = new SemanticQuery.QnaUnanswered(null, false);
        when(content.unanswered(any(), eq(20))).thenReturn(new ContentChatbotService.UnansweredQuestions(List.of(), 0),
                new ContentChatbotService.UnansweredQuestions(List.of(item), 1),
                new ContentChatbotService.UnansweredQuestions(List.of(item), 4));
        assertThat(text(unanswered)).contains("0건");
        assertThat(text(unanswered)).contains("1건", "대상").doesNotContain("먼저 확인한");
        assertThat(text(unanswered)).contains("4건", "먼저 확인한");
        when(content.unansweredCount(any())).thenReturn(7L);
        assertThat(text(new SemanticQuery.QnaUnanswered(5, true))).contains("5시간", "7건");

        when(content.findQuestions("대상")).thenReturn(List.of(item));
        when(content.question(21)).thenReturn(Optional.of(item));
        when(content.questionStatus(21)).thenReturn(Optional.of(new ContentChatbotService.QuestionStatus(false, 2, 0)),
                Optional.of(new ContentChatbotService.QuestionStatus(true, 2, 1)));
        var status = new SemanticQuery.QnaAnswerStatus(name);
        assertThat(text(status)).contains("상태는 미답변", "학생 댓글 2개");
        assertThat(text(status)).contains("상태는 답변 완료", "직원 댓글 1개");

        var summary = new SemanticQuery.QnaSummary(name);
        when(content.questionDiscussion(21)).thenReturn(Optional.of(new ContentChatbotService.Discussion("질문", List.of(), false)),
                Optional.of(new ContentChatbotService.Discussion("질문", List.of("직원 답변 내용"), true)));
        assertThat(text(summary)).contains("등록된 직원 답변이 없습니다");
        assertThat(text(summary)).contains("직원 답변 내용", "일부 내용만");
    }

    @Test
    void reviewAndDraftAnswersPreserveUnconfiguredStateAndDoNotClaimWrites() {
        var reviews = new SemanticQuery.RecentReviews();
        var excerpt = new ContentChatbotService.Text("제목", "내용", false);
        when(content.recentReviews(any(), eq(6))).thenReturn(List.of(), List.of(excerpt),
                Collections.nCopies(6, excerpt), List.of(new ContentChatbotService.Text("제목", "내용", true)));
        assertThat(text(reviews)).contains("리뷰가 없습니다");
        assertThat(text(reviews)).contains("제목", "내용").doesNotContain("일부만");
        assertThat(text(reviews)).contains("일부만");
        assertThat(text(reviews)).contains("일부만");

        var popup = new SemanticQuery.ReviewPopup();
        when(content.reviewPopup()).thenReturn(Optional.empty(), Optional.of(true), Optional.of(false));
        assertThat(text(popup)).contains("저장된 리뷰 팝업 설정이 없습니다");
        assertThat(text(popup)).contains("켜져 있습니다");
        assertThat(text(popup)).contains("꺼져 있습니다");
        assertThat(text(new SemanticQuery.ReviewAcademyScope())).contains("학원마다");
        assertThat(text(new SemanticQuery.ReviewAverageRating())).contains("평점을 계산할 수 없습니다");
        assertThat(text(new SemanticQuery.ReviewDeleteGuard())).contains("삭제된 리뷰는 없습니다");
        assertThat(text(new SemanticQuery.AnnouncementDraft("제목", "본문"))).contains("아직 게시하지 않았습니다", "본문");
        when(content.hasLegacyQuestionCategory("라벨")).thenReturn(true, false);
        assertThat(text(new SemanticQuery.QnaCategory("라벨"))).contains("자유 형식 라벨입니다");
        assertThat(text(new SemanticQuery.QnaCategory("라벨"))).contains("라벨을 확인하지 못했습니다");
    }

    private String text(SemanticQuery query) {
        var material = reader.prepare(query, 0, owner, empty);
        assertThat(material.resolution()).isEqualTo(Resolution.READY);
        var plan = new ResolvedPlan(UUID.randomUUID(), 0, query, material.resources(), material.population(), owner.stamp());
        Result result = reader.read(plan, owner);
        assertThat(result.values()).isInstanceOf(reader.valueType(query));
        return reader.render(result);
    }
}
