package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.ClassEnrollmentPreview;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.dto.response.SemanticExecution.ClassEnrollmentEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.ClassEnrollmentOutcome;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.ai.application.service.ClassEnrollmentTargets;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class SemanticClassEnrollmentReader implements SemanticDomainReader {
    private static final String POPULATION = "class_enrollment_preview";
    private final AuthService accounts;
    private final ClassEnrollmentTargets targets;

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof ClassEnrollmentPreview;
    }

    @Override
    public Class<ClassEnrollmentEvidence> valueType(SemanticQuery query) {
        return ClassEnrollmentEvidence.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        if (!(query instanceof ClassEnrollmentPreview preview) || (preview.studentName() == null || preview.className() == null)) {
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
        var query = (ClassEnrollmentPreview) plan.query();
        if (query.studentName() == null || query.className() == null) throw new AiException(AiErrorCode.INVALID_TOOL);
        var value = targets.resolve(query);
        return new Result(query.metric(), query, POPULATION, List.of(), value, scope, Instant.now(),
                value.outcome() == ClassEnrollmentOutcome.READY);
    }

    @Override
    public String render(Result result) {
        var preview = (ClassEnrollmentEvidence) result.values();
        return switch (preview.outcome()) {
            case READY -> preview.studentName() + " 학생을 " + preview.className() + "에 수강 등록할 준비가 됐습니다.";
            case STUDENT_NOT_FOUND -> "해당 이름의 재원 학생을 찾지 못했습니다.";
            case CLASS_NOT_FOUND -> "해당 이름의 수업을 찾지 못했습니다.";
            case AMBIGUOUS -> "같은 이름의 학생이나 수업이 여러 개라 등록 대상을 확정할 수 없습니다.";
            case ALREADY_REGISTERED -> "해당 학생과 수업에 이미 수강 기록이 있습니다.";
        };
    }
}
