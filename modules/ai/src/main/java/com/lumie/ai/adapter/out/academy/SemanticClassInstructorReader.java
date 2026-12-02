package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.ClassInstructor;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.ClassInstructorEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.ClassInstructorOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.classroom.api.ClassService;
import com.lumie.staff.api.StaffService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Component
@RequiredArgsConstructor
public class SemanticClassInstructorReader implements SemanticDomainReader {
    private static final String POPULATION = "current_class_instructor";
    private final ClassService classes;
    private final StaffService staff;
    private final AuthService accounts;

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof ClassInstructor;
    }

    @Override
    public Class<ClassInstructorEvidence> valueType(SemanticQuery query) {
        return ClassInstructorEvidence.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        if (!(query instanceof ClassInstructor instructor) || instructor.className() == null) {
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
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ)
    public Result read(ResolvedPlan plan, AccessScope scope) {
        if (!authorize(plan, scope) || accounts.getActiveUserRole(scope.actorId()).filter(scope.role()::equals).isEmpty()) {
            throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        }
        var query = (ClassInstructor) plan.query();
        if (query.className() == null) throw new AiException(AiErrorCode.INVALID_TOOL);
        var value = instructor(query.className());
        boolean complete = value.outcome() != ClassInstructorOutcome.AMBIGUOUS
                && value.outcome() != ClassInstructorOutcome.NAME_UNAVAILABLE;
        return new Result(query.metric(), query, POPULATION, List.of(), value, scope, Instant.now(), complete);
    }

    private ClassInstructorEvidence instructor(String className) {
        var ids = classes.findCurrentTeacherIdsByExactClassName(className);
        if (ids.isEmpty()) return new ClassInstructorEvidence(ClassInstructorOutcome.CLASS_NOT_FOUND, null);
        if (ids.size() > 1) return new ClassInstructorEvidence(ClassInstructorOutcome.AMBIGUOUS, null);
        Long staffId = ids.getFirst();
        if (staffId == null) return new ClassInstructorEvidence(ClassInstructorOutcome.UNASSIGNED, null);
        return staff.findAccountIdByStaffId(staffId)
                .flatMap(accounts::getUserDisplayName)
                .filter(name -> !name.isBlank())
                .map(name -> new ClassInstructorEvidence(ClassInstructorOutcome.FOUND, name))
                .orElseGet(() -> new ClassInstructorEvidence(ClassInstructorOutcome.NAME_UNAVAILABLE, null));
    }

    @Override
    public String render(Result result) {
        var value = (ClassInstructorEvidence) result.values();
        return switch (value.outcome()) {
            case FOUND -> "현재 담당 강사는 " + value.name() + "입니다.";
            case CLASS_NOT_FOUND -> "해당 이름의 수업을 찾지 못했습니다.";
            case AMBIGUOUS -> "같은 이름의 수업이 여러 개라 현재 담당 강사를 확인할 수 없습니다.";
            case UNASSIGNED -> "해당 수업에 현재 배정된 담당 강사가 없습니다.";
            case NAME_UNAVAILABLE -> "현재 배정된 담당 강사의 이름을 확인할 수 없습니다.";
        };
    }
}
