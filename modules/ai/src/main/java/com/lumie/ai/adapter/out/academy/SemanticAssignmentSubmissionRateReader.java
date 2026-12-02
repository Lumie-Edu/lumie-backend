package com.lumie.ai.adapter.out.academy;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.AssignmentSubmissionRate;
import com.lumie.ai.application.dto.request.SemanticQuery.AssignmentUnsubmitted;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.CanonicalReference;
import com.lumie.ai.application.dto.response.SemanticExecution.AssignmentSubmissionRateEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.AssignmentUnsubmittedEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.Values;
import com.lumie.ai.application.dto.response.SemanticExecution.AssignmentRateOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.Material;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.auth.api.AuthService;
import com.lumie.exam.api.ExamAssistantService;
import com.lumie.exam.api.ExamAssistantService.ExamPurpose;
import com.lumie.student.api.StudentService;
import com.lumie.student.api.StudentService.StudentAccountLink;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.ArrayList;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
public class SemanticAssignmentSubmissionRateReader implements SemanticDomainReader {
    private static final String POPULATION = "assignment_submission_rate";
    private final ExamAssistantService exams;
    private final AssignmentService assignments;
    private final AuthService accounts;
    private final StudentService students;

    private static String assignmentName(SemanticQuery query) {
        return query instanceof AssignmentUnsubmitted list ? list.assignmentName()
                : ((AssignmentSubmissionRate) query).assignmentName();
    }

    @Override
    public boolean supports(SemanticQuery query) {
        return query instanceof AssignmentSubmissionRate || query instanceof AssignmentUnsubmitted;
    }

    @Override
    public Class<? extends Values> valueType(SemanticQuery query) {
        return query instanceof AssignmentUnsubmitted ? AssignmentUnsubmittedEvidence.class : AssignmentSubmissionRateEvidence.class;
    }

    @Override
    public Material prepare(SemanticQuery query, int taskIndex, AccessScope scope, SemanticConversationState state) {
        if (!supports(query) || assignmentName(query) == null) {
            throw new AiException(AiErrorCode.INVALID_TOOL);
        }
        return authorizeCanonical(query, POPULATION, List.of(), scope)
                ? Material.ready(POPULATION, List.of()) : Material.limited(null);
    }

    @Override
    public boolean authorizeCanonical(SemanticQuery query, String population,
            List<CanonicalReference> references, AccessScope scope) {
        if (!supports(query) || !POPULATION.equals(population)
                || !references.isEmpty()) return false;
        if ("INSTRUCTOR".equals(scope.role())) {
            return assignmentName(query) != null && resolve(assignmentName(query), scope).rate().outcome() == AssignmentRateOutcome.FOUND;
        }
        return "OWNER".equals(scope.role()) || "MANAGER".equals(scope.role());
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
        var query = plan.query();
        if (assignmentName(query) == null) throw new AiException(AiErrorCode.INVALID_TOOL);
        var resolved = resolve(assignmentName(query), scope);
        Values value = resolved.rate();
        boolean complete = scope.complete() && resolved.rate().outcome() != AssignmentRateOutcome.AMBIGUOUS;
        if (query instanceof AssignmentUnsubmitted) {
            var list = unsubmitted(resolved, scope);
            value = list;
            complete &= !list.truncated() && list.namesUnavailable() == 0;
        }
        return new Result(query.metric(), query, POPULATION, List.of(), value, scope, Instant.now(), complete);
    }

    private record ResolvedAssignment(AssignmentSubmissionRateEvidence rate, long examId) {}

    private ResolvedAssignment resolve(String assignmentName, AccessScope scope) {
        var matches = exams.findPurposeExams(assignmentName, ExamPurpose.ASSIGNMENT);
        if (matches.isEmpty()) return new ResolvedAssignment(unavailable(AssignmentRateOutcome.NOT_FOUND, assignmentName), 0);
        if (matches.size() != 1) return new ResolvedAssignment(unavailable(AssignmentRateOutcome.AMBIGUOUS, assignmentName), 0);
        var exam = matches.getFirst();
        boolean restricted = "INSTRUCTOR".equals(scope.role());
        var rate = assignments.submissionCountsForExam(exam.id(),
                restricted ? scope.classIds() : null, restricted ? scope.studentIds() : null)
                .map(counts -> new AssignmentSubmissionRateEvidence(AssignmentRateOutcome.FOUND, exam.name(),
                        counts.recipientCount(), counts.submittedCount()))
                .orElseGet(() -> unavailable(AssignmentRateOutcome.NOT_FOUND, assignmentName));
        return new ResolvedAssignment(rate, exam.id());
    }

