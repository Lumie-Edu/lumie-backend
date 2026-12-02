package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.StudentClasses;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.dto.response.SemanticExecution.StudentClassList;
import com.lumie.ai.application.dto.response.SemanticExecution.StudentClassOutcome;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.classroom.api.ClassService;
import com.lumie.student.api.StudentService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Component
public class SemanticStudentClassesReader implements SemanticDomainReader {
    private static final String POPULATION = "current_classes_for_student";
    private static final int MAX_ACCOUNTS = 1000;

    private final AuthService accounts;
    private final StudentService students;
    private final ClassService classes;
    private final int pageSize;

    public SemanticStudentClassesReader(AuthService accounts, StudentService students, ClassService classes,
            @Value("${lumie.ai.academy-assistant.page-size:50}") int pageSize) {
        if (pageSize < 1 || pageSize > 50) throw new IllegalArgumentException("Invalid assistant page size");
        this.accounts = accounts;
        this.students = students;
        this.classes = classes;
        this.pageSize = pageSize;
    }

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof StudentClasses;
    }

    @Override
    public Class<StudentClassList> valueType(SemanticQuery query) {
        return StudentClassList.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        if (!(query instanceof StudentClasses roster) || roster.studentName() == null) {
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
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ, readOnly = true)
    public Result read(ResolvedPlan plan, AccessScope scope) {
        if (!authorize(plan, scope)
                || accounts.getActiveUserRole(scope.actorId()).filter(scope.role()::equals).isEmpty()) {
            throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        }
        var query = (StudentClasses) plan.query();
        if (query.studentName() == null) throw new AiException(AiErrorCode.INVALID_TOOL);

        var asOf = Instant.now();
        var values = findClasses(query.studentName());
        boolean complete = values.outcome() != StudentClassOutcome.AMBIGUOUS && !values.truncated();
        return new Result(query.metric(), query, POPULATION, List.of(), values, scope, asOf, complete);
    }

    private StudentClassList findClasses(String studentName) {
        var accountIds = accounts.findAccountIdsByDisplayName(studentName, MAX_ACCOUNTS + 1);
        if (accountIds.size() > MAX_ACCOUNTS) {
            return new StudentClassList(StudentClassOutcome.AMBIGUOUS, List.of(), false);
        }
        if (accountIds.isEmpty()) {
            return new StudentClassList(StudentClassOutcome.NOT_FOUND, List.of(), false);
        }
        var studentIds = students.findActiveStudentIdsByAccountIds(accountIds, 2);
        if (studentIds.isEmpty()) {
            return new StudentClassList(StudentClassOutcome.NOT_FOUND, List.of(), false);
        }
        if (studentIds.size() != 1) {
            return new StudentClassList(StudentClassOutcome.AMBIGUOUS, List.of(), false);
        }
        var current = classes.findCurrentClassNamesByStudentId(studentIds.getFirst(), pageSize + 1);
        boolean truncated = current.size() > pageSize;
        return new StudentClassList(StudentClassOutcome.FOUND,
                truncated ? current.subList(0, pageSize) : current, truncated);
    }

    @Override
    public String render(Result result) {
        var values = (StudentClassList) result.values();
        return switch (values.outcome()) {
            case NOT_FOUND -> "해당 이름의 재원 학생을 찾지 못했습니다.";
            case AMBIGUOUS -> "같은 이름의 재원 학생이 여러 명입니다. 수강생 관리에서 대상을 확인해 주세요.";
            case FOUND -> {
                if (values.classNames().isEmpty()) yield "현재 수강 중인 수업이 없습니다.";
                var text = "수강 중인 수업\n" + String.join("\n", values.classNames());
                yield values.truncated() ? text + "\n조회 한도에 따라 일부 수업만 표시합니다." : text;
            }
        };
    }
}
