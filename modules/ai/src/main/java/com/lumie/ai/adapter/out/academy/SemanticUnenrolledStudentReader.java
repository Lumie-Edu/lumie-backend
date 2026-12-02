package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.dto.response.SemanticExecution.StudentRow;
import com.lumie.ai.application.dto.response.SemanticExecution.Students;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.auth.api.AuthService;
import com.lumie.classroom.api.ClassService;
import com.lumie.student.api.StudentService;
import com.lumie.student.api.StudentService.ActiveStudentIdentity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class SemanticUnenrolledStudentReader implements SemanticDomainReader {
    private static final String POPULATION = "active_students_without_current_enrollment";
    private static final int MAX_CANDIDATES = 1000;

    private final StudentService students;
    private final ClassService classes;
    private final AuthService accounts;
    private final int pageSize;

    public SemanticUnenrolledStudentReader(StudentService students, ClassService classes, AuthService accounts,
            @Value("${lumie.ai.academy-assistant.page-size:50}") int pageSize) {
        if (pageSize < 1 || pageSize > 50) {
            throw new IllegalArgumentException("Assistant page size must be between 1 and 50");
        }
        this.students = students;
        this.classes = classes;
        this.accounts = accounts;
        this.pageSize = pageSize;
    }

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof SemanticQuery.UnenrolledActiveStudents;
    }

    @Override
    public Class<Students> valueType(SemanticQuery query) {
        return Students.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        return authorizeCanonical(query, POPULATION, List.of(), scope)
                ? Material.ready(POPULATION, List.of()) : Material.limited(null);
    }

    @Override
    public boolean authorizeCanonical(SemanticQuery query, String population, List<CanonicalReference> references,
            AccessScope scope) {
        return supports(query) && POPULATION.equals(population) && references.isEmpty() && scope.complete()
                && ("OWNER".equals(scope.role()) || "MANAGER".equals(scope.role()));
    }

    @Override
    public boolean authorizeReference(SemanticQuery query, CanonicalReference reference, AccessScope scope) {
        return false;
    }

    // Use a fresh primary-database snapshot so all three module reads agree on the population.
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ)
    public Result read(ResolvedPlan plan, AccessScope scope) {
        if (!authorize(plan, scope) || accounts.getActiveUserRole(scope.actorId()).filter(scope.role()::equals).isEmpty()) {
            throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        }
        var asOf = Instant.now();
        var identities = students.findActiveAssistantIdentities(MAX_CANDIDATES + 1);
        if (identities.size() > MAX_CANDIDATES) {
            throw new AiException(AiErrorCode.SEMANTIC_RESULT_MISMATCH);
        }
        var candidateIds = identities.stream().map(ActiveStudentIdentity::studentId).toList();
        var enrolled = Set.copyOf(classes.findCurrentlyEnrolledCandidates(candidateIds));
        if (!Set.copyOf(candidateIds).containsAll(enrolled)) {
            throw new AiException(AiErrorCode.SEMANTIC_RESULT_MISMATCH);
        }
        var matches = identities.stream().filter(student -> !enrolled.contains(student.studentId())).toList();
        var displayed = matches.stream().limit(pageSize).toList();
        var names = accounts.getUserDisplayNames(displayed.stream().map(ActiveStudentIdentity::userId).toList());
        var rows = displayed.stream()
                .map(student -> new StudentRow(student.studentId(), names.get(student.userId()), true))
                .toList();
        boolean truncated = matches.size() > rows.size();
        var values = new Students(rows, matches.size(), 0, 0, pageSize, truncated, truncated);
        return new Result(plan.query().metric(), plan.query(), POPULATION, List.of(), values, scope, asOf, !truncated && names.size() == rows.size());
    }

    @Override
    public String render(Result result) {
        var rows = (Students) result.values();
        var names = rows.students().stream().map(row -> row.studentName() == null ? "이름 미확인" : row.studentName())
                .collect(Collectors.joining(", "));
        return "현재 수강 중인 반이 없는 활성 학생 " + rows.totalCount() + "명"
                + (names.isEmpty() ? "" : ": " + names)
                + (rows.truncated() ? " · 명단은 앞 " + rows.students().size() + "명만 표시합니다." : "");
    }
}
