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
import com.lumie.student.api.StudentService;
import com.lumie.student.api.StudentService.ActiveStudentIdentity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class SemanticStudentListReader implements SemanticDomainReader {
    private static final int LAST_PAGE = 3;
    private final StudentService students;
    private final AuthService accounts;
    private final int pageSize;

    public SemanticStudentListReader(StudentService students, AuthService accounts,
            @Value("${lumie.ai.academy-assistant.page-size:50}") int pageSize) {
        if (pageSize < 1 || pageSize > 50) {
            throw new IllegalArgumentException("Assistant page size must be between 1 and 50");
        }
        this.students = students;
        this.accounts = accounts;
        this.pageSize = pageSize;
    }

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof SemanticQuery.ActiveList;
    }

    @Override
    public Class<Students> valueType(SemanticQuery query) {
        return Students.class;
    }

    @Override
    public boolean authorizeReference(SemanticQuery query, CanonicalReference target, AccessScope scope) {
        return false;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        if (!supports(query)) throw new AiException(AiErrorCode.INVALID_TOOL);
        return Material.ready("active_students", List.of());
    }

    @Override
    public boolean authorizeCanonical(SemanticQuery query, String population, List<CanonicalReference> references,
            AccessScope scope) {
        return supports(query) && references.isEmpty() && "active_students".equals(population)
                && List.of("OWNER", "MANAGER", "INSTRUCTOR").contains(scope.role());
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ)
    public Result read(ResolvedPlan plan, AccessScope scope) {
        if (!authorize(plan, scope) || accounts.getActiveUserRole(scope.actorId()).filter(scope.role()::equals).isEmpty()) {
            throw new AiException(AiErrorCode.SEMANTIC_ACCESS_DENIED);
        }
        var query = (SemanticQuery.ActiveList) plan.query();
        var asOf = Instant.now();
        var values = "INSTRUCTOR".equals(scope.role()) ? instructor(query, scope) : academy(query);
        return new Result(query.metric(), query, plan.population(), plan.resources(), values, scope, asOf,
                scope.complete() && !values.hasMore());
    }

    private Students academy(SemanticQuery.ActiveList query) {
        var identities = new LinkedHashMap<Long, ActiveStudentIdentity>();
        Long total = null;
        boolean hasMore = false;
        int last = query.page();
        for (int page = query.page(); page <= LAST_PAGE; page++) {
            var batch = students.pageActiveAssistantIdentities(page, pageSize);
            if (batch.page() != page || batch.size() != pageSize || batch.totalCount() < 0
                    || batch.students().size() > pageSize || (total != null && total != batch.totalCount())) {
                throw mismatch();
            }
            total = batch.totalCount();
            for (var identity : batch.students()) {
                if (identity.studentId() == null || identity.userId() == null) throw mismatch();
                var prior = identities.putIfAbsent(identity.studentId(), identity);
                if (prior != null && !prior.equals(identity)) throw mismatch();
            }
            last = page;
            hasMore = batch.hasMore();
            if (!hasMore) break;
        }
        if (total == null || (!hasMore && identities.size() != Math.max(0, total - query.page() * (long) pageSize))) {
            throw mismatch();
        }
        return new Students(nameRows(List.copyOf(identities.values())), total, query.page(), last,
                pageSize, hasMore, hasMore && last == LAST_PAGE);
    }

    private Students instructor(SemanticQuery.ActiveList query, AccessScope scope) {
        var ids = scope.studentIds().stream().distinct().sorted().toList();
        int start = Math.min(query.page() * pageSize, ids.size());
        int end = Math.min((LAST_PAGE + 1) * pageSize, ids.size());
        var requested = ids.subList(start, end);
        var found = requested.isEmpty() ? List.<ActiveStudentIdentity>of()
                : students.findActiveAssistantIdentitiesByStudentIds(requested);
        if (found.size() != requested.size() || found.stream().anyMatch(identity -> identity.userId() == null)
                || !Set.copyOf(requested).equals(found.stream().map(ActiveStudentIdentity::studentId)
                        .collect(Collectors.toSet()))) {
            throw mismatch();
        }
        var ordered = found.stream().sorted(Comparator.comparing(ActiveStudentIdentity::studentId)).toList();
        int last = ordered.isEmpty() ? query.page() : (end - 1) / pageSize;
        boolean hasMore = end < ids.size();
        return new Students(nameRows(ordered), ids.size(), query.page(), last, pageSize,
                hasMore, hasMore && last == LAST_PAGE);
    }

    private List<StudentRow> nameRows(List<ActiveStudentIdentity> identities) {
        if (identities.isEmpty()) return List.of();
        var names = accounts.getUserDisplayNames(identities.stream().map(ActiveStudentIdentity::userId).distinct().toList());
        return identities.stream()
                .map(identity -> new StudentRow(identity.studentId(), names.get(identity.userId()), true))
                .toList();
    }

    @Override
    public String render(Result result) {
        if (!(result.query() instanceof SemanticQuery.ActiveList) || !(result.values() instanceof Students values)) throw mismatch();
        String prefix = result.authorization().role().equals("INSTRUCTOR") ? "현재 담당 활성 학생" : "활성 학생";
        String names = values.students().stream().map(row -> row.studentName() == null ? "이름 미확인" : row.studentName())
                .collect(Collectors.joining(", "));
        String text = (result.authorization().complete() ? "" : "확인된 범위에서 ") + prefix + " "
                + values.students().size() + "명" + (names.isEmpty() ? "" : ": " + names);
        if (values.truncated()) text += " · 전체 " + values.totalCount() + "명 중 일부이며 안전 조회 한도에 도달했습니다. 조회 조건을 좁혀 다시 요청해 주세요.";
        else if (values.firstPage() > 0) text += " · 요청한 페이지 범위입니다(전체 " + values.totalCount() + "명).";
        return text;
    }

    private static AiException mismatch() {
        return new AiException(AiErrorCode.SEMANTIC_RESULT_MISMATCH);
    }
}
