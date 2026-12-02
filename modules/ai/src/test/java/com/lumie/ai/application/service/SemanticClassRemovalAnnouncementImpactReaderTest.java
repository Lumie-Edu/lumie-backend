package com.lumie.ai.application.service;

import com.lumie.ai.adapter.out.academy.SemanticClassRemovalAnnouncementImpactReader;
import com.lumie.ai.application.dto.request.SemanticQuery.ClassRemovalAnnouncementImpact;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.ClassRemovalAnnouncementEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.ClassRemovalOutcome;
import com.lumie.auth.api.AuthService;
import com.lumie.classroom.api.ClassService;
import com.lumie.classroom.api.ClassService.AssistantClassMatch;
import com.lumie.classroom.api.ClassService.AssistantClassMatches;
import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.content.api.ContentAssistantService;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SemanticClassRemovalAnnouncementImpactReaderTest {
    private static final String TENANT = "fixture";
    private final ClassService classes = mock(ClassService.class);
    private final ContentAssistantService content = mock(ContentAssistantService.class);
    private final AuthService accounts = mock(AuthService.class);
    private final SemanticClassRemovalAnnouncementImpactReader reader =
            new SemanticClassRemovalAnnouncementImpactReader(classes, content, accounts);
    private final AccessScope owner = new AccessScope(7L, 41L, "OWNER", List.of(), List.of(), true);
    private final ClassRemovalAnnouncementImpact query = new ClassRemovalAnnouncementImpact("B반");

    @Test
    void contentReceivesOnlyTheResolvedClassId() {
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        when(classes.findExactAssistantClasses(TENANT, "B반", null)).thenReturn(
                new AssistantClassMatches(List.of(new AssistantClassMatch(70L, "B반", null, null)), 1));
        when(content.classRemovalAnnouncementImpact(70L)).thenReturn(
                new ContentAssistantService.ClassRemovalAnnouncementImpact(2, 3));

        var result = TenantContextHolder.withinContext(TENANT, 7L, () -> reader.read(plan(owner), owner));

        assertThat(result.values()).isEqualTo(new ClassRemovalAnnouncementEvidence(ClassRemovalOutcome.FOUND, "B반", 2, 3));
        assertThat(reader.render(result)).contains("공지 본문은 남고", "학생에게 숨겨지고", "남은 대상 반 학생", "학원 전체 공지");
        var chain = inOrder(classes, content);
        chain.verify(classes).findExactAssistantClasses(TENANT, "B반", null);
        chain.verify(content).classRemovalAnnouncementImpact(70L);
    }

    @Test
    void ambiguousClassDoesNotReadAnnouncements() {
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        when(classes.findExactAssistantClasses(TENANT, "B반", null)).thenReturn(new AssistantClassMatches(List.of(), 2));
        var result = TenantContextHolder.withinContext(TENANT, 7L, () -> reader.read(plan(owner), owner));
        assertThat(result.complete()).isFalse();
        assertThat(result.values()).isEqualTo(new ClassRemovalAnnouncementEvidence(ClassRemovalOutcome.AMBIGUOUS, "B반", 0, 0));
        verifyNoInteractions(content);
    }

    @Test
    void instructorCannotReadTenantWideAnnouncementImpact() {
        var instructor = new AccessScope(7L, 41L, "INSTRUCTOR", List.of(), List.of(), true);
        assertThatThrownBy(() -> reader.read(plan(instructor), instructor)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(classes, content, accounts);
    }

    private ResolvedPlan plan(AccessScope scope) {
        return new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(),
                "class_removal_announcement_impact", scope.stamp());
    }
}