    private AssignmentUnsubmittedEvidence unsubmitted(ResolvedAssignment resolved, AccessScope scope) {
        var rate = resolved.rate();
        long count = rate.recipientCount() - rate.submittedCount();
        if (count == 0) {
            return new AssignmentUnsubmittedEvidence(rate.outcome(), rate.assignmentName(), 0, List.of(), 0, false);
        }
        var ids = assignments.unsubmittedStudentIdsForExam(resolved.examId(),
                "INSTRUCTOR".equals(scope.role()) ? scope.studentIds() : null, 50);
        if (ids.size() != Math.min(count, 50)) throw new AiException(AiErrorCode.SEMANTIC_RESULT_MISMATCH);
        var contacts = students.findAccountLinksByStudentIds(ids).stream()
                .collect(Collectors.toMap(StudentAccountLink::studentId, StudentAccountLink::userId));
        var names = accounts.getUserDisplayNames(contacts.values().stream().distinct().toList());
        var visible = new ArrayList<String>();
        for (long id : ids) {
            var accountId = contacts.get(id);
            var name = accountId == null ? null : names.get(accountId);
            if (name != null && !name.isBlank()) visible.add(name);
        }
        return new AssignmentUnsubmittedEvidence(rate.outcome(), rate.assignmentName(), count,
                visible, ids.size() - visible.size(), count > ids.size());
    }

    private static AssignmentSubmissionRateEvidence unavailable(AssignmentRateOutcome outcome, String name) {
        return new AssignmentSubmissionRateEvidence(outcome, name, 0, 0);
    }

    @Override
    public String render(Result result) {
        if (result.values() instanceof AssignmentUnsubmittedEvidence list) return renderUnsubmitted(list, "INSTRUCTOR".equals(result.authorization().role()));
        var value = (AssignmentSubmissionRateEvidence) result.values();
        return switch (value.outcome()) {
            case NOT_FOUND -> "확인할 수 있는 범위에서 해당 과제를 찾지 못했습니다.";
            case AMBIGUOUS -> "같은 이름의 과제가 여러 개라 어느 과제인지 확인이 필요합니다.";
            case FOUND -> {
                if (value.recipientCount() == 0) yield value.assignmentName() + "에 확인된 대상자가 없어 제출률을 산정할 수 없습니다.";
                var percent = java.math.BigDecimal.valueOf(
                        Math.round(1000.0 * value.submittedCount() / value.recipientCount()), 1);
                var scope = "INSTRUCTOR".equals(result.authorization().role())
                        ? "현재 허용된 학생 중 원래 과제 대상 기준" : "원래 과제 대상 기준";
                yield "%s 과제 제출률은 %s%%입니다. (%s · %d명 중 %d명 제출)".formatted(
                        value.assignmentName(), percent, scope, value.recipientCount(), value.submittedCount());
            }
        };
    }

    private String renderUnsubmitted(AssignmentUnsubmittedEvidence value, boolean restricted) {
        return switch (value.outcome()) {
            case NOT_FOUND -> "확인할 수 있는 범위에서 해당 과제를 찾지 못했습니다.";
            case AMBIGUOUS -> "같은 이름의 과제가 여러 개라 어느 과제인지 확인이 필요합니다.";
            case FOUND -> {
                var text = new StringBuilder(value.assignmentName()).append(" 과제의 미제출 학생은 ")
                        .append(value.unsubmittedCount()).append("명입니다. ")
                        .append(restricted ? "현재 허용된 학생 중 원래 과제 대상자 기준입니다." : "원래 과제 대상자 기준입니다.");
                if (!value.studentNames().isEmpty()) text.append("\n").append(String.join("\n", value.studentNames()));
                if (value.namesUnavailable() > 0) text.append("\n이름 확인 불가 ").append(value.namesUnavailable()).append("명");
                if (value.truncated()) text.append("\n조회 한도로 일부 이름만 표시합니다.");
                yield text.toString();
            }
        };
    }
}
