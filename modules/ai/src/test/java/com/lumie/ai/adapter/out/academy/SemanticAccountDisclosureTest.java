package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.AccountProjection;
import com.lumie.ai.application.dto.request.SemanticQuery.CurrentAccountDetails;
import com.lumie.ai.application.dto.request.SemanticQuery.QuestionAuthorCheck;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.Identified;
import com.lumie.ai.application.dto.response.SemanticExecution.QuestionAuthorEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.QuestionAuthorOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.Resolution;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.content.api.ContentChatbotService;
import com.lumie.content.api.ContentChatbotService.QuestionAuthor;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SemanticAccountDisclosureTest {
    private static final String OWN_ACCOUNT = "authenticated_account";
    private static final String AUTHOR = "question_author_check";
    private static final long ACTOR = 41L;
    private static final long AUTHOR_ID = 51L;
    private static final String TITLE = "가상 질문";
    private final AuthService accounts = mock(AuthService.class);
    private final ContentChatbotService content = mock(ContentChatbotService.class);
    private final SemanticCurrentAccountReader ownAccount = new SemanticCurrentAccountReader(accounts);
    private final SemanticQuestionAuthorCheckReader author = new SemanticQuestionAuthorCheckReader(content, accounts);
    private final AccessScope owner = scope(7L, "OWNER", true);

    @BeforeEach
    void tenant() {
        TenantContextHolder.setTenant("account-test");
        TenantContextHolder.setTenantId(7L);
    }

    @AfterEach
    void clear() {
        TenantContextHolder.clear();
    }

    @Test
    void ownAccountRequiresTheCurrentTenantAndAnExplicitSupportedProjection() {
        var name = new CurrentAccountDetails(AccountProjection.DISPLAY_NAME);
        for (var denied : List.of(scope(9L, "OWNER", true), scope(7L, "STUDENT", true), scope(7L, "OWNER", false))) {
            assertThatThrownBy(() -> ownAccount.read(plan(name, OWN_ACCOUNT, denied), denied))
                    .isInstanceOf(AiException.class);
        }
        assertThatThrownBy(() -> ownAccount.read(plan(new CurrentAccountDetails(null), OWN_ACCOUNT, owner), owner))
                .isInstanceOf(AiException.class);
        verifyNoInteractions(accounts, content);
    }

    @Test
    void roleComesFromTheAuthenticatedActorAndNameLookupUsesOnlyThatActor() {
        var instructor = scope(7L, "INSTRUCTOR", true);
        var role = new CurrentAccountDetails(AccountProjection.ROLE);
        var roleResult = ownAccount.read(plan(role, OWN_ACCOUNT, instructor), instructor);
        assertThat(ownAccount.render(roleResult)).contains("내 계정의 역할은 INSTRUCTOR");
        verifyNoInteractions(accounts);

        var name = new CurrentAccountDetails(AccountProjection.DISPLAY_NAME);
        var plan = plan(name, OWN_ACCOUNT, instructor);
        var unavailable = ownAccount.read(plan, instructor);
        assertThat(((Identified) unavailable.values()).name()).isNull();
        assertThat(ownAccount.render(unavailable)).contains("표시 이름을 확인할 수 없습니다");
        when(accounts.getUserDisplayName(ACTOR)).thenReturn(Optional.of("가상 담당자"));
        assertThat(ownAccount.render(ownAccount.read(plan, instructor))).contains("표시 이름은 가상 담당자");
        verifyNoInteractions(content);
    }

    @Test
    void authorLookupIsRestrictedBeforeReadingTheQuestion() {
        var query = new QuestionAuthorCheck(TITLE);
        var state = SemanticConversationState.empty(0);
        var instructor = scope(7L, "INSTRUCTOR", true);
        assertThat(author.prepare(query, 0, owner, state).resolution()).isEqualTo(Resolution.READY);
        assertThat(author.prepare(query, 0, instructor, state).resolution()).isEqualTo(Resolution.LIMITED);
        assertThatThrownBy(() -> author.prepare(new QuestionAuthorCheck(null), 0, owner, state))
                .isInstanceOf(AiException.class);
        assertThatThrownBy(() -> author.read(plan(query, AUTHOR, instructor), instructor)).isInstanceOf(AiException.class);
        when(accounts.getActiveUserRole(ACTOR)).thenReturn(Optional.of("MANAGER"));
        assertThatThrownBy(() -> author.read(plan(query, AUTHOR, owner), owner)).isInstanceOf(AiException.class);
        verifyNoInteractions(content);
    }

    @Test
    void authorLookupDistinguishesAmbiguousTitlesAndMissingAccountWithoutGuessingAName() {
        var query = new QuestionAuthorCheck(TITLE);
        var plan = plan(query, AUTHOR, owner);
        when(accounts.getActiveUserRole(ACTOR)).thenReturn(Optional.of("OWNER"));
        assertThat(author.render(author.read(plan, owner))).contains("질문을 찾지 못했습니다");
        when(content.exactQuestionAuthors(TITLE)).thenReturn(List.of(
                new QuestionAuthor(TITLE, AUTHOR_ID), new QuestionAuthor(TITLE, 52L)));
        var ambiguous = author.read(plan, owner);
        assertThat(ambiguous.complete()).isFalse();
        assertThat(author.render(ambiguous)).contains("여러 개");

        when(content.exactQuestionAuthors(TITLE)).thenReturn(
                List.of(new QuestionAuthor(TITLE, null)), List.of(new QuestionAuthor(TITLE, AUTHOR_ID)));
        assertThat(author.render(author.read(plan, owner))).contains("이름을 복구할 수 없습니다");
        when(accounts.getUserDisplayName(AUTHOR_ID)).thenReturn(Optional.empty(), Optional.of(" "), Optional.of("가상 작성자"));
        assertThat(author.render(author.read(plan, owner))).contains("이름을 복구할 수 없습니다");
        assertThat(author.render(author.read(plan, owner))).contains("이름을 복구할 수 없습니다");
        var found = author.read(plan, owner);
        assertThat(found.values()).isEqualTo(new QuestionAuthorEvidence(QuestionAuthorOutcome.FOUND, TITLE, "가상 작성자"));
        assertThat(author.render(found)).contains("가상 작성자");
    }

    private static ResolvedPlan plan(SemanticQuery query, String population, AccessScope scope) {
        return new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(), population, scope.stamp());
    }

    private static AccessScope scope(long tenant, String role, boolean complete) {
        return new AccessScope(tenant, ACTOR, role, List.of(), List.of(), complete);
    }
}
