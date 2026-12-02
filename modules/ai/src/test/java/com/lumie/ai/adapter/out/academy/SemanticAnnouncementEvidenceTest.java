package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.application.service.ClassCancellationNoticeTargets;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.classroom.api.ClassService;
import com.lumie.classroom.api.ClassService.ChatbotClassMatch;
import com.lumie.classroom.api.ClassService.ChatbotClassMatches;
import com.lumie.classroom.api.ClassService.ChatbotClassName;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.content.api.ContentChatbotService;
import com.lumie.content.api.ContentChatbotService.AnnouncementGroups;
import com.lumie.content.api.ContentChatbotService.Audience;
import com.lumie.content.api.ContentChatbotService.Reference;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SemanticAnnouncementEvidenceTest {
    private static final String TENANT = "notice-test";
    private static final String CLASS = "A반";
    private static final String NOTICE = "겨울 특강";
    private static final String GROUPS = "announcement_groups";
    private static final String TARGETS = "announcement_target_names";
    private static final String WEEKLY = "class_announcements_last_week";
    private static final long ACTOR = 41L;
    private static final long CLASS_ID = 21L;
    private static final long NOTICE_ID = 31L;
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private final AccessScope owner = new AccessScope(7L, ACTOR, "OWNER", List.of(), List.of(), true);
    private final AccessScope instructor = new AccessScope(7L, ACTOR, "INSTRUCTOR", List.of(CLASS_ID), List.of(), true);
    private final AuthService accounts = mock(AuthService.class);
    private final ClassService classes = mock(ClassService.class);
    private final ContentChatbotService content = mock(ContentChatbotService.class);
    private final SemanticAnnouncementGroupsReader groups = new SemanticAnnouncementGroupsReader(classes, content, accounts);
    private final SemanticAnnouncementTargetNamesReader targets = new SemanticAnnouncementTargetNamesReader(classes, content, accounts);
    private final SemanticClassAnnouncementsLastWeekReader weekly =
            new SemanticClassAnnouncementsLastWeekReader(classes, content, accounts);

    @BeforeEach
    void authenticate() {
        TenantContextHolder.setTenant(TENANT);
        TenantContextHolder.setTenantId(7L);
        when(accounts.getActiveUserRole(ACTOR)).thenReturn(Optional.of("OWNER"));
    }

    @AfterEach
    void clear() {
        TenantContextHolder.clear();
    }

    @Test
    void audienceViewsRequireTheCurrentOwnerOrManagerBeforeReadingContent() {
        var state = SemanticConversationState.empty(0);
        var group = new SemanticQuery.AnnouncementGroups(CLASS);
        var target = new SemanticQuery.AnnouncementTargetNames(NOTICE);
        var lastWeek = new SemanticQuery.ClassAnnouncementsLastWeek(CLASS);
        assertThat(groups.prepare(group, 0, owner, state).resolution()).isEqualTo(Resolution.READY);
        assertThat(targets.prepare(target, 0, owner, state).resolution()).isEqualTo(Resolution.READY);
        assertThat(weekly.prepare(lastWeek, 0, owner, state).resolution()).isEqualTo(Resolution.READY);
        assertThat(groups.prepare(group, 0, instructor, state).resolution()).isEqualTo(Resolution.LIMITED);
        assertThat(targets.prepare(target, 0, instructor, state).resolution()).isEqualTo(Resolution.LIMITED);
        assertThat(weekly.prepare(lastWeek, 0, instructor, state).resolution()).isEqualTo(Resolution.LIMITED);
        when(accounts.getActiveUserRole(ACTOR)).thenReturn(Optional.of("INSTRUCTOR"));
        assertThatThrownBy(() -> lookup(groups, group, GROUPS)).isInstanceOf(AiException.class);
        assertThatThrownBy(() -> lookup(targets, target, TARGETS)).isInstanceOf(AiException.class);
        assertThatThrownBy(() -> lookup(weekly, lastWeek, WEEKLY)).isInstanceOf(AiException.class);
        verifyNoInteractions(classes, content);
    }

    @Test
    void groupsDoNotTreatAcademyWideAnnouncementsAsClassOnly() {
        var query = new SemanticQuery.AnnouncementGroups(CLASS);
        when(classes.findExactChatbotClasses(TENANT, CLASS, null)).thenReturn(new ChatbotClassMatches(List.of(), 0));
        assertThat(groups.render(lookup(groups, query, GROUPS))).contains("반을 찾지 못했습니다");
        when(classes.findExactChatbotClasses(TENANT, CLASS, null)).thenReturn(classMatches(2));
        var ambiguous = lookup(groups, query, GROUPS);
        assertThat(ambiguous.complete()).isFalse();
        assertThat(groups.render(ambiguous)).contains("여러 개");
        verifyNoInteractions(content);

        when(classes.findExactChatbotClasses(TENANT, CLASS, null)).thenReturn(classMatches(1));
        when(content.announcementGroups(CLASS_ID, 50)).thenReturn(
                new AnnouncementGroups(List.of("전체 휴일"), List.of(), false, false),
                new AnnouncementGroups(List.of("전체 휴일"), List.of(NOTICE), false, true),
                new AnnouncementGroups(List.of("전체 휴일"), List.of(NOTICE), true, false));
        var empty = lookup(groups, query, GROUPS);
        assertThat(empty.complete()).isTrue();
        assertThat(groups.render(empty)).contains("학원 전체 공지\n• 전체 휴일", "A반이 대상인 공지\n해당 공지가 없습니다");
        var classLimited = lookup(groups, query, GROUPS);
        assertThat(classLimited.complete()).isFalse();
        assertThat(groups.render(classLimited)).contains("A반이 대상인 공지\n• 겨울 특강", "일부 공지만");
        assertThat(lookup(groups, query, GROUPS).complete()).isFalse();
    }

    @Test
    void targetNamesDistinguishAcademyAudienceAndARestrictedNoticeWithoutTargets() {
        var query = new SemanticQuery.AnnouncementTargetNames(NOTICE);
        assertThat(targets.render(lookup(targets, query, TARGETS))).contains("공지를 찾지 못했습니다");
        var notice = new Reference(NOTICE_ID, NOTICE);
        when(content.findAnnouncements(NOTICE)).thenReturn(List.of(notice, new Reference(32L, NOTICE)));
        var ambiguous = lookup(targets, query, TARGETS);
        assertThat(ambiguous.complete()).isFalse();
        assertThat(targets.render(ambiguous)).contains("여러 개");
        when(content.findAnnouncements(NOTICE)).thenReturn(List.of(notice));
        assertThatThrownBy(() -> lookup(targets, query, TARGETS)).isInstanceOf(AiException.class);

        when(content.announcementAudience(NOTICE_ID)).thenReturn(Optional.of(new Audience("ALL", 0)),
                Optional.of(new Audience("TARGETED", 0)), Optional.of(new Audience("TARGETED", 2)),
                Optional.of(new Audience("TARGETED", 2)), Optional.of(new Audience("TARGETED", 1)));
        assertThat(targets.render(lookup(targets, query, TARGETS))).contains("학원 전체 학생에게 공개");
        assertThat(targets.render(lookup(targets, query, TARGETS))).contains("남은 대상 반이 없어");
        when(content.announcementTargetClassIds(NOTICE_ID, 50)).thenReturn(List.of(CLASS_ID));
        assertThat(targets.render(lookup(targets, query, TARGETS))).contains("2개의 이름을 확인할 수 없습니다");
        when(classes.chatbotClassNames(List.of(CLASS_ID))).thenReturn(List.of(new ChatbotClassName(CLASS_ID, CLASS)));
        var partial = lookup(targets, query, TARGETS);
        assertThat(partial.complete()).isFalse();
        assertThat(targets.render(partial)).contains("공개 대상 반은 A반", "대상 반 1개");
        var complete = lookup(targets, query, TARGETS);
        assertThat(complete.complete()).isTrue();
        assertThat(targets.render(complete)).contains("공개 대상 반은 A반");
    }

    @Test
    void lastWeekUsesThePreviousSeoulCalendarWeekAndCapsDisplayedTitles() {
        var query = new SemanticQuery.ClassAnnouncementsLastWeek(CLASS);
        when(classes.findExactChatbotClasses(TENANT, CLASS, null)).thenReturn(new ChatbotClassMatches(List.of(), 0));
        assertThat(weekly.render(lookup(weekly, query, WEEKLY))).contains("반을 찾지 못했습니다");
        when(classes.findExactChatbotClasses(TENANT, CLASS, null)).thenReturn(classMatches(2));
        assertThat(weekly.render(lookup(weekly, query, WEEKLY))).contains("여러 개");
        verifyNoInteractions(content);
        when(classes.findExactChatbotClasses(TENANT, CLASS, null)).thenReturn(classMatches(1));
        assertThat(weekly.render(lookup(weekly, query, WEEKLY))).contains("해당 공지가 없습니다");

        when(content.classAnnouncementTitlesDuring(eq(CLASS_ID), any(), any(), eq(51))).thenAnswer(call -> {
            Instant from = call.getArgument(1);
            Instant until = call.getArgument(2);
            assertThat(from.atZone(SEOUL).getDayOfWeek()).isEqualTo(DayOfWeek.MONDAY);
            assertThat(from.atZone(SEOUL).toLocalTime()).isEqualTo(LocalTime.MIDNIGHT);
            assertThat(Duration.between(from, until)).isEqualTo(Duration.ofDays(7));
            return IntStream.rangeClosed(1, 51).mapToObj(i -> "주간 공지 " + i).toList();
        });
        var limited = lookup(weekly, query, WEEKLY);
        assertThat(limited.complete()).isFalse();
        assertThat(weekly.render(limited)).contains("한국 시간", "주간 공지 50", "일부 공지만")
                .doesNotContain("주간 공지 51");
    }

    @Test
    void cancellationPreviewRequiresCurrentRoleAndAnUnambiguousClass() {
        var preview = new SemanticClassCancellationNoticePreviewReader(new ClassCancellationNoticeTargets(classes), accounts);
        var query = new SemanticQuery.ClassCancellationNoticePreview(CLASS);
        var state = SemanticConversationState.empty(0);
        assertThat(preview.prepare(query, 0, owner, state).resolution()).isEqualTo(Resolution.READY);
        assertThat(preview.prepare(query, 0, instructor, state).resolution()).isEqualTo(Resolution.LIMITED);
        assertThatThrownBy(() -> preview.prepare(new SemanticQuery.ClassCancellationNoticePreview(null), 0, owner, state))
                .isInstanceOf(AiException.class);
        when(accounts.getActiveUserRole(ACTOR)).thenReturn(Optional.of("INSTRUCTOR"));
        assertThatThrownBy(() -> lookup(preview, query, "class_cancellation_notice_preview")).isInstanceOf(AiException.class);
        verifyNoInteractions(classes, content);

        when(accounts.getActiveUserRole(ACTOR)).thenReturn(Optional.of("OWNER"));
        when(classes.findExactChatbotClasses(TENANT, CLASS, null)).thenReturn(new ChatbotClassMatches(List.of(), 0), classMatches(2));
        var absent = lookup(preview, query, "class_cancellation_notice_preview");
        assertThat(absent.complete()).isFalse();
        assertThat(preview.render(absent)).contains("반을 찾지 못했습니다");
        var ambiguous = lookup(preview, query, "class_cancellation_notice_preview");
        assertThat(ambiguous.complete()).isFalse();
        assertThat(preview.render(ambiguous)).contains("여러 개");
    }

    @Test
    void cancellationDateAndAudienceFollowTheSeoulCalendarForTheExactClass() {
        when(classes.findExactChatbotClasses(TENANT, CLASS, null)).thenReturn(classMatches(1));
        var targets = new ClassCancellationNoticeTargets(classes);
        var beforeMidnight = targets.resolve(CLASS, Instant.parse("2026-12-02T14:59:59Z"));
        var afterMidnight = targets.resolve(CLASS, Instant.parse("2026-12-02T15:00:00Z"));
        assertThat(beforeMidnight.target().cancellationDate()).isEqualTo(java.time.LocalDate.of(2026, 12, 3));
        assertThat(afterMidnight.target().cancellationDate()).isEqualTo(java.time.LocalDate.of(2026, 12, 4));
        assertThat(afterMidnight.target().classId()).isEqualTo(CLASS_ID);

        var preview = new SemanticClassCancellationNoticePreviewReader(targets, accounts);
        var result = lookup(preview, new SemanticQuery.ClassCancellationNoticePreview(CLASS), "class_cancellation_notice_preview");
        var payload = (ClassCancellationNoticeEvidence) result.values();
        assertThat(payload.target().cancellationDate()).isEqualTo(result.asOf().atZone(SEOUL).toLocalDate().plusDays(1));
        assertThat(preview.render(result)).contains("A반에만 공개할", "미리보기", payload.target().cancellationDate().toString());
        verifyNoInteractions(content);
    }

    private static ChatbotClassMatches classMatches(long total) {
        return new ChatbotClassMatches(List.of(new ChatbotClassMatch(CLASS_ID, CLASS, null, null)), total);
    }

    private Result lookup(SemanticDomainReader reader, SemanticQuery query, String population) {
        return reader.read(new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(), population, owner.stamp()), owner);
    }
}
