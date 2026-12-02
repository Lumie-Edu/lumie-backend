package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.InstructorClasses;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.InstructorClassList;
import com.lumie.ai.application.dto.response.SemanticExecution.InstructorClassOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.classroom.api.ClassService;
import com.lumie.classroom.api.ClassService.AssignedClass;
import com.lumie.staff.api.StaffService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Component
public class SemanticInstructorClassesReader implements SemanticDomainReader {
    private static final String POPULATION = "classes_assigned_to_instructor";
    private static final int MAX_ACCOUNTS = 20;

    private final AuthService accounts;
    private final StaffService staff;
    private final ClassService classes;
    private final int pageSize;

    public SemanticInstructorClassesReader(AuthService accounts, StaffService staff, ClassService classes,
            @Value("${lumie.ai.academy-assistant.page-size:50}") int pageSize) {
        if (pageSize < 1 || pageSize > 50) throw new IllegalArgumentException("Invalid assistant page size");
        this.accounts = accounts;
        this.staff = staff;
        this.classes = classes;
        this.pageSize = pageSize;
    }

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof InstructorClasses;
    }

    @Override
    public Class<InstructorClassList> valueType(SemanticQuery query) {
        return InstructorClassList.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        if (!(query instanceof InstructorClasses roster) || roster.instructorName() == null) {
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
        if (!authorize(plan, scope)
                || accounts.getActiveUserRole(scope.actorId()).filter(scope.role()::equals).isEmpty()) {
            throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        }
        var query = (InstructorClasses) plan.query();
        if (query.instructorName() == null) throw new AiException(AiErrorCode.INVALID_TOOL);

        var asOf = Instant.now();
        var values = findClasses(query.instructorName());
        boolean complete = values.outcome() != InstructorClassOutcome.AMBIGUOUS && !values.truncated();
        return new Result(query.metric(), query, POPULATION, List.of(), values, scope, asOf, complete);
    }

    private InstructorClassList findClasses(String instructorName) {
        var accountIds = accounts.findActiveAccountIdsByDisplayName(instructorName, MAX_ACCOUNTS + 1);
        if (accountIds.size() > MAX_ACCOUNTS) {
            return new InstructorClassList(InstructorClassOutcome.AMBIGUOUS, List.of(), false);
        }
        if (accountIds.isEmpty()) {
            return new InstructorClassList(InstructorClassOutcome.NOT_FOUND, List.of(), false);
        }
        var staffIds = staff.findActiveStaffIdsByUserIds(accountIds);
        if (staffIds.isEmpty()) {
            return new InstructorClassList(InstructorClassOutcome.NOT_FOUND, List.of(), false);
        }
        if (staffIds.size() != 1) {
            return new InstructorClassList(InstructorClassOutcome.AMBIGUOUS, List.of(), false);
        }
        var assigned = classes.findAssistantClassesByTeacherId(staffIds.getFirst(), pageSize + 1);
        var names = assigned.stream().limit(pageSize).map(AssignedClass::name).toList();
        return new InstructorClassList(InstructorClassOutcome.FOUND, names, assigned.size() > pageSize);
    }

    @Override
    public String render(Result result) {
        var values = (InstructorClassList) result.values();
        return switch (values.outcome()) {
            case NOT_FOUND -> "해당 이름의 활성 강사를 찾지 못했습니다.";
            case AMBIGUOUS -> "같은 이름의 강사 후보가 여러 명입니다. 직원 관리에서 담당 강사를 확인해 주세요.";
            case FOUND -> {
                if (values.classNames().isEmpty()) yield "현재 담당 수업이 없습니다.";
                var text = "담당 수업\n" + String.join("\n", values.classNames());
                yield values.truncated() ? text + "\n조회 한도에 따라 일부 수업만 표시합니다." : text;
            }
        };
    }
}
