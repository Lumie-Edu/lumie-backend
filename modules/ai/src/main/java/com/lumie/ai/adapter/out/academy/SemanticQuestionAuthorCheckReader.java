package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.QuestionAuthorCheck;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.QuestionAuthorEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.QuestionAuthorOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.content.api.ContentAssistantService;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Component
@RequiredArgsConstructor
public class SemanticQuestionAuthorCheckReader implements SemanticDomainReader {
    private static final String POPULATION = "question_author_check";
    private final ContentAssistantService content;
    private final AuthService accounts;

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof QuestionAuthorCheck;
    }

    @Override
    public Class<QuestionAuthorEvidence> valueType(SemanticQuery query) {
        return QuestionAuthorEvidence.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        if (!(query instanceof QuestionAuthorCheck impact) || impact.questionTitle() == null) {
            throw new AiException(AiErrorCode.INVALID_TOOL);
        }
        return authorizeCanonical(query, POPULATION, List.of(), scope)
                ? Material.ready(POPULATION, List.of()) : Material.limited(null);
    }

    @Override
    public boolean authorizeCanonical(SemanticQuery query, String population,
            List<CanonicalReference> references, AccessScope scope) {
        return supports(query) && POPULATION.equals(population) && references.isEmpty() && scope.complete()
                && ("OWNER".equals(scope.role()) || "MANAGER".equals(scope.role()));
    }

    @Override
    public boolean authorizeReference(SemanticQuery query, CanonicalReference reference, AccessScope scope) {
        return false;
    }

    @Override
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ)
    public Result read(ResolvedPlan plan, AccessScope scope) {
        if (!authorize(plan, scope) || accounts.getActiveUserRole(scope.actorId()).filter(scope.role()::equals).isEmpty()) {
            throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        }
        var query = (QuestionAuthorCheck) plan.query();
        if (query.questionTitle() == null) throw new AiException(AiErrorCode.INVALID_TOOL);
        var value = impact(query.questionTitle());
        return new Result(query.metric(), query, POPULATION, List.of(), value, scope, Instant.now(),
                value.outcome() != QuestionAuthorOutcome.AMBIGUOUS);
    }

    private QuestionAuthorEvidence impact(String title) {
        var questions = content.exactQuestionAuthors(title);
        if (questions.size() != 1) {
            return new QuestionAuthorEvidence(questions.isEmpty() ? QuestionAuthorOutcome.NOT_FOUND
                    : QuestionAuthorOutcome.AMBIGUOUS, title, null);
        }
        var question = questions.getFirst();
        var authorId = question.authorAccountId();
        if (authorId == null) return new QuestionAuthorEvidence(QuestionAuthorOutcome.UNAVAILABLE, question.title(), null);
        return accounts.getUserDisplayName(authorId).filter(name -> !name.isBlank())
                .map(name -> new QuestionAuthorEvidence(QuestionAuthorOutcome.FOUND, question.title(), name))
                .orElseGet(() -> new QuestionAuthorEvidence(QuestionAuthorOutcome.UNAVAILABLE, question.title(), null));
    }

    @Override
    public String render(Result result) {
        var value = (QuestionAuthorEvidence) result.values();
        return switch (value.outcome()) {
            case NOT_FOUND -> "해당 이름의 질문을 찾지 못했습니다.";
            case AMBIGUOUS -> "같은 제목의 질문이 여러 개라 대상을 확인해 주세요.";
            case FOUND -> value.questionTitle() + "에 연결된 작성자 계정의 표시 이름은 " + value.authorName() + "입니다.";
            case UNAVAILABLE -> value.questionTitle() + " 질문은 남아 있는 작성자 계정이 확인되지 않아 이름을 복구할 수 없습니다.";
        };
    }
}
